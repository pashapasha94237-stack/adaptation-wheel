package ru.pasha.adaptationwheel.server;

import com.google.common.collect.MapMaker;
import com.google.gson.Gson;
import com.mojang.logging.LogUtils;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import net.minecraft.nbt.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.*;
import net.minecraftforge.eventbus.api.*;
import net.minecraftforge.registries.ForgeRegistries;
import ru.pasha.adaptationwheel.LearningConfig;
import ru.pasha.adaptationwheel.core.*;
import ru.pasha.adaptationwheel.net.LearningNetwork;

/** Server-owned factual learning. Research never grants stages or performs world actions. */
public final class LearningController {
    private static final Gson JSON=new Gson();
    private static final String ROOT="adaptationwheel_learning",FLAVOR=readPretrained()?"trained":"untrained";
    private static final int SCHEMA=1;
    private static final List<ResearchMemory.Fact> SEEDS=readSeeds();
    private static final Map<ServerPlayer,Context> MODELS=new MapMaker().weakKeys().makeMap();
    private record Definitions(int revision,String fingerprint,Map<String,String> rows){}
    private static final Map<MinecraftServer,Definitions> DEFINITIONS=new WeakHashMap<>();
    private record SeedPack(int schema,List<ResearchMemory.Fact> facts){}
    private static final class Context {
        ResearchMemory model;boolean dirty,archiveDirty;long checkpoint=Long.MIN_VALUE/2;int worldRevision=-1;
        long observedTick=Long.MIN_VALUE;final Set<ResearchMemory.Context> observedThisTick=new HashSet<>();
        String fingerprint="";Map<String,String> definitions;final Set<ResearchMemory.Context> metadata=new HashSet<>();
        CompletableFuture<List<LearningArchive.Snapshot>> loading;
        boolean archiveKnown;
        // Null means study has never started for this flavor, so every current definition is pending.
        LinkedHashSet<String> pendingStudy;
        Context(ResearchMemory model){this.model=model;}
        int inspected(){return pendingStudy==null?0:definitions.size()-pendingStudy.size();}
    }
    public record Status(LearningMode mode,boolean pretrained,int seedFacts,int learnedFacts,int observations,
                         int contradictions,int inspected,int total,boolean scanning){}
    private LearningController(){}
    public static boolean pretrained(){return FLAVOR.equals("trained");}
    public static LearningMode mode(ServerPlayer p){
        if(!LearningConfig.playersMayChoose())return LearningConfig.defaultMode();
        String saved=p.getPersistentData().getCompound(ROOT).getString("Mode");
        try{return LearningMode.valueOf(saved);}catch(IllegalArgumentException ignored){return LearningConfig.defaultMode();}
    }
    public static void setMode(ServerPlayer p,LearningMode mode){
        if(mode==null||!LearningConfig.playersMayChoose())return;
        CompoundTag root=root(p);root.putString("Mode",mode.name());
        LearningNetwork.sendStatus(p);
    }
    private static CompoundTag root(ServerPlayer p){
        var data=p.getPersistentData();if(!data.contains(ROOT,Tag.TAG_COMPOUND))data.put(ROOT,new CompoundTag());return data.getCompound(ROOT);
    }
    private static Context context(ServerPlayer p){
        Context c=MODELS.get(p);
        if(c==null){
            var saved=root(p).getCompound(FLAVOR);
            c=new Context(saved.getInt("Schema")==SCHEMA?readNbt(saved):new ResearchMemory());
            c.fingerprint=saved.getString("Fingerprint");c.definitions=readDefinitions(saved);c.metadata.addAll(readMetadata(saved));
            if(saved.getInt("Schema")==SCHEMA&&c.definitions!=null&&saved.contains("PendingStudy",Tag.TAG_LIST)){
                c.pendingStudy=new LinkedHashSet<>();
                for(var row:saved.getList("PendingStudy",Tag.TAG_STRING))c.pendingStudy.add(row.getAsString());
                c.pendingStudy.retainAll(c.definitions.keySet());
            }
            for(var fact:SEEDS)c.model.learnFact(fact);
            MODELS.put(p,c);
            if(share())c.loading=LearningArchive.load(archivePath(p));
        }
        int revision=WorldStudy.registryRevision(p);
        if(c.worldRevision!=revision)invalidateWorldFacts(p,c,revision);
        if(c.loading!=null&&c.loading.isDone()){
            List<LearningArchive.Snapshot> snapshots;
            try{snapshots=c.loading.join();}catch(CompletionException ignored){snapshots=null;}
            c.loading=null;
            c.archiveKnown=snapshots!=null;
            if(snapshots!=null&&!snapshots.isEmpty()){
                importArchive(c,snapshots);
                c.dirty=c.archiveDirty=true;
            }
        }
        return c;
    }
    public static boolean archiveReady(ServerPlayer p){return context(p).loading==null;}
    public static ResearchMemory memory(ServerPlayer p){return context(p).model;}
    public static boolean acceptsObservations(ServerPlayer p){
        return AdaptationTimings.analysisEnabled()&&AdaptationEvents.active(p)&&mode(p).learns();
    }
    public static boolean acceptWorldFacts(ServerPlayer p){return acceptsObservations(p)&&mode(p).researches();}
    public static void learnFact(ServerPlayer p,ResearchMemory.Fact fact){
        if(!acceptWorldFacts(p)||fact==null||!fact.source().startsWith("world:"))return;
        Context c=context(p);c.model.learnFact(fact);c.dirty=true;
    }
    public static void worldRevision(ServerPlayer p,int revision){
        Context c=MODELS.get(p);if(c==null){context(p);c=MODELS.get(p);}
        if(c.worldRevision!=revision)invalidateWorldFacts(p,c,revision);
    }
    static boolean inspectNextDefinition(ServerPlayer p){
        Context c=context(p);
        if(c.pendingStudy==null)c.pendingStudy=new LinkedHashSet<>(c.definitions.keySet());
        var next=c.pendingStudy.iterator();
        if(!next.hasNext())return false;
        WorldStudy.inspect(p,next.next());
        next.remove();
        c.dirty=true; // Even a benign effect with no fact counts as inspected.
        return true;
    }
    static void restartStudy(ServerPlayer p){Context c=context(p);c.pendingStudy=null;c.dirty=true;}
    static int inspected(ServerPlayer p){return context(p).inspected();}
    static int total(ServerPlayer p){return context(p).definitions.size();}
    private static boolean dependsOnDefinitions(String source){return source.startsWith("world:")||source.startsWith("registry:")||source.startsWith("live:registry.")||source.equals("live:compat.known");}
    static boolean definitionBacked(String reason){return reason.startsWith("registry.")||reason.equals("compat.known");}
    /** Keys whose definition differs, each also under its canonical name. Null: there is nothing to compare with, so all of it counts as changed. */
    public static Set<String> changed(Map<String,String> old,Map<String,String> now){return withCanonicalKeys(changedRows(old,now));}
    private static Set<String> changedRows(Map<String,String> old,Map<String,String> now){
        if(old==null||now==null||now.isEmpty())return null;
        var keys=new HashSet<String>();
        old.forEach((key,row)->{if(key!=null&&(row==null||!row.equals(now.get(key))))keys.add(key);});
        now.forEach((key,row)->{if(key!=null&&!old.containsKey(key))keys.add(key);});
        return keys;
    }
    private static Set<String> withCanonicalKeys(Set<String> rows){
        if(rows==null||rows.isEmpty())return rows;
        var keys=new HashSet<>(rows);
        for(String key:rows)keys.add(DamageCategories.canonicalKey(key));
        return keys;
    }
    private static boolean stale(ResearchMemory.Fact fact,Set<String> changed,Set<String> rows){
        // Saves from before 4.43 also carry "harmful effect" as a fact, which hid the prepared element of that effect.
        if(changed==null)return dependsOnDefinitions(fact.source())||fact.source().equals("live:native.harmful_effect");
        if(!dependsOnDefinitions(fact.source()))return false;
        // The precise registry definition outweighs invalidation of the shared protection key.
        if(!fact.definition().isEmpty())return rows.contains(fact.definition());
        if(fact.source().startsWith("world:"))return rows.contains(fact.key());
        // A legacy alias has no source definition, even when its saved fingerprint is current.
        if(fact.key().startsWith("attack:")||fact.key().startsWith("mob:"))return true;
        return changed.contains(fact.key());
    }
    public static ResearchMemory withoutStaleDefinitions(ResearchMemory model,Set<ResearchMemory.Context> metadata,Set<String> changed){
        return withoutStaleDefinitions(model,metadata,changed,changed);
    }
    private static ResearchMemory withoutStaleDefinitions(ResearchMemory model,Set<ResearchMemory.Context> metadata,
                                                          Set<String> changed,Set<String> rows){
        var staleKeys=new HashSet<String>();
        var facts=new ArrayList<ResearchMemory.Fact>();
        for(var fact:model.facts()){
            if(stale(fact,changed,rows))staleKeys.add(fact.key());
            else facts.add(fact);
        }
        if(staleKeys.isEmpty()&&(metadata.isEmpty()||changed!=null&&changed.isEmpty()))return model;
        var samples=model.samples().stream().map(s->metadata.contains(s.context())&&(changed==null||changed.contains(s.context().key()))||staleKeys.contains(s.context().key())
                ?new ResearchMemory.Sample(s.context(),s.profile(),s.observations(),0,s.contradictions(),s.meanRaw(),s.meanActual(),s.meanFraction()):s).toList();
        return ResearchMemory.restore(facts,samples);
    }
    private static void importArchive(Context c,List<LearningArchive.Snapshot> snapshots){
        var currentKeys=new HashSet<String>();
        for(String key:c.definitions.keySet())currentKeys.add(DamageCategories.canonicalKey(key));
        for(var snapshot:snapshots){
            var old=snapshot.scope().definitions();
            var changed=withCanonicalKeys(changedRows(old,c.definitions));
            var facts=snapshot.facts().stream().filter(f->compatible(f,old,c.definitions,changed)).toList();
            var samples=new ArrayList<ResearchMemory.Sample>();
            for(var sample:snapshot.samples()){
                var identity=sample.context();
                if(snapshot.metadata().contains(identity)){
                    if(changed==null||changed.contains(identity.key())||!currentKeys.contains(identity.key()))continue;
                    c.metadata.add(identity);
                }
                samples.add(sample);
            }
            // Incompatible samples stay in their registry snapshot. Even untrusted
            // measurements from them would become B's history if imported here.
            c.model=ResearchMemory.merge(c.model,ResearchMemory.restore(facts,samples));
        }
    }
    private static boolean compatible(ResearchMemory.Fact fact,Map<String,String> old,
                                      Map<String,String> now,Set<String> changed){
        if(!dependsOnDefinitions(fact.source()))
            return !fact.source().equals("live:native.harmful_effect")||!old.isEmpty();
        String definition=fact.definition();
        if(definition.isEmpty()){
            definition=fact.key();
            if(!fact.source().startsWith("world:")&&(changed==null||changed.contains(definition)))return false;
        }
        String row=old.get(definition);
        return row!=null&&!row.isEmpty()&&row.equals(now.get(definition));
    }
    private static void invalidateWorldFacts(ServerPlayer p,Context c,int revision){
        var current=definitions(p.server,revision);
        boolean definitionsChanged=!current.fingerprint().equals(c.fingerprint);
        if(definitionsChanged||c.worldRevision==-1){
            var rows=definitionsChanged?changedRows(c.definitions,current.rows()):Set.<String>of();
            var changed=withCanonicalKeys(rows);
            var validated=withoutStaleDefinitions(c.model,c.metadata,changed,rows);
            // A removed fact may have been hiding a prepared one.
            if(validated!=c.model){
                c.model=validated;
                for(var fact:SEEDS)c.model.learnFact(fact);
                c.dirty=true;
            }
            if(definitionsChanged){
                if(changed==null)c.metadata.clear();else c.metadata.removeIf(row->changed.contains(row.key()));
                if(rows==null)c.pendingStudy=null;
                else if(c.pendingStudy!=null){
                    c.pendingStudy.retainAll(current.rows().keySet());
                    for(String key:rows)if(current.rows().containsKey(key))c.pendingStudy.add(key);
                }
                c.fingerprint=current.fingerprint();c.dirty=true;
                SmartAttackAnalyzer.invalidatePatterns(p,changed);
            }
        }
        c.definitions=current.rows();
        c.worldRevision=revision;
    }
    /** Empirical data are collected only from attributed gameplay, never from reference examples. */
    public static ResearchMemory.Proposal observe(ServerPlayer p,ResearchMemory.Context identity,
            AdaptationAnalysis.Decision decision,double raw,double actual){
        return observe(p,identity,decision,raw,actual,identity.key());
    }
    public static ResearchMemory.Proposal observe(ServerPlayer p,ResearchMemory.Context identity,
            AdaptationAnalysis.Decision decision,double raw,double actual,String definition){
        Context c=context(p);
        String ability=DamageCategories.canonicalKey(definition);
        var canonical=new ResearchMemory.Context(ability,identity.owner(),identity.direct(),identity.effects(),identity.phase(),identity.range());
        if(acceptsObservations(p)){
            boolean trusted=LearnedPatterns.trusted(decision.reason(),decision.confidence());
            boolean definitionBacked=definitionBacked(decision.reason());
            long tick=p.serverLevel().getGameTime();
            if(c.observedTick!=tick){c.observedTick=tick;c.observedThisTick.clear();}
            // At most one empirical sample per source/context/tick. Alias callbacks must not
            // manufacture three independent examples from one impact; rapid same-tick hits
            // remain fully counted by the separate adaptation/acceleration engine.
            if(c.observedThisTick.add(canonical)){
                c.model.observe(canonical,decision.profile(),trusted,raw,actual,p.getMaxHealth());
                if(trusted){if(definitionBacked)c.metadata.add(canonical);else c.metadata.remove(canonical);}
            }
            if(trusted)c.model.learnFact(new ResearchMemory.Fact(identity.key(),decision.profile(),decision.confidence(),
                    "live:"+decision.reason(),definitionBacked?definition:""));
            c.dirty=true;
        }
        var proposed=c.model.infer(identity,canonical);
        if(proposed!=null&&(proposed.reason().equals("learned.pretrained")||proposed.reason().equals("learned.research")))return proposed;
        return c.model.infer(canonical);
    }
    public static Status status(ServerPlayer p){
        Context c=context(p);int learned=0;for(var f:c.model.facts())if(!f.source().startsWith("seed:"))learned++;
        int inspected=c.inspected(),total=c.definitions.size();
        return new Status(mode(p),pretrained(),SEEDS.size(),learned,c.model.observationCount(),
                c.model.contradictionCount(),inspected,total,acceptWorldFacts(p)&&inspected<total);
    }
    /** NBT is batched during play; explicit save/clone/logout checkpoints include the latest model. */
    public static void checkpoint(ServerPlayer p,boolean force){
        Context c=MODELS.get(p);if(c==null)return;c=context(p);if(!c.dirty&&!c.archiveDirty)return;long now=p.serverLevel().getGameTime();
        if(!force&&now>=c.checkpoint&&now-c.checkpoint<200)return;
        var tag=new CompoundTag();tag.putInt("Schema",SCHEMA);tag.putString("Fingerprint",c.fingerprint);
        ListTag facts=new ListTag();for(var f:c.model.facts())if(!f.source().startsWith("seed:"))facts.add(StringTag.valueOf(JSON.toJson(f)));
        ListTag samples=new ListTag();for(var row:c.model.samples())samples.add(StringTag.valueOf(JSON.toJson(row)));
        ListTag metadata=new ListTag();for(var row:c.model.samples())if(c.metadata.contains(row.context()))metadata.add(StringTag.valueOf(JSON.toJson(row.context())));
        tag.put("Facts",facts);tag.put("Samples",samples);tag.put("Metadata",metadata);
        if(c.definitions!=null){var rows=new CompoundTag();c.definitions.forEach(rows::putString);tag.put("Definitions",rows);}
        if(c.pendingStudy!=null){
            var pending=new ListTag();
            for(String key:c.pendingStudy)pending.add(StringTag.valueOf(key));
            tag.put("PendingStudy",pending);
        }
        root(p).put(FLAVOR,tag);
        c.checkpoint=now;c.dirty=false;
        var retainedSamples=c.model.samples();
        var retainedMetadata=new HashSet<ResearchMemory.Context>();
        for(var sample:retainedSamples)if(c.metadata.contains(sample.context()))retainedMetadata.add(sample.context());
        c.metadata.retainAll(retainedMetadata);
        if(share()){
            var scope=new LearningArchive.Scope(c.fingerprint,c.definitions);
            var learned=c.model.facts().stream().filter(f->!f.source().startsWith("seed:")).toList();
            var snapshot=new LearningArchive.Snapshot(scope,learned,retainedSamples,Set.copyOf(retainedMetadata));
            LearningArchive.save(archivePath(p),snapshot,!c.archiveKnown);
        }
        c.archiveDirty=false;
    }
    private static Map<String,String> readDefinitions(CompoundTag tag){
        if(!tag.contains("Definitions",Tag.TAG_COMPOUND))return null;
        var rows=new HashMap<String,String>();var saved=tag.getCompound("Definitions");
        for(String key:saved.getAllKeys())rows.put(key,saved.getString(key));
        return rows;
    }
    private static List<ResearchMemory.Context> readMetadata(CompoundTag tag){
        var result=new ArrayList<ResearchMemory.Context>();var list=tag.getList("Metadata",Tag.TAG_STRING);
        for(int i=0;i<list.size();i++)try{String value=list.getString(i);if(value.length()<=2048){var context=JSON.fromJson(value,ResearchMemory.Context.class);if(context!=null&&!context.key().isBlank())result.add(context);}}catch(RuntimeException ignored){}
        return result;
    }
    private static ResearchMemory readNbt(CompoundTag tag){
        var facts=new ArrayList<ResearchMemory.Fact>();var samples=new ArrayList<ResearchMemory.Sample>();
        var fs=tag.getList("Facts",Tag.TAG_STRING);for(int i=0;i<fs.size();i++)try{
            String value=fs.getString(i);if(value.length()<=2048){var f=JSON.fromJson(value,ResearchMemory.Fact.class);if(f!=null&&!f.source().startsWith("seed:"))facts.add(f);}
        }catch(RuntimeException ignored){}
        var ss=tag.getList("Samples",Tag.TAG_STRING);for(int i=0;i<ss.size();i++)try{
            String value=ss.getString(i);if(value.length()<=8192){var s=JSON.fromJson(value,ResearchMemory.Sample.class);if(s!=null)samples.add(s);}
        }catch(RuntimeException ignored){}
        return ResearchMemory.restore(facts,samples);
    }
    private static boolean share(){return !LearningConfig.SPEC.isLoaded()||LearningConfig.SHARE_ACROSS_WORLDS.get();}
    private static Path archivePath(ServerPlayer p){return OutsideServer.home().resolve("learning").resolve(FLAVOR).resolve(p.getUUID()+".json");}
    public static void forget(ServerPlayer p){MODELS.remove(p);}
    public static void clear(ServerPlayer p){
        var model=new ResearchMemory();for(var f:SEEDS)model.learnFact(f);
        var c=new Context(model);c.dirty=true;MODELS.put(p,c);
        if(share()){
            LearningArchive.clear(archivePath(p));
            c.archiveKnown=true;
        }
        checkpoint(p,true);
    }
    @SubscribeEvent public static void tick(TickEvent.PlayerTickEvent event){
        if(event.phase==TickEvent.Phase.END&&event.player instanceof ServerPlayer p&&p.tickCount%200==0)checkpoint(p,false);
    }
    @SubscribeEvent(priority=EventPriority.HIGHEST) public static void clone(PlayerEvent.Clone event){
        if(event.getOriginal() instanceof ServerPlayer old&&event.getEntity() instanceof ServerPlayer replacement){
            checkpoint(old,true);replacement.getPersistentData().put(ROOT,root(old).copy());
            Context previous=MODELS.remove(old);if(previous!=null){var copy=new Context(ResearchMemory.restore(previous.model.facts(),previous.model.samples()));copy.worldRevision=previous.worldRevision;copy.fingerprint=previous.fingerprint;copy.definitions=previous.definitions;copy.pendingStudy=previous.pendingStudy==null?null:new LinkedHashSet<>(previous.pendingStudy);copy.metadata.addAll(previous.metadata);copy.loading=previous.loading;copy.archiveKnown=previous.archiveKnown;copy.archiveDirty=previous.archiveDirty;MODELS.put(replacement,copy);}
        }
    }
    @SubscribeEvent(priority=EventPriority.HIGHEST) public static void logout(PlayerEvent.PlayerLoggedOutEvent event){
        if(event.getEntity() instanceof ServerPlayer p){checkpoint(p,true);forget(p);}
    }
    @SubscribeEvent(priority=EventPriority.HIGHEST) public static void stopping(ServerStoppingEvent event){
        for(var p:event.getServer().getPlayerList().getPlayers())checkpoint(p,true);
        awaitIO();
    }
    private static void awaitIO(){LearningArchive.awaitIO();}
    @SubscribeEvent public static void started(ServerStartedEvent event){definitions(event.getServer(),WorldStudy.registryRevision(null));DeathTexts.warm();}
    @SubscribeEvent public static void stopped(ServerStoppedEvent event){MODELS.clear();DEFINITIONS.clear();}
    /** Validate a cache once at world load/reload; normal hits use this constant-time cached value. */
    private static Definitions definitions(MinecraftServer server,int revision){
        var cached=DEFINITIONS.get(server);if(cached!=null&&cached.revision()==revision)return cached;
        if(server.overworld()==null)return new Definitions(revision,"unavailable",Map.of());
        long start=System.nanoTime();
        try{
            var digest=MessageDigest.getInstance("SHA-256");
            put(digest,"learning-schema-1");
            var registry=server.overworld().registryAccess().registryOrThrow(Registries.DAMAGE_TYPE);
            // One row per definition: a new release or one changed tag must cost only what really changed.
            var rows=new TreeMap<String,String>();
            registry.holders().forEach(h->rows.put("damage:"+h.key().location(),h.tags().map(t->t.location().toString()).sorted().reduce((a,b)->a+","+b).orElse("")+"|"+Objects.toString(DamageCategories.vanillaProfile(h),"")));
            ForgeRegistries.MOB_EFFECTS.getValues().forEach(effect->{
                String attributes=effect.getAttributeModifiers().entrySet().stream().map(e->Objects.toString(ForgeRegistries.ATTRIBUTES.getKey(e.getKey()),"unregistered")+":"+e.getValue().getAmount()+":"+e.getValue().getOperation()).sorted().reduce((a,b)->a+","+b).orElse("");
                rows.put("effect:"+ForgeRegistries.MOB_EFFECTS.getKey(effect),effect.getCategory()+"|"+DamageCategories.isHarmful(effect)+"|"+DamageCategories.effectProfile(effect)+"|"+attributes);
            });
            rows.forEach((key,row)->put(digest,key+"|"+row));
            rows.replaceAll((key,row)->Integer.toHexString(row.hashCode()));
            var result=new Definitions(revision,HexFormat.of().formatHex(digest.digest()),rows);DEFINITIONS.put(server,result);
            LogUtils.getLogger().info("Learning definition cache validated in {} ms",(System.nanoTime()-start)/1_000_000.0);return result;
        }catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
    }
    private static void put(MessageDigest digest,String value){digest.update(value.getBytes(StandardCharsets.UTF_8));digest.update((byte)0);}
    private static boolean readPretrained(){
        try(var in=LearningController.class.getResourceAsStream("/META-INF/adaptation-learning.properties")){
            if(in==null)return true;var properties=new Properties();properties.load(in);return Boolean.parseBoolean(properties.getProperty("pretrained","true"));
        }catch(IOException ignored){return false;}
    }
    private static List<ResearchMemory.Fact> readSeeds(){
        if(!pretrained())return List.of();
        try(var in=LearningController.class.getResourceAsStream("/knowledge/pretrained-v1.json")){
            if(in==null)return List.of();byte[] bytes=in.readNBytes(2_000_001);if(bytes.length>2_000_000)return List.of();
            SeedPack pack=JSON.fromJson(new String(bytes,StandardCharsets.UTF_8),SeedPack.class);
            if(pack==null||pack.schema()!=SCHEMA||pack.facts()==null)return List.of();
            return pack.facts().stream().filter(Objects::nonNull).filter(f->f.source().startsWith("seed:")&&f.confidence()<=80).limit(2000).toList();
        }catch(IOException|RuntimeException error){LogUtils.getLogger().warn("Prepared learning knowledge unavailable: {}",error.toString());return List.of();}
    }
}
