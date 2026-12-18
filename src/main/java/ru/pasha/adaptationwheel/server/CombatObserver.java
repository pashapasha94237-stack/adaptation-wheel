package ru.pasha.adaptationwheel.server;

import com.google.gson.Gson;
import com.google.common.collect.MapMaker;
import java.util.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.*;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.living.*;
import net.minecraftforge.eventbus.api.*;
import net.minecraftforge.registries.ForgeRegistries;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.core.*;

/** Native observations, boss/sequence memory and measured protection checks. */
public final class CombatObserver {
    private static final Gson JSON=new Gson();
    private static final String KNOWLEDGE_TAG = "CombatKnowledge";
    private static final String FINGERPRINTS_TAG = "CombatFingerprints";
    // Even escaped legacy fingerprints (up to 36 characters each) and a bounded summary
    // fit in NBT's 65,535-byte modified-UTF limit at this threshold.
    private static final int MAX_INLINE_FINGERPRINTS = 128;
    // Entity.hashCode follows the mutable runtime id. Weak keys use object identity instead.
    private static final Map<ServerPlayer,CombatKnowledge> KNOWLEDGE=new MapMaker().weakKeys().makeMap();
    private static final Map<ServerPlayer,HealthFrame> FRAMES=new MapMaker().weakKeys().makeMap();
    private record ActorIdentity(UUID uuid,net.minecraft.resources.ResourceLocation dimension,String key){}
    private static final Map<Entity,ActorIdentity> ACTOR_IDS=new MapMaker().weakKeys().makeMap();
    private static final class Contact {
        final String key;final UUID actor,direct;final long tick;final DamageSource source;
        final Set<String> effects=new TreeSet<>();
        Contact(String key,DamageSource source,long tick){this.key=key;this.source=source;this.tick=tick;actor=uuid(source.getEntity());direct=uuid(source.getDirectEntity());}

        boolean matchesEffect(Entity from) {
            UUID id = from.getUUID();
            if (id.equals(direct)) return true;
            // A caster without carrier information can only identify its own direct attack.
            return !(from instanceof Projectile) && id.equals(actor) && direct == null;
        }
    }
    private static UUID uuid(Entity entity) { return entity == null ? null : entity.getUUID(); }
    private static final Map<ServerPlayer,Deque<Contact>> CONTACTS=new MapMaker().weakKeys().makeMap();
    private static final class HealthFrame {
        final long tick;final float health,absorption;float lowestHealth;boolean uncertain;
        final Map<Event,String> blocks=new IdentityHashMap<>();
        HealthFrame(ServerPlayer p){tick=p.serverLevel().getGameTime();health=lowestHealth=p.getHealth();absorption=p.getAbsorptionAmount();}
        void sample(ServerPlayer p){lowestHealth=Math.min(lowestHealth,p.getHealth());}
    }
    private CombatObserver(){}
    public static CombatKnowledge knowledge(ServerPlayer p) {
        return KNOWLEDGE.computeIfAbsent(p, player -> read(player.getPersistentData().getCompound(AdaptationWheel.MOD_ID)));
    }

    static CombatKnowledge read(CompoundTag tag) {
        var rows = new ArrayList<CombatKnowledge.Saved>();
        var entries = tag.getList(KNOWLEDGE_TAG, Tag.TAG_STRING);
        var detached = tag.getCompound(FINGERPRINTS_TAG);
        for (int i = 0; i < entries.size(); i++) {
            CombatKnowledge.Saved row;
            try {
                row = JSON.fromJson(entries.getString(i), CombatKnowledge.Saved.class);
            } catch (RuntimeException malformedRow) {
                continue;
            }
            if (row == null || row.key() == null || row.summary() == null) continue;
            if (row.fingerprints() == null && detached.contains(row.key(), Tag.TAG_LIST)) {
                var stored = detached.getList(row.key(), Tag.TAG_STRING);
                var fingerprints = new ArrayList<String>(stored.size());
                for (int j = 0; j < stored.size(); j++) fingerprints.add(stored.getString(j));
                row = new CombatKnowledge.Saved(row.key(), fingerprints, row.summary());
            }
            rows.add(row);
        }
        return CombatKnowledge.restore(rows);
    }
    private static String id(Entity entity){return entity==null?"":Objects.toString(ForgeRegistries.ENTITY_TYPES.getKey(entity.getType()),"");}
    private static String phase(Entity entity){
        if(entity instanceof EnderDragon dragon)return "dragon:"+dragon.getPhaseManager().getCurrentPhase().getPhase().getId();
        if(entity instanceof WitherBoss wither)return wither.isPowered()?"wither:armored":"wither:normal";
        if(entity instanceof LivingEntity living&&living.getMaxHealth()>=100)return "health-band:"+Math.max(1,Math.min(4,(int)Math.ceil(living.getHealth()/living.getMaxHealth()*4)));
        return "";
    }
    private static CombatKnowledge.Fact fact(ServerPlayer p,String key,DamageSource source,CombatKnowledge.Kind kind,Entity actor,String effect){
        Entity owner=actor!=null?actor:source==null?null:source.getEntity(),direct=source==null?null:source.getDirectEntity();
        double distance=owner==null?0:owner.distanceTo(p);String range=owner==null?"unknown":distance<=4?"near":distance<=16?"medium":"far";
        // An already active poison may belong to another encounter. Only a source-attributed
        // application is evidence that this particular attack carries that effect.
        String effects=effect.isBlank()?attributedEffects(p,key,source):effect;
        String damage=source==null?"":source.typeHolder().unwrapKey().map(k->k.location().toString()).orElse(source.getMsgId());
        String actorId=actorId(owner);
        return new CombatKnowledge.Fact(key,actorId,id(owner),id(direct),damage,effects,range,phase(owner),kind,p.serverLevel().getGameTime());
    }
    private static String actorId(Entity owner){
        if(owner==null)return "";var dimension=owner.level().dimension().location();ActorIdentity cached=ACTOR_IDS.get(owner);
        if(cached!=null&&cached.uuid().equals(owner.getUUID())&&cached.dimension().equals(dimension))return cached.key();
        String key=UUID.nameUUIDFromBytes((owner.getUUID()+"|"+dimension).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
        if(ACTOR_IDS.size()>=512)ACTOR_IDS.clear();ACTOR_IDS.put(owner,new ActorIdentity(owner.getUUID(),dimension,key));return key;
    }
    private static String key(ServerPlayer p,DamageSource source){var precise=ModAttackCompatibility.exposure(p,source);if(precise==null)precise=ObservedAbilities.exposure(source);if(precise!=null)return precise.key();var analyzed=DamageCategories.analyze(source,p);if(analyzed.isEmpty())return "";return analyzed.stream().filter(e->!e.key().startsWith("mob:")).findFirst().orElse(analyzed.get(0)).key();}
    public static void describe(ServerPlayer p,String key,DamageSource source){
        if(!AdaptationEvents.active(p)||!AdaptationTimings.analysisEnabled())return;
        if(source==null&&knowledge(p).summary(key).variants()>0)return;
        knowledge(p).describe(fact(p,key,source,key.startsWith("effect:")?CombatKnowledge.Kind.DEBUFF:source!=null&&source.is(DamageTypeTags.IS_EXPLOSION)?CombatKnowledge.Kind.EXPLOSION:CombatKnowledge.Kind.IMPACT,null,""));
    }
    /** Exact committed native loss, measured before stage-completion healing can hide a leak. */
    public static void directHealth(ServerPlayer p,AutonomousHealthGuard.Site site,double loss,boolean expectedImmune){
        if(!AdaptationEvents.active(p)||!AdaptationTimings.analysisEnabled())return;
        var data=knowledge(p);
        data.describe(new CombatKnowledge.Fact(site.key(),"",site.mod()+":"+site.owner(),site.method(),"native:health_write","","unknown","",CombatKnowledge.Kind.IMPACT,p.serverLevel().getGameTime()));
        if(expectedImmune)data.protection(site.key(),loss>.001,loss);
    }
    public static void start(ServerPlayer p){
        HealthFrame old=FRAMES.get(p);if(old!=null&&old.tick!=p.serverLevel().getGameTime())finish(p);
        if(!AdaptationEvents.active(p)||!AdaptationTimings.analysisEnabled()){FRAMES.remove(p);CONTACTS.remove(p);}
        else if(p.serverLevel().getGameTime()%20==0)knowledge(p).expire(p.serverLevel().getGameTime());
    }
    /** Runs before wheel completion healing, so a healing animation cannot hide a leak. */
    public static void finish(ServerPlayer p){
        HealthFrame f=FRAMES.remove(p);if(f==null||f.blocks.isEmpty()||f.uncertain||!AdaptationEvents.active(p)||!AdaptationTimings.analysisEnabled())return;
        Set<String> immune = new HashSet<>();
        f.blocks.forEach((event, key) -> { if (event.isCanceled()) immune.add(key); });
        if (immune.isEmpty()) return;
        f.sample(p);double loss=Math.max(0,f.health-f.lowestHealth);
        // Expiring/removed absorption is not proof of an attack bypass. Mixed immune
        // contacts with HP loss cannot identify which ability caused it either.
        if(loss<=.05&&p.getAbsorptionAmount()+.05<f.absorption||loss>.05&&immune.size()>1)return;
        for(String key:immune)knowledge(p).protection(key,loss>.05,loss);
    }
    static void blocked(ServerPlayer p, String winningKey, Event event) {
        if (winningKey.isEmpty() || !AdaptationTimings.analysisEnabled()) return;
        HealthFrame frame = FRAMES.computeIfAbsent(p, HealthFrame::new);
        frame.sample(p);
        frame.blocks.put(event, winningKey);
    }

    @SubscribeEvent(priority=EventPriority.LOWEST) public static void damage(LivingDamageEvent event) {
        if (event.getEntity() instanceof ServerPlayer p && event.getAmount() > 0) {
            HealthFrame frame = FRAMES.computeIfAbsent(p, HealthFrame::new);
            frame.sample(p);
            frame.uncertain = true;
        }
    }
    /** Capture damage before native healing can make the end-of-tick HP look unchanged. */
    @SubscribeEvent(priority=EventPriority.HIGHEST,receiveCanceled=true) public static void healing(LivingHealEvent event){
        if(event.getEntity() instanceof ServerPlayer p){HealthFrame f=FRAMES.get(p);if(f!=null)f.sample(p);}
    }
    @SubscribeEvent(priority=EventPriority.LOWEST,receiveCanceled=true) public static void contact(LivingAttackEvent event){
        if(!(event.getEntity() instanceof ServerPlayer p)||!AdaptationEvents.active(p)||!AdaptationTimings.analysisEnabled()||event.getAmount()<=0)return;
        HealthFrame f = FRAMES.get(p);
        if (event.isCanceled() && (f == null || !f.blocks.containsKey(event))) return;
        if (f == null) f = FRAMES.computeIfAbsent(p, HealthFrame::new);
        DamageSource source=ModAttackCompatibility.impactSource(p,event.getSource());
        f.sample(p);
        if(DamageCategories.excluded(source.typeHolder())){f.uncertain=true;return;}
        String key=key(p,source);if(key.isBlank())return;
        if(source.getEntity()!=null || source.getDirectEntity()!=null){
            var recent=contacts(p);
            if(DeepAttackReview.enabled()&&recent.size()>=128)recent.removeFirst();
            recent.addLast(new Contact(key,source,p.serverLevel().getGameTime()));
        }
        var fact=fact(p,key,source,source.is(DamageTypeTags.IS_EXPLOSION)?CombatKnowledge.Kind.EXPLOSION:CombatKnowledge.Kind.IMPACT,null,"");
        var history=knowledge(p);history.describe(fact);history.event(fact);
    }
    private static void observed(ServerPlayer p,Entity owner,String key,CombatKnowledge.Kind kind,String effect){
        if(!AdaptationEvents.active(p)||!AdaptationTimings.analysisEnabled())return;
        var f=fact(p,key,null,kind,owner,effect);var history=knowledge(p);history.describe(f);history.event(f);
    }
    @SubscribeEvent public static void shot(EntityJoinLevelEvent event){
        if(event.getLevel().isClientSide()||!(event.getEntity() instanceof Projectile projectile)||!(projectile.getOwner() instanceof LivingEntity owner))return;
        String key="attack:projectile/"+id(projectile).replace(':','/');
        for(var p:event.getLevel().getEntitiesOfClass(ServerPlayer.class,projectile.getBoundingBox().inflate(48)))if(p!=owner&&p.hasLineOfSight(projectile))observed(p,owner,key,CombatKnowledge.Kind.PROJECTILE,"");
    }
    @SubscribeEvent public static void windup(LivingEntityUseItemEvent.Start event){
        var owner=event.getEntity();if(owner.level().isClientSide()||event.getDuration()<5||!Set.of(net.minecraft.world.item.UseAnim.BOW,net.minecraft.world.item.UseAnim.SPEAR,net.minecraft.world.item.UseAnim.CROSSBOW).contains(event.getItem().getUseAnimation()))return;
        for(var p:owner.level().getEntitiesOfClass(ServerPlayer.class,owner.getBoundingBox().inflate(32)))if(p!=owner&&p.hasLineOfSight(owner))observed(p,owner,"mob:"+id(owner),CombatKnowledge.Kind.WINDUP,"");
    }
    static void acceptedEffect(ServerPlayer p, MobEffect effect, Entity direct) {
        if (!DamageCategories.isHarmful(effect) || !AdaptationEvents.active(p) || !AdaptationTimings.analysisEnabled()) return;
        Entity owner = direct instanceof Projectile projectile ? projectile.getOwner() : direct;
        if (direct instanceof AreaEffectCloud cloud) owner = cloud.getOwner();
        String key = NegativeEffects.key(effect);
        String effectId = key.substring(7);
        observed(p, owner, key, CombatKnowledge.Kind.DEBUFF, effectId);
        if (direct == null) return;
        List<Contact> matching=new ArrayList<>();Set<String> keys=new HashSet<>();
        long now=p.serverLevel().getGameTime();
        String lateKey=null;boolean ambiguous=false;
        for(Contact contact:contacts(p))if(contact.matchesEffect(direct)){
            if(now-contact.tick<=5){matching.add(contact);keys.add(contact.key);}
            if(direct instanceof Projectile){
                if(lateKey==null)lateKey=contact.key;
                else if(!lateKey.equals(contact.key))ambiguous=true;
            }
        }
        if(lateKey!=null&&!ambiguous&&DeepAttackReview.enabled())
            DeepAttackReview.effect(p,lateKey,direct.getUUID(),DeepAttackReview.effectProfile(effect));
        // Two overlapping abilities from the same caster are ambiguous unless the
        // actual projectile identifies the cause. Never rewrite an arbitrary last hit.
        if(keys.size()!=1)return;
        for(Contact contact:matching)if(contact.effects.size()<6)contact.effects.add(effectId);
        Contact contact=matching.get(matching.size()-1);describe(p,contact.key,contact.source);
        SmartAttackAnalyzer.sideEffect(p,contact.key,DamageCategories.effectProfile(effect));
    }
    private static Deque<Contact> contacts(ServerPlayer p){
        Deque<Contact> contacts=CONTACTS.computeIfAbsent(p,ignored->new ArrayDeque<>());long now=p.serverLevel().getGameTime();
        boolean deep=DeepAttackReview.enabled();
        contacts.removeIf(c->now<c.tick||now-c.tick>(deep&&c.source.getDirectEntity() instanceof Projectile?DeepAttackReview.EVIDENCE_TICKS:5)
                ||c.source.getEntity()!=null&&c.source.getEntity().level()!=p.level()
                ||c.source.getDirectEntity()!=null&&c.source.getDirectEntity().level()!=p.level());return contacts;
    }
    private static String attributedEffects(ServerPlayer p,String key,DamageSource source){
        if (source == null) return "";
        var actor = uuid(source.getEntity());
        var direct = uuid(source.getDirectEntity());
        long now=p.serverLevel().getGameTime();
        var effects=new TreeSet<String>();for(Contact c:contacts(p))if(now-c.tick<=5&&c.key.equals(key)
                &&Objects.equals(actor,c.actor)&&Objects.equals(direct,c.direct))effects.addAll(c.effects);
        return effects.stream().limit(6).reduce((a,b)->a+","+b).orElse("");
    }
    public static AdaptationProfile attributedProfile(ServerPlayer p,String key,DamageSource source){
        String effects=attributedEffects(p,key,source);if(effects.isEmpty())return null;
        AdaptationProfile profile=null;
        for(String id:effects.split(",")){var effect=ForgeRegistries.MOB_EFFECTS.getValue(new net.minecraft.resources.ResourceLocation(id));if(effect==null)continue;
            var next=DamageCategories.effectProfile(effect);if(profile!=null&&profile!=next)return AdaptationProfile.EFFECT;profile=next;}
        return profile;
    }
    public static void write(ServerPlayer p, CompoundTag tag) {
        write(knowledge(p), tag);
    }

    static void write(CombatKnowledge knowledge, CompoundTag tag) {
        var rows = new ListTag();
        var detached = new CompoundTag();
        for (var row : knowledge.save()) {
            if (row.fingerprints().size() > MAX_INLINE_FINGERPRINTS) {
                // Keep the card in the ordered row list. Store each unique fingerprint just once.
                var fingerprints = new ListTag();
                for (String fingerprint : row.fingerprints()) fingerprints.add(StringTag.valueOf(fingerprint));
                detached.put(row.key(), fingerprints);
                row = new CombatKnowledge.Saved(row.key(), null, row.summary());
            }
            rows.add(StringTag.valueOf(JSON.toJson(row)));
        }
        tag.put(KNOWLEDGE_TAG, rows);
        if (detached.isEmpty()) tag.remove(FINGERPRINTS_TAG);
        else tag.put(FINGERPRINTS_TAG, detached);
        tag.remove("CombatTransitions"); // Obsolete next-attack history from older saves.
    }
    public static void copy(ServerPlayer old,ServerPlayer replacement){var k=knowledge(old);KNOWLEDGE.put(replacement,CombatKnowledge.restore(k.save()));forget(old);}
    public static void forget(ServerPlayer p){KNOWLEDGE.remove(p);FRAMES.remove(p);CONTACTS.remove(p);}
    static void reset(ServerPlayer player){
        forget(player);
        // The next save reads the live model. A cache miss would reload the pre-reset NBT.
        KNOWLEDGE.put(player,new CombatKnowledge());
    }
    public static void clearAll(){KNOWLEDGE.clear();FRAMES.clear();CONTACTS.clear();ACTOR_IDS.clear();}
}
