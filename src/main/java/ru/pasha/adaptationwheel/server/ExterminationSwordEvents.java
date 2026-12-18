package ru.pasha.adaptationwheel.server;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.ProjectileImpactEvent;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.core.SwordSettings;
import ru.pasha.adaptationwheel.core.AdaptationProfile;
import ru.pasha.adaptationwheel.item.ExterminationSwordItem;

/** Server-authoritative sword powers. Targeting comes from the complete editable server list. */
public final class ExterminationSwordEvents {
    private ExterminationSwordEvents() {}

    public static float energyMultiplier(LivingEntity target) {
        var settings=SwordSettings.current();
        String id=BuiltInRegistries.ENTITY_TYPE.getKey(target.getType()).toString();
        if(settings.specialMobs().contains(id))return (float)settings.specialMultiplier(id);
        return target.getMobType()==MobType.UNDEAD?(float)settings.undeadMultiplier():1;
    }
    @SubscribeEvent public static void refreshHeldWeapon(LivingEvent.LivingTickEvent event) {
        if(!event.getEntity().level().isClientSide)ExterminationSwordItem.refreshHeldDamage(event.getEntity());
    }
    @SubscribeEvent(priority=EventPriority.LOWEST) public static void refreshBeforeAttack(AttackEntityEvent event) {
        if(!event.getEntity().level().isClientSide)ExterminationSwordItem.refreshHeldDamage(event.getEntity());
        if(event.getEntity() instanceof ServerPlayer player)SwordAbilities.beforeAttack(player,event.getTarget());
    }
    private static boolean swordMelee(DamageSource source) {
        return !WorldSlash.isAttack(source) && source.is(DamageTypes.PLAYER_ATTACK) && source.getEntity() instanceof Player player
            && source.getDirectEntity()==player && SwordAbilities.holdsSword(player)
            && (!(player instanceof ServerPlayer server) || !SwordAbilities.isEcho(server,source));
    }
    static float familiarityMultiplier(ServerPlayer player,LivingEntity target) {
        if(!(target instanceof Mob) || !AdaptationEvents.active(player))return 1;
        var state=AdaptationEvents.state(player);
        String key=DamageCategories.forEntity(target);
        if(!state.categoryEnabled(key))return 1;
        return switch (state.stage(key)) {
            case 0 -> .85F;
            case 1 -> 1;
            case 2 -> 1.10F;
            case 3 -> 1.25F;
            default -> 1.40F;
        };
    }
    @SubscribeEvent(priority=EventPriority.HIGH)
    public static void positiveEnergy(LivingHurtEvent event) {
        if(event.getEntity().level().isClientSide || event.getAmount()<=0 || !swordMelee(event.getSource()))return;
        double amount=(double)event.getAmount()*energyMultiplier(event.getEntity());
        if(event.getSource().getEntity() instanceof ServerPlayer player)amount*=familiarityMultiplier(player,event.getEntity());
        event.setAmount((float)Math.min(amount,Float.MAX_VALUE));
    }
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void impactLight(LivingDamageEvent event) {
        if(event.getAmount()<=0 || !swordMelee(event.getSource()) || !(event.getEntity().level() instanceof ServerLevel level))return;
        if(event.getSource().getEntity() instanceof ServerPlayer player)SwordAbilities.onSwordDamage(player,event);
        if(energyMultiplier(event.getEntity())>1) {
            var target=event.getEntity();
            level.sendParticles(ParticleTypes.END_ROD,target.getX(),target.getY()+target.getBbHeight()/2,target.getZ(),
                14,target.getBbWidth()/2,target.getBbHeight()/3,target.getBbWidth()/2,0.04);
            level.playSound(null,target.blockPosition(),SoundEvents.AMETHYST_BLOCK_CHIME,SoundSource.PLAYERS,0.8F,1.5F);
        }
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void swordDefeat(LivingDeathEvent event) {
        if(swordMelee(event.getSource()) && event.getSource().getEntity() instanceof ServerPlayer player)
            SwordAbilities.onSwordDefeat(player,event);
    }

    @SubscribeEvent
    public static void swordTick(TickEvent.PlayerTickEvent event) {
        if(event.phase==TickEvent.Phase.END && event.player instanceof ServerPlayer player)SwordAbilities.tick(player);
    }

    @SubscribeEvent
    public static void swordLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if(event.getEntity() instanceof ServerPlayer player)SwordAbilities.forgetCombat(player);
    }

    @SubscribeEvent
    public static void swordClone(PlayerEvent.Clone event) {
        if(event.getOriginal() instanceof ServerPlayer player)SwordAbilities.forgetCombat(player);
    }

    static boolean learnedGuard(ServerPlayer player,LivingEntity attacker) {
        if(attacker==player || !player.isAlive() || !ExterminationSwordItem.isParrying(player)
                || !AdaptationEvents.active(player))return false;
        var state=AdaptationEvents.state(player);String key=DamageCategories.forEntity(attacker);
        return state.stage(key)>=1 && state.categoryEnabled(key);
    }
    private static boolean meleeSource(DamageSource source) {
        if(DamageCategories.excluded(source.typeHolder()) || source.is(DamageTypeTags.IS_PROJECTILE)
                || source.is(DamageTypeTags.IS_EXPLOSION) || source.is(DamageTypeTags.IS_FALL) || source.is(DamageTypes.THORNS))return false;
        if(source.is(DamageTypes.MOB_ATTACK) || source.is(DamageTypes.MOB_ATTACK_NO_AGGRO) || source.is(DamageTypes.PLAYER_ATTACK))return true;
        // Custom direct physical hits can parry too; vanilla hazards and magical beams never become melee attacks.
        return source.typeHolder().unwrapKey().map(key->!key.location().getNamespace().equals("minecraft")).orElse(true)
            && DamageCategories.profile(source)==AdaptationProfile.PHYSICAL;
    }
    private static void spendParryDurability(ServerPlayer player) {
        var hand=player.getUsedItemHand();player.getUseItem().hurtAndBreak(2,player,p->p.broadcastBreakEvent(hand));
    }
    @SubscribeEvent(priority=EventPriority.HIGH)
    public static void parryAdaptedMelee(LivingAttackEvent event) {
        if(event.getAmount()<=0 || !(event.getEntity() instanceof ServerPlayer player) || !meleeSource(event.getSource())
                || !(event.getSource().getDirectEntity() instanceof LivingEntity attacker)
                || event.getSource().getEntity()!=attacker)return;
        if (parryFromFront(player, attacker, false)) event.setCanceled(true);
    }

    /** Called only by the vanilla SonicBoom impact, before hurt and its separate push. */
    public static boolean parryWardenWave(Warden warden, LivingEntity target) {
        return warden.getType() == EntityType.WARDEN && target instanceof ServerPlayer player
                && parryFromFront(player, warden, true);
    }

    @SubscribeEvent
    public static void sonicReturns(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.END) SonicReturn.tick(event.getServer());
    }

    @SubscribeEvent
    public static void clearSonicReturns(ServerStoppedEvent event) {
        SonicReturn.clear();
    }

    private static boolean parryFromFront(ServerPlayer player, LivingEntity attacker, boolean sonicWave) {
        if (!learnedGuard(player,attacker)) return false;
        Vec3 incoming=attacker.position().subtract(player.position()).multiply(1,0,1);
        if(incoming.lengthSqr()<1.0E-6 || Vec3.directionFromRotation(0,player.getYRot()).dot(incoming.normalize())<0.15)return false;
        // Capture the aim while the blade is still raised, even on its last durability.
        if (sonicWave && attacker instanceof Warden warden) SonicReturn.launch(player, warden);
        spendParryDurability(player);
        AdaptationEvents.recordExposure(player,DamageCategories.forEntity(attacker),DamageCategories.boss(attacker));
        Vec3 sparks=player.getEyePosition().add(incoming.normalize().scale(0.7));
        player.serverLevel().sendParticles(ParticleTypes.CRIT,sparks.x,sparks.y-0.2,sparks.z,12,0.18,0.18,0.18,0.06);
        player.serverLevel().playSound(null,player.blockPosition(),SoundEvents.SHIELD_BLOCK,SoundSource.PLAYERS,0.9F,1.25F);
        return true;
    }

    @SubscribeEvent(priority=EventPriority.HIGH)
    public static void reflectAdaptedProjectile(ProjectileImpactEvent event) {
        if(event.getProjectile().level().isClientSide || !(event.getRayTraceResult() instanceof EntityHitResult hit)
                || !(hit.getEntity() instanceof ServerPlayer player))return;
        if(ProjectileParry.tryParry(event.getProjectile(),player))event.setCanceled(true);
    }

    static void projectileParried(ServerPlayer player,LivingEntity attacker,Vec3 point) {
        String key=DamageCategories.forEntity(attacker);
        AdaptationEvents.recordExposure(player,key,DamageCategories.boss(attacker));
        spendParryDurability(player);
        var glint = new net.minecraft.core.particles.DustParticleOptions(new org.joml.Vector3f(1F,.86F,.5F), .45F);
        player.serverLevel().sendParticles(glint,point.x,point.y,point.z,4,.035,.035,.035,.01);
        player.serverLevel().playSound(null,point.x,point.y,point.z,SoundEvents.SHIELD_BLOCK,SoundSource.PLAYERS,.7F,1.5F);
    }

}
