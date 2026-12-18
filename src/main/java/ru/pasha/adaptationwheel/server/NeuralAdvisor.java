package ru.pasha.adaptationwheel.server;

import java.util.*;
import java.util.concurrent.*;
import net.minecraft.server.level.ServerPlayer;
import ru.pasha.adaptationwheel.LearningConfig;
import ru.pasha.adaptationwheel.NeuralConfig;
import ru.pasha.adaptationwheel.analysis.NeuralTransport;
import ru.pasha.adaptationwheel.core.*;

/** Optional remote advice. Damage prevention, stages and manual settings remain local. */
public final class NeuralAdvisor {
    record AdviceContext(String owner,String direct,String damage,String effects,String phase,String range) {
        static AdviceContext of(CombatKnowledge.Summary summary) {
            return new AdviceContext(summary.owner(),summary.direct(),summary.damage(),summary.effects(),summary.phase(),summary.range());
        }
        // Moving between range bands or boss phases must not reset the existing retry cooldown.
        String retryKey(String key) {return key+"|"+owner+"|"+direct+"|"+damage+"|"+effects;}
    }
    private record Cached(AdviceContext context,NeuralAdvice advice){}
    private record Waiting(String key, AdviceContext context) {}
    private static final Map<ServerPlayer,AdviceCache> CACHE=new WeakHashMap<>();
    private static final LinkedHashMap<String,Long> RETRIES=new LinkedHashMap<>();
    private static final ArrayDeque<Long> REQUESTS=new ArrayDeque<>();
    private static final ThreadPoolExecutor WORKER=new ThreadPoolExecutor(0,1,30,TimeUnit.SECONDS,new ArrayBlockingQueue<>(4),r->{Thread t=new Thread(r,"Adaptation-neural-advisor");t.setDaemon(true);return t;},new ThreadPoolExecutor.AbortPolicy());
    private static long nextRequest,generation;private static volatile String serviceStatus="unconfigured";
    private static NeuralConfig.RemoteSettings settings;
    private static NeuralTransport transport;
    private NeuralAdvisor(){}
    private static boolean keepLocal(int confidence,String reason) {
        return confidence>=85 || "species.main".equals(reason) || "learned.research".equals(reason)
                || "learned.observation".equals(reason) || "learned.pretrained".equals(reason);
    }
    private static AdaptationAnalysis.Decision withAdvice(NeuralAdvice advice,int observations,AdaptationAnalysis.Memory memory) {
        return new AdaptationAnalysis.Decision(advice.profile(),advice.timings(),Math.min(80,advice.confidence()),"online.advisory",observations,memory,true);
    }
    static final class AdviceCache {
        private final Map<String,Cached> entries=new LinkedHashMap<>();
        private Waiting waiting;
        private Future<?> pending;

        void interrupt() {
            if (pending != null) pending.cancel(true);
            pending = null;
        }

        boolean isWaiting(String key, AdviceContext context) {
            return waiting != null && waiting.key().equals(key) && waiting.context().equals(context);
        }

        void start(String key, AdviceContext context) {
            waiting = new Waiting(key, context);
        }

        void cancel(CombatKnowledge knowledge) {
            if (waiting == null) return;
            String key = waiting.key();
            waiting = null;
            if (knowledge.summary(key).advisor().equals("pending")) knowledge.advisor(key, "local");
        }

        AdaptationAnalysis.Decision lookup(String key,AdviceContext current,AdaptationAnalysis.Decision local) {
            Cached cached=entries.get(key);
            if(cached==null||!cached.context().equals(current)||keepLocal(local.confidence(),local.reason()))return local;
            return withAdvice(cached.advice(),local.observations(),local.memory());
        }

        // Runs on the server thread, with the current summary and snapshot, after the transport finishes.
        boolean complete(String key,AdviceContext requested,CombatKnowledge knowledge,AdaptationState state,
                         AdaptationAnalysis.Memory memory,NeuralAdvice received,String mode) {
            boolean matching = requested.equals(AdviceContext.of(knowledge.summary(key)));
            if (isWaiting(key, requested)) cancel(knowledge);
            if (!matching) return false;
            if(received!=null&&"online".equals(mode)){
                var snapshot=state.snapshot(key);
                if(snapshot==null)return false;
                if(keepLocal(snapshot.analysisConfidence(),snapshot.analysisReason())){
                    knowledge.advisor(key,"local");
                    return true;
                }
                if(entries.size()>=256)entries.remove(entries.keySet().iterator().next());
                entries.put(key,new Cached(requested,received));
                if(memory!=null){
                    var decision=withAdvice(received,memory.observations(),memory);
                    knowledge.revised(key,snapshot.profile(),decision.profile());
                    state.applyAnalysis(key,decision);
                }
            }
            knowledge.advisor(key,mode);
            return true;
        }
    }
    public static String status(){return NeuralConfig.ONLINE?serviceStatus:"offline";}
    public static void refreshSettings() {
        if (!NeuralConfig.ONLINE) return;
        var current = NeuralConfig.remoteSettings();
        if (current == settings) return;
        stopRequests();
        settings = current;
        serviceStatus = "unconfigured";
    }
    public static AdaptationAnalysis.Decision consider(ServerPlayer p,String key,AdaptationAnalysis.Decision local){
        if(!NeuralConfig.ONLINE||!local.eligible()||MetaMechanic.fromKey(key)!=null)return local;
        var knowledge=CombatObserver.knowledge(p);
        if(!LearningConfig.neuralEnabled()||keepLocal(local.confidence(),local.reason())){knowledge.advisor(key,"local");return local;}
        refreshSettings();
        var remote = settings;
        if(remote==null||OutsideServer.offlineFor(p)){knowledge.advisor(key,"fallback");return local;}
        var summary=knowledge.summary(key);var context=AdviceContext.of(summary);
        var cache=CACHE.computeIfAbsent(p,ignored->new AdviceCache());
        var answer=cache.lookup(key,context,local);
        knowledge.advisor(key,answer!=local?"online":cache.isWaiting(key,context)?"pending":"local");
        if(local.observations()<2)return answer;
        long now=System.nanoTime();String requestKey=context.retryKey(key);
        REQUESTS.removeIf(t->now-t>=3_600_000_000_000L);
        if(now<nextRequest||now-RETRIES.getOrDefault(requestKey,Long.MIN_VALUE/2)<300_000_000_000L||REQUESTS.size()>=NeuralConfig.REQUESTS_PER_HOUR.get())return answer;
        if(RETRIES.size()>=256)RETRIES.remove(RETRIES.keySet().iterator().next());RETRIES.put(requestKey,now);REQUESTS.addLast(now);nextRequest=now+60_000_000_000L;
        var facts = NeuralTransport.AttackFacts.from(local);
        var server=p.server;var uuid=p.getUUID();long epoch=generation;
        try{cache.pending=WORKER.submit(()->{
            if(remote!=NeuralConfig.remoteSettings())return;
            NeuralAdvice result=null;String status="fallback";
            try {
                if (transport == null) transport = new NeuralTransport();
                result = transport.request(facts, remote.strictSchema(), remote.timeout());
                if (result.confidence() < 65) throw new IllegalArgumentException("Low confidence");
                status = "online";
            }
            catch(InterruptedException cancelled){Thread.currentThread().interrupt();return;}
            catch(Exception failure){com.mojang.logging.LogUtils.getLogger().warn("Neural advice unavailable ({}); using local analysis",failure.getClass().getSimpleName());}
            NeuralAdvice received=result;String mode=status;
            if(server.isStopped())return;server.execute(()->{
                refreshSettings();
                if(epoch!=generation||remote!=NeuralConfig.remoteSettings())return;
                serviceStatus="online".equals(mode)?"ready":"fallback";
                ServerPlayer current=server.getPlayerList().getPlayer(uuid);
                if(current!=p||CACHE.get(p)!=cache)return;
                if(!AdaptationEvents.active(p)||!AdaptationEvents.state(p).categoryEnabled(key)){cache.cancel(CombatObserver.knowledge(p));return;}
                if(cache.complete(key,context,CombatObserver.knowledge(p),AdaptationEvents.state(p),
                        SmartAttackAnalyzer.memory(p,key),received,mode))AdaptationEvents.saveAndSync(p);
            });
        });cache.start(key,context);if(answer==local)knowledge.advisor(key,"pending");}
        catch(RejectedExecutionException busy){knowledge.advisor(key,"fallback");serviceStatus="fallback";}
        return answer;
    }
    public static void forget(ServerPlayer player) {
        var cache = CACHE.remove(player);
        if (cache != null) cache.interrupt();
    }

    private static void stopRequests() {
        if (CACHE.isEmpty()) return;
        generation++;
        CACHE.forEach((player, cache) -> {
            cache.interrupt();
            cache.cancel(CombatObserver.knowledge(player));
        });
        CACHE.clear();
        WORKER.purge();
    }
    public static void reset(){stopRequests();settings=null;RETRIES.clear();REQUESTS.clear();nextRequest=0;serviceStatus="unconfigured";}
}
