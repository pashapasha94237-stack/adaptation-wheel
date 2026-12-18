package ru.pasha.adaptationwheel.server;

import com.google.common.collect.MapMaker;
import net.minecraft.ChatFormatting;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import ru.pasha.adaptationwheel.core.WheelTurnCadence;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.boss.EnderDragonPart;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.enderdragon.phases.EnderDragonPhase;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.*;
import net.minecraftforge.event.entity.player.*;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.*;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.MetaConfig;
import ru.pasha.adaptationwheel.core.MetaMechanic;
import ru.pasha.adaptationwheel.core.AdaptationState;
import ru.pasha.adaptationwheel.core.AdaptationProfile;
import ru.pasha.adaptationwheel.core.AdaptationTimings;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.damagesource.DamageTypes;
import ru.pasha.adaptationwheel.net.WheelNetwork;
import java.util.*;

/** Server-only equipment, mitigation, exposure, persistence and boss execution. */
public final class AdaptationEvents {
    // Vanilla reassigns the replacement player's entity id after Forge Clone.
    private static final Map<ServerPlayer,WheelTurnCadence> TURN_SOUNDS = new MapMaker().weakKeys().makeMap();
    private static final Map<ServerPlayer,AdaptationState> STATES = new MapMaker().weakKeys().makeMap();
    private static final Map<ServerPlayer,List<Hit>> RECEIVED_DAMAGE = new MapMaker().weakKeys().makeMap();
    private static final int VANILLA_DAMAGE = 1, MOD_DAMAGE = 2, BOSS_RESUMPTION = 4;
    private static final String WITHER_BOSS = "mob:minecraft:wither";
    private record Hit(String key,boolean boss,AdaptationProfile profile,DamageSource source,
                       int receipts,double raw,double actual,Event event) {
        boolean resumption() { return receipts == BOSS_RESUMPTION; }
        boolean accepted() {
            if (resumption()) return event.isCanceled();
            return (receipts & MOD_DAMAGE) != 0 || event == null
                    || event instanceof LivingDamageEvent damage && !damage.isCanceled() && damage.getAmount() > 0;
        }
        double healthDamage() {
            if (event instanceof LivingDamageEvent damage && !damage.isCanceled())
                return (receipts & MOD_DAMAGE) == 0 ? damage.getAmount() : Math.max(damage.getAmount(), actual);
            return actual;
        }
    }
    private AdaptationEvents() {}
    public static boolean equipped(Player player) { return player.getItemBySlot(EquipmentSlot.HEAD).is(AdaptationWheel.WHEEL.get()); }
    public static boolean active(ServerPlayer player) { return equipped(player) && state(player).enabled(); }
    public static AdaptationState state(ServerPlayer player) { return STATES.computeIfAbsent(player,AdaptationEvents::loadState); }

    /** Reads the stored checkpoint. Live server progress is available through state(ServerPlayer). */
    public static AdaptationState loadState(Player player) {
        CompoundTag tag = player.getPersistentData().getCompound(AdaptationWheel.MOD_ID);
        boolean enabled = !tag.contains("Enabled") || tag.getBoolean("Enabled");
        if (tag.getInt("Version") >= 2) {
            Map<String,AdaptationState.Snapshot> entries = new LinkedHashMap<>();
            ListTag list = tag.getList("Entries",Tag.TAG_COMPOUND);
            for (int i=0;i<list.size();i++) {
                CompoundTag entry = list.getCompound(i);
                String key=migrateKey(entry.getString("Key"));
                if(RETIRED.contains(key))continue;
                AdaptationProfile profile=AdaptationProfile.forKey(key,entry.getBoolean("Boss"));
                if(entry.contains("Profile")) try { profile=AdaptationProfile.valueOf(entry.getString("Profile")); }
                    catch(IllegalArgumentException ignored) { }
                var anchor=readProfile(entry,"AnalysisAnchorProfile");
                int anchorTicks=entry.getInt("AnalysisAnchorTicks");
                if(anchorTicks<20 || anchorTicks>ru.pasha.adaptationwheel.core.StageDurations.MAX_SECONDS*20)anchor=null;
                int activeTicks=anchor==null?entry.getInt("AnalysisActiveDuration"):anchorTicks;
                // Two saved rows can fold into one key (player_explosion into explosion): the earned stage survives.
                entries.merge(key,new AdaptationState.Snapshot(key,entry.getBoolean("Enabled"),
                        entry.getBoolean("Boss"),entry.getInt("Stage"),entry.getDouble("Work"),
                        entry.getInt("Hits"),entry.getBoolean("Running"),profile,
                        readTimings(entry),activeTicks,entry.getInt("AnalysisConfidence"),entry.getString("AnalysisReason"),entry.getInt("AnalysisObservations"),readProfile(entry,"ManualProfile"),anchor),
                        (a,b) -> b.stage()>a.stage()||b.stage()==a.stage()&&b.work()>a.work() ? b : a);
            }
            AdaptationState restored=AdaptationState.restore(enabled,List.copyOf(entries.values()),tag.getLong("Revision"));
            restored.setNightVisionEnabled(!tag.contains("NightVisionEnabled") || tag.getBoolean("NightVisionEnabled"));
            return restored;
        }
        Set<String> complete = new LinkedHashSet<>();
        ListTag completed = tag.getList("Completed",Tag.TAG_STRING);
        for (int i=0;i<completed.size();i++) { String key=migrateKey(completed.getString(i)); if(!RETIRED.contains(key))complete.add(key); }
        Map<String,Integer> pending = new LinkedHashMap<>();
        ListTag list = tag.getList("Pending",Tag.TAG_COMPOUND);
        for (int i=0;i<list.size();i++) {
            CompoundTag e = list.getCompound(i);
            String key=migrateKey(e.getString("Category"));
            if(!RETIRED.contains(key))pending.merge(key,e.getInt("Elapsed"),Math::max);
        }
        return AdaptationState.restore(enabled,complete,pending,tag.getLong("Revision"));
    }
    public static void save(ServerPlayer player) {
        save(player, state(player));
    }

    /** Called before Forge copies persistentData into the entity's save tag. */
    public static void beforeEntitySave(Entity entity) {
        if (!(entity instanceof ServerPlayer player) || !player.server.isSameThread()) return;
        // A logout checkpoint already exists once the live state is removed. An unloaded
        // player may also be serialized with legacy data before the wheel has read it.
        AdaptationState live = STATES.get(player);
        if (live != null) save(player, live);
    }

    private static void save(ServerPlayer player, AdaptationState state) {
        CompoundTag tag = new CompoundTag();
        tag.putInt("Version",5); tag.putBoolean("Enabled",state.enabled()); tag.putLong("Revision",state.revision());
        tag.putBoolean("NightVisionEnabled",state.nightVisionEnabled());
        ListTag list = new ListTag();
        for (AdaptationState.Snapshot p : state.snapshots()) {
            CompoundTag e = new CompoundTag();
            e.putString("Key",p.key()); e.putBoolean("Enabled",p.enabled()); e.putBoolean("Boss",p.boss());
            e.putString("Profile",p.profile().name());
            if(p.manualProfile()!=null)e.putString("ManualProfile",p.manualProfile().name());
            e.putInt("Stage",p.stage()); e.putDouble("Work",p.work()); e.putInt("Hits",p.hits()); e.putBoolean("Running",p.running());
            if(p.analyzedDurations()!=null){int[] timings=new int[5];for(int n=0;n<5;n++)timings[n]=p.analyzedDurations().ticks(n);e.putIntArray("AnalysisTimings",timings);}
            e.putInt("AnalysisActiveDuration",p.frozenDuration());e.putInt("AnalysisConfidence",p.analysisConfidence());e.putString("AnalysisReason",p.analysisReason());e.putInt("AnalysisObservations",p.analysisObservations());
            if(p.activeTimingProfile()!=null && p.activeTimingProfile()!=p.category()){
                e.putString("AnalysisAnchorProfile",p.activeTimingProfile().name());e.putInt("AnalysisAnchorTicks",p.activeDuration());
            }
            list.add(e);
        }
        tag.put("Entries",list);
        SmartAttackAnalyzer.write(player,tag);
        CombatObserver.write(player,tag);
        player.getPersistentData().put(AdaptationWheel.MOD_ID,tag);
    }
    private static AdaptationProfile readProfile(CompoundTag entry,String key){
        try{return entry.contains(key)?AdaptationProfile.valueOf(entry.getString(key)):null;}catch(IllegalArgumentException unknown){return null;}
    }
    private static ru.pasha.adaptationwheel.core.StageDurations readTimings(CompoundTag entry){
        int[] t=entry.getIntArray("AnalysisTimings");if(t.length!=5)return null;
        try{return new ru.pasha.adaptationwheel.core.StageDurations(t[0],t[1],t[2],t[3],t[4]);}catch(IllegalArgumentException invalid){return null;}
    }
    /** Adaptations that no longer exist; their saved rows are dropped on load (landscape memory left with Distant Horizons in 4.49.0). */
    static final Set<String> RETIRED=Set.of("environment:landscape_memory","environment:silent_world","environment:console_commands","environment:wheel_update","environment:foreign_mods","environment:defeat_memory");
    static String migrateKey(String key) {
        return switch(key) {
            case "damage:minecraft:starve" -> AdaptationProfile.HUNGER_KEY;
            case "damage:minecraft:freeze" -> AdaptationProfile.COLD_KEY;
            case "damage:minecraft:magic" -> NegativeEffects.key(MobEffects.HARM);
            case "damage:minecraft:wither" -> NegativeEffects.key(MobEffects.WITHER);
            case "damage:minecraft:player_explosion", "damage:minecraft:unattributed_fireball" -> DamageCategories.canonicalKey(key);
            default -> DamageCategories.sharedDamageKey(key);
        };
    }
    public static void saveAndSync(ServerPlayer player) { save(player); WheelNetwork.sync(player); }
    /** The chat line for a stage just reached, by time or (for a higher stage) by command. */
    static void announceStage(ServerPlayer player,String key) {
        int stage = state(player).stage(key);
        WheelAdvancements.stage(player,stage);
        if(ru.pasha.adaptationwheel.core.MetaMechanic.fromKey(key)!=null){player.displayClientMessage(Component.translatable("meta.adaptationwheel.stage_complete",DamageCategories.displayName(key),stage).withStyle(ChatFormatting.GOLD),false);return;}
        if(stage==5&&key.startsWith("mob:")&&WorldSlash.unlocked(player))
            player.displayClientMessage(Component.translatable("message.adaptationwheel.world_slash_unlocked").withStyle(ChatFormatting.LIGHT_PURPLE),false);
        var row=state(player).snapshot(key);
        player.displayClientMessage(Component.translatable(stage == 5
                ? "message.adaptationwheel.existence" : "message.adaptationwheel.stage",
                // «Отравление: этап 4/4 пройден - защита 100%»: the stage number says what was completed; a boss has a fifth.
                DamageCategories.displayName(key),AdaptationState.reductionPercent(stage),stage,
                row!=null && row.boss() && AdaptationTimings.existenceEnabled()?5:4)
                .withStyle(ChatFormatting.GOLD),false);
    }
    static void playTurns(ServerPlayer player, int count) {
        WheelTurnCadence cadence = TURN_SOUNDS.computeIfAbsent(player, ignored -> new WheelTurnCadence());
        cadence.add(count);
        playDueTurn(player, cadence);
    }

    private static void playDueTurn(ServerPlayer player, WheelTurnCadence cadence) {
        long tick = player.serverLevel().getGameTime();
        if (cadence.startDue(tick)) {
            player.serverLevel().playSound(null, player.getX(), player.getY(), player.getZ(),
                    AdaptationWheel.ADAPTED_SOUND.get(), SoundSource.PLAYERS, 1, 1);
        } else if (cadence.idle(tick)) TURN_SOUNDS.remove(player);
    }

    /** A command raised a stage: what a completion does, except the optional heal. */
    static void stageGiven(ServerPlayer player,String key) {
        NegativeEffects.onCompletions(player,List.of(key));
        playTurns(player,1);
        announceStage(player,key);
    }
    public static void discardQueuedDamage(ServerPlayer player) { RECEIVED_DAMAGE.remove(player); GuardJournal.forget(player); }

    public static void discardQueuedDamage(ServerPlayer player,String key) {
        var hits = RECEIVED_DAMAGE.get(player);
        if (hits != null) hits.removeIf(hit -> hit.key().equals(key));
    }
    /** A persistent condition is one exposure, not an extra hit on every native tick. */
    public static void continuousExposure(ServerPlayer player,String key) {
        if(!active(player))return;
        var row=state(player).snapshot(key);
        if(row!=null && (!row.enabled() || row.running()))return;
        if(RECEIVED_DAMAGE.getOrDefault(player,List.of()).stream().anyMatch(h->h.key().equals(key)))return;
        SmartAttackAnalyzer.continuous(player,key);
        state(player).hit(key,false);
    }
    public static void acceptedDamage(ServerPlayer player,DamageSource source) {
        acceptedDamage(player,source,0);
    }
    public static void acceptedDamage(ServerPlayer player,DamageSource source,double amount) {
        if(!ModAttackCompatibility.directHealthWrite(player))queueDamage(player,source,MOD_DAMAGE,amount,null);
    }
    public static void recordExposure(ServerPlayer player,String key,boolean boss) {
        recordExposure(player,key,boss,null,0,0);
    }
    public static void recordExposure(ServerPlayer player,String key,boolean boss,DamageSource source,double raw,double actual) {
        AdaptationProfile profile=JujutsuCompatibility.techniqueKey(key)?JujutsuCompatibility.profile(key):AdaptationProfile.forKey(key,boss);
        if(key.startsWith("effect:")) {
            var id=net.minecraft.resources.ResourceLocation.tryParse(key.substring(7));
            var effect=id==null ? null : net.minecraftforge.registries.ForgeRegistries.MOB_EFFECTS.getValue(id);
            if(effect!=null) {
                if(!DamageCategories.isHarmful(effect)) return;
                profile=DamageCategories.effectProfile(effect);
            }
        }
        if(JujutsuCompatibility.techniqueKey(key) && RECEIVED_DAMAGE.getOrDefault(player,List.of()).stream().anyMatch(h->h.key().equals(key)))return;
        if(active(player) && state(player).categoryEnabled(key))
            RECEIVED_DAMAGE.computeIfAbsent(player,ignored -> new ArrayList<>()).add(new Hit(key,boss,profile,source,0,raw,actual,null));
    }
    private static void queueDamage(ServerPlayer player,DamageSource source,int receipt,double amount,LivingDamageEvent event) {
        if (!active(player)) return;
        var observed = exposures(player,source);
        if (observed.isEmpty()) return;
        List<Hit> hits = RECEIVED_DAMAGE.computeIfAbsent(player, ignored -> new ArrayList<>());
        source = ModAttackCompatibility.impactSource(player,source);
        double raw = ModAttackCompatibility.rawAmount(player,amount);
        for (var exposure : observed) {
            String key = exposure.key();
            if (!state(player).categoryEnabled(key) || ModAttackCompatibility.repeatedAccepted(player,key)) continue;
            if (JujutsuCompatibility.techniqueKey(key) && hits.stream().anyMatch(hit -> hit.key().equals(key))) continue;
            boolean paired = false;
            for (int i = 0; i < hits.size(); i++) {
                Hit hit = hits.get(i);
                if (!hit.key().equals(key) || !sameImpactSource(hit.source(),source)
                        || hit.resumption() || hit.receipts() == 0 || (hit.receipts() & receipt) != 0) continue;
                // First Aid's committed limb damage and vanilla's damage event can be two receipts for one impact.
                hits.set(i,new Hit(hit.key(),hit.boss(),hit.profile(),source,hit.receipts() | receipt,
                        Math.max(raw,hit.raw()),receipt == MOD_DAMAGE ? amount : hit.actual(),
                        event != null ? event : hit.event()));
                paired = true;
                break;
            }
            if (!paired) hits.add(new Hit(key,exposure.boss(),exposure.profile(),source,receipt,raw,amount,event));
        }
    }
    private static void resumeBlockedBoss(ServerPlayer player,Mitigation guard,DamageSource source,Event event) {
        if (guard.stage() != 4 || !AdaptationTimings.existenceEnabled()) return;
        source = ModAttackCompatibility.impactSource(player,source);
        if (!DamageCategories.boss(source)) return;
        // The guard may belong to the projectile. Resume the species that delivered this impact.
        String bossKey = DamageCategories.from(source,player);
        if (bossKey == null || !bossKey.startsWith("mob:")) return;
        var row = state(player).snapshot(bossKey);
        if (row == null || row.stage() != 4 || row.running() || !row.enabled()) return;
        RECEIVED_DAMAGE.computeIfAbsent(player, ignored -> new ArrayList<>()).add(
                new Hit(row.key(),true,row.profile(),source,BOSS_RESUMPTION,0,0,event));
    }
    private static boolean fromWitherBoss(DamageSource source) {
        Entity owner = source.getEntity();
        Entity direct = source.getDirectEntity();
        return owner!=null && owner.getType()==EntityType.WITHER
                || direct!=null && direct.getType()==EntityType.WITHER;
    }
    private static boolean sameImpactSource(DamageSource contact,DamageSource damage) {
        // Damage hooks may rebuild a DamageSource. Object identity alone then
        // mistakes the downstream health event for another attack.
        return contact==damage || contact!=null && contact.typeHolder().equals(damage.typeHolder())
            && contact.getEntity()==damage.getEntity() && contact.getDirectEntity()==damage.getDirectEntity();
    }

    private static List<DamageCategories.Exposure> exposures(ServerPlayer player,DamageSource source) {
        // Rebuilt JJC/First Aid notifications belong to the original physical
        // contact. Classify and correlate them using that same source.
        source=ModAttackCompatibility.impactSource(player,source);
        var create = DamageCategories.createExposure(source);
        if (create != null) return List.of(create);
        List<DamageCategories.Exposure> result=new ArrayList<>();
        var analyzed=DamageCategories.analyze(source,player);
        if(analyzed.isEmpty()) return List.of();
        // The native fang hook identifies this hit even if another mod called the entity's tick.
        if(DamageCategories.isOwnerlessFang(source)) return analyzed;
        String disease=T2SCompatibility.damageCause();
        if(disease!=null && source.getEntity()==null && source.getDirectEntity()==null)
            return List.of(new DamageCategories.Exposure(disease,AdaptationProfile.forKey(disease,false),false));
        // The native status tick has no attacker. Only attributed boss damage can teach its species.
        boolean directWither = source.is(DamageTypes.WITHER) && fromWitherBoss(source);
        result.addAll(JujutsuCompatibility.exposures(source));
        boolean shared=DamageCategories.usesSharedDamage(source)
                && result.stream().noneMatch(exposure -> JujutsuCompatibility.techniqueKey(exposure.key()));
        var precise=ModAttackCompatibility.exposure(player,source);
        if(precise==null)precise=ObservedAbilities.exposure(source);
        // A plain blow of a mod creature: its own row already says everything, a second one would only split the stages.
        if(precise!=null&&!shared&&!DamageCategories.plainMelee(source))result.add(precise);
        for(var exposure:analyzed) {
            if (directWither && exposure.key().equals(NegativeEffects.key(MobEffects.WITHER))) continue;
            boolean harm=exposure.key().equals(NegativeEffects.key(MobEffects.HARM));
            if(harm && source.is(DamageTypes.MAGIC) && player.hasEffect(MobEffects.POISON))
                result.add(new DamageCategories.Exposure(NegativeEffects.key(MobEffects.POISON),DamageCategories.effectProfile(MobEffects.POISON),false));
            // A mod's effect ticking through plain magic damage already has its own key: it is not Instant Damage.
            // The precise row is this hit; beside it a shared type like arrow or generic would start a second adaptation.
            else if(precise==null || shared || exposure.key().startsWith("mob:")) result.add(exposure);
        }
        return List.copyOf(result);
    }
    record Mitigation(String sourceKey, String key, int stage, double multiplier) {
        int percent() { return (int)Math.round((1 - multiplier) * 100); }
    }

    private static Mitigation mitigation(ServerPlayer player,DamageSource source) {
        source=ModAttackCompatibility.impactSource(player,source);
        if (source.is(DamageTypes.FELL_OUT_OF_WORLD)) {
            var mechanic = ru.pasha.adaptationwheel.core.MetaMechanic.VOID_FALL;
            int stage = MetaServer.active(player, mechanic) ? state(player).stage(mechanic.key) : 0;
            double multiplier = 1 - ru.pasha.adaptationwheel.core.StageProtections.DEFAULTS.percent(stage) / 100.0;
            return new Mitigation(mechanic.key, stage > 0 ? mechanic.key : "", stage, multiplier);
        }
        var exposures=exposures(player,source);
        var state=state(player);
        if (source.is(DamageTypes.WITHER) && source.getEntity()==null && source.getDirectEntity()==null
                && state.existenceAdapted(WITHER_BOSS)) {
            // Existence mastery can protect from lingering wither damage without crediting it as a boss hit.
            String effect=NegativeEffects.key(MobEffects.WITHER);
            if (exposures.stream().anyMatch(exposure -> exposure.key().equals(effect)))
                return new Mitigation(effect,WITHER_BOSS,5,0);
        }
        boolean precise=exposures.stream().anyMatch(e->e.key().startsWith("attack:"));
        boolean basicPhysical=DamageCategories.profile(source)==AdaptationProfile.PHYSICAL
                &&!(source.getDirectEntity() instanceof net.minecraft.world.entity.projectile.Projectile);
        boolean distinct=!precise&&(source.getEntity() instanceof LivingEntity||source.getDirectEntity() instanceof LivingEntity)
                &&exposures.stream().anyMatch(e->!e.key().startsWith("mob:")
                        &&(!basicPhysical||DamageCategories.sharedDamageFamily(e.key())));
        // Learning a creature's ordinary bite must not silently unlock immunity to its breath.
        // Species progress is still earned for its separate fifth existence stage.
        String sourceKey="";
        String winner="";
        double multiplier=1;
        int stage=0;
        for(var exposure : exposures) {
            String key=exposure.key();
            boolean mob=key.startsWith("mob:");
            if(sourceKey.isEmpty() || sourceKey.startsWith("mob:") && !mob || key.startsWith("attack:"))
                sourceKey=key;
            if(precise && !key.startsWith("attack:") && !mob) continue;
            if((precise || distinct) && mob && !state.existenceAdapted(key)) continue;
            double factor=state.damageMultiplier(key);
            int degree=state.stage(key);
            if(factor<multiplier || factor==multiplier && factor<1 && degree>stage) {
                winner=key; multiplier=factor; stage=degree;
            }
        }
        // Plain blows stopped starting a row of their own in 4.43; what was earned on one before that still protects.
        var earned=DamageCategories.plainMelee(source)?ModAttackCompatibility.exposure(player,source):null;
        if(earned!=null) {
            double factor=state.damageMultiplier(earned.key());
            int degree=state.stage(earned.key());
            if(factor<multiplier || factor==multiplier && factor<1 && degree>stage) {
                winner=earned.key(); multiplier=factor; stage=degree;
            }
        }
        if(sourceKey.isEmpty()) sourceKey=source.typeHolder().unwrapKey()
                .map(type -> "damage:"+type.location()).orElse("damage:adaptationwheel:unknown");
        return new Mitigation(sourceKey,winner,stage,multiplier);
    }
    static double expectedMultiplier(ServerPlayer player,DamageSource source){return mitigation(player,source).multiplier();}

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void onAttack(LivingAttackEvent event) {
        if (event.getAmount() <= 0 || !(event.getEntity() instanceof ServerPlayer player) || !active(player)) return;
        var guard=mitigation(player,event.getSource());
        if (guard.multiplier()==0 && !event.isCanceled()) {
            event.setCanceled(true);
            GuardJournal.blocked(player,event.getSource(),guard,event);
            resumeBlockedBoss(player,guard,event.getSource(),event);
        }
    }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void onHurt(LivingHurtEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !active(player)) return;
        if (event.isCanceled()) return;
        var guard=mitigation(player,event.getSource());
        float incoming=event.getAmount();
        if (guard.multiplier()==0) {
            event.setCanceled(true);
            if(incoming>0) {
                GuardJournal.blocked(player,event.getSource(),guard,event);
                resumeBlockedBoss(player,guard,event.getSource(),event);
            }
        } else {
            event.setAmount((float)(incoming*guard.multiplier()));
            if(incoming>0) GuardJournal.hurt(player,event,guard);
        }
    }
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void onDamage(LivingDamageEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        GuardJournal.damage(player,event);
        if (event.getAmount() <= 0) return;
        if (event.getSource().is(DamageTypes.FELL_OUT_OF_WORLD)) {
            if (MetaServer.active(player,MetaMechanic.VOID_FALL)) RECEIVED_DAMAGE
                    .computeIfAbsent(player, ignored -> new ArrayList<>()).add(new Hit(MetaMechanic.VOID_FALL.key,
                            false,AdaptationProfile.ENVIRONMENT,event.getSource(),VANILLA_DAMAGE,0,0,event));
        } else if (!ModAttackCompatibility.directHealthWrite(player)) {
            queueDamage(player,event.getSource(),VANILLA_DAMAGE,event.getAmount(),event);
        }
    }
    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void onHeal(LivingHealEvent event) {
        if(event.getAmount()>0 && event.getEntity() instanceof ServerPlayer player) GuardJournal.beforeHeal(player);
    }

    /** Public for event integration tests; the actual attack callback invokes this same path. */
    public static boolean executeAdaptedBoss(ServerPlayer player,Entity entity) {
        LivingEntity target = entity instanceof EnderDragonPart part ? part.parentMob
                : entity instanceof LivingEntity living ? living : null;
        var sword = player.getMainHandItem();
        if (target == null || !target.isAlive() || !DamageCategories.boss(target)
                || !sword.is(AdaptationWheel.EXTERMINATION_SWORD.get()) || player.getAttackStrengthScale(0.5F) < 1.0F
                || !active(player) || !AdaptationTimings.oneHitKillEnabled()
                || !state(player).existenceAdapted(DamageCategories.forEntity(target))) return false;
        DamageSource source = player.damageSources().playerAttack(player);
        if (target.isInvulnerableTo(source)) return false;
        if (target instanceof EnderDragon dragon) {
            if (!SwordAbilities.executionHit(player,dragon,source,() -> dragon.hurt(dragon.head,source,Float.MAX_VALUE))) return false;
            // Keep the dragon's native dying animation and loot even when its phase clamps the first hit.
            if (dragon.getHealth() > 0) dragon.setHealth(0);
            dragon.getPhaseManager().setPhase(EnderDragonPhase.DYING);
        } else if (!SwordAbilities.executionHit(player,target,source,() -> target.hurt(source,Float.MAX_VALUE))) return false;
        player.resetAttackStrengthTicker();
        sword.hurtAndBreak(1,player,owner -> owner.broadcastBreakEvent(InteractionHand.MAIN_HAND));
        return true;
    }
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void onPlayerAttack(AttackEntityEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && executeAdaptedBoss(player,event.getTarget()))
            event.setCanceled(true);
    }

    @SubscribeEvent public static void onTick(TickEvent.PlayerTickEvent event) {
        if (!(event.player instanceof ServerPlayer player)) return;
        if(event.phase==TickEvent.Phase.START) { CombatObserver.start(player);NegativeEffects.beforeTick(player);NegativeEffects.sustainHunger(player); return; }
        var cadence = TURN_SOUNDS.get(player);
        if (cadence != null) {
            if (player.isAlive() && active(player)) playDueTurn(player, cadence);
            else TURN_SOUNDS.remove(player);
        }
        CombatObserver.finish(player);
        NegativeEffects.observeEnvironment(player);
        AdaptationState state = state(player);
        long beforeRevision=state.revision();
        List<Hit> received = RECEIVED_DAMAGE.remove(player);
        boolean changed = false;
        if (player.isAlive()) {
            Set<String> newlyStarted=new HashSet<>();
            if (received != null && active(player)) for (Hit hit : received) {
                if (!hit.accepted() || !state.categoryEnabled(hit.key())) continue;
                if (hit.key().equals(MetaMechanic.VOID_FALL.key)) {
                    var existing = state.snapshot(hit.key());
                    MetaServer.expose(player,MetaMechanic.VOID_FALL);
                    if (existing == null || !existing.running()) newlyStarted.add(hit.key());
                    continue;
                }
                if (hit.resumption()) {
                    var row = state.snapshot(hit.key());
                    if (row == null || row.running()) continue;
                } else {
                    SmartAttackAnalyzer.observe(player,hit.key(),hit.boss(),hit.profile(),hit.source(),hit.raw(),hit.healthDamage());
                }
                if (state.hit(hit.key(),hit.boss(),hit.profile())) {
                    newlyStarted.add(hit.key());
                    player.displayClientMessage(Component.translatable("message.adaptationwheel.started",
                            DamageCategories.displayName(hit.key())).withStyle(ChatFormatting.YELLOW),false);
                }
                changed = true;
            }
            // Give this tick to the stage that received the damage.
            if (active(player) && state.categoryEnabled(AdaptationProfile.DARK_KEY) && !DarknessLight.isDark(player))
                newlyStarted.add(AdaptationProfile.DARK_KEY);
            List<String> completed = state.tick(equipped(player),newlyStarted,AdaptationEvents::serverAllowsProgress);
            NegativeEffects.onCompletions(player,completed);
            if (!completed.isEmpty()) {
                if(AdaptationTimings.healAfterStage()) {
                    GuardJournal.beforeHeal(player);
                    player.setHealth(player.getMaxHealth());
                    FirstAidCompatibility.healAll(player);
                }
                playTurns(player,completed.size());
                for (String key: completed) announceStage(player,key);
                changed = true;
            }
        } else if (!state.pending().isEmpty()) { state.clearPendingOnDeath(); changed = true; }
        NegativeEffects.maintain(player);
        MobControlCompatibility.maintain(player);
        DarknessLight.update(player);
        boolean batched=MetaServer.tpsProfile(player);
        if ((!batched&&changed) || player.tickCount%(batched?20:10)==0 || state.revision()!=beforeRevision) WheelNetwork.sync(player);
    }
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void onJournalTick(TickEvent.ServerTickEvent event) {
        if(event.phase==TickEvent.Phase.END) {
            GuardJournal.finishServerTick(event.getServer());
            NeuralAdvisor.refreshSettings();
            DeepAttackReview.tick(event.getServer(), event.haveTime());
        }
    }
    /** Called from the vanilla death path once the Forge death event has been accepted. */
    public static void confirmDeath(ServerPlayer player) {
        state(player).clearPendingOnDeath();
        discardQueuedDamage(player);
        saveAndSync(player);
        NegativeEffects.clear(player);
        DarknessLight.clear(player);
    }
    public static boolean serverAllowsProgress(String key) {
        if (!key.startsWith("environment:")) return true;
        var mechanic = MetaMechanic.fromKey(key);
        return mechanic == null || MetaConfig.enabled(mechanic);
    }
    @SubscribeEvent public static void onClone(PlayerEvent.Clone event) {
        if (event.getEntity() instanceof ServerPlayer replacement) {
            AdaptationState old = event.getOriginal() instanceof ServerPlayer original ? state(original) : loadState(event.getOriginal());
            AdaptationState copy = AdaptationState.restore(old.enabled(),old.snapshots(),old.revision());
            copy.setNightVisionEnabled(old.nightVisionEnabled());
            if (event.isWasDeath()) copy.clearPendingOnDeath();
            STATES.put(replacement,copy);
            if(event.getOriginal() instanceof ServerPlayer original)SmartAttackAnalyzer.copy(original,replacement);
            if(event.getOriginal() instanceof ServerPlayer original)CombatObserver.copy(original,replacement);
            if (event.getOriginal() instanceof ServerPlayer original) { STATES.remove(original); discardQueuedDamage(original); }
            GuardJournal.forget(replacement);
            save(replacement);
        }
    }
    @SubscribeEvent public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) { saveAndSync(player); WheelAdvancements.catchUp(player); }
    }
    @SubscribeEvent public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            NegativeEffects.clear(player); DarknessLight.clear(player);
            DeepAttackReview.forget(player);
            save(player); STATES.remove(player); TURN_SOUNDS.remove(player); discardQueuedDamage(player);
            WheelNetwork.forget(player);
            SmartAttackAnalyzer.forget(player);
            CombatObserver.forget(player);
            NeuralAdvisor.forget(player);
        }
    }
    @SubscribeEvent public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) { GuardJournal.forget(player); saveAndSync(player); }
    }
    @SubscribeEvent public static void onDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) { TURN_SOUNDS.remove(player); GuardJournal.forget(player); DarknessLight.clear(player); saveAndSync(player); }
    }
    @SubscribeEvent public static void onTracking(PlayerEvent.StartTracking event) {
        if (event.getTarget() instanceof ServerPlayer subject && event.getEntity() instanceof ServerPlayer viewer)
            WheelNetwork.sendTo(subject,viewer);
    }
    @SubscribeEvent public static void onEquipment(LivingEquipmentChangeEvent event) {
        if (event.getSlot() == EquipmentSlot.HEAD && event.getEntity() instanceof ServerPlayer player) {
            if(!equipped(player)) GuardJournal.forget(player);
            if (event.getTo().is(AdaptationWheel.WHEEL.get())) WheelAdvancements.award(player,WheelAdvancements.WORN);
            saveAndSync(player);
        }
    }
    @SubscribeEvent public static void onCommands(RegisterCommandsEvent event) { AdaptationCommands.register(event.getDispatcher()); }
    @SubscribeEvent public static void onServerStopped(ServerStoppedEvent event) {
        GuardJournal.clear();
        CombatObserver.clearAll();
        NeuralAdvisor.reset();
        DarknessLight.clearAll(); NegativeEffects.clearAll(); STATES.clear(); RECEIVED_DAMAGE.clear(); TURN_SOUNDS.clear();
        WheelNetwork.clearServerState();
        SmartAttackAnalyzer.clearAll();
    }
}

