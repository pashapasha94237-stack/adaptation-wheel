package ru.pasha.adaptationwheel.test;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.*;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.*;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.ProjectileImpactEvent;
import net.minecraftforge.gametest.*;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.AdaptationConfig;
import net.minecraftforge.fml.config.*;
import net.minecraftforge.fml.event.config.ModConfigEvent;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import ru.pasha.adaptationwheel.item.ExterminationSwordItem;
import ru.pasha.adaptationwheel.item.BladeGuard;
import ru.pasha.adaptationwheel.server.*;

@GameTestHolder(AdaptationWheel.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ExterminationSwordGameTests {
    @GameTest(template="empty",timeoutTicks=60)
    public static void individualMobMultipliersChangeRealDamageIndependently(GameTestHelper h) {
        var config=ConfigTracker.INSTANCE.configSets().get(ModConfig.Type.SERVER).stream()
            .filter(c->c.getModId().equals(AdaptationWheel.MOD_ID)).findFirst().orElseThrow();
        try{com.electronwill.nightconfig.core.file.FileWatcher.defaultInstance().setWatch(config.getFullPath(),()->{});}
        catch(java.io.IOException failure){throw new java.io.UncheckedIOException(failure);}
        var oldTargets=java.util.List.copyOf(AdaptationConfig.SWORD_SPECIAL_MOBS.get());
        var oldRules=java.util.List.copyOf(AdaptationConfig.SWORD_MOB_MULTIPLIERS.get());double oldCommon=AdaptationConfig.SWORD_CURSED_MULTIPLIER.get();
        TestPlayer p=new TestPlayer(h.getLevel());p.stopUsingItem();p.setOnGround(true);var original=p.getMainHandItem();
        try {
            AdaptationConfig.SWORD_SPECIAL_MOBS.set(java.util.List.of("minecraft:wither","minecraft:warden","minecraft:zombie","minecraft:vex"));
            AdaptationConfig.SWORD_CURSED_MULTIPLIER.set(3.0);
            AdaptationConfig.SWORD_MOB_MULTIPLIERS.set(java.util.List.of("minecraft:wither=4","minecraft:warden=6","minecraft:zombie=1.5","minecraft:creeper=50"));reload(config);
            actualStrike(h,p,EntityType.WITHER,34);actualStrike(h,p,EntityType.WARDEN,51);actualStrike(h,p,EntityType.ZOMBIE,12.75F);
            actualStrike(h,p,EntityType.VEX,25.5F);actualStrike(h,p,EntityType.CREEPER,8.5F);
            AdaptationConfig.SWORD_CURSED_MULTIPLIER.set(5.0);
            AdaptationConfig.SWORD_MOB_MULTIPLIERS.set(java.util.List.of("minecraft:wither=4","minecraft:warden=0","minecraft:zombie=1.5"));reload(config);
            actualStrike(h,p,EntityType.WITHER,34);actualStrike(h,p,EntityType.WARDEN,0);actualStrike(h,p,EntityType.VEX,42.5F);
            AdaptationConfig.SWORD_SPECIAL_MOBS.set(java.util.List.of("minecraft:vex"));reload(config);
            actualStrike(h,p,EntityType.WITHER,17);actualStrike(h,p,EntityType.WARDEN,8.5F);
            AdaptationConfig.SWORD_SPECIAL_MOBS.set(java.util.List.of("minecraft:wither","minecraft:warden"));
            AdaptationConfig.SWORD_MOB_MULTIPLIERS.set(java.util.List.of());reload(config);
            actualStrike(h,p,EntityType.WITHER,42.5F);actualStrike(h,p,EntityType.WARDEN,42.5F);
            check(h,p.getMainHandItem()==original,"Individual multiplier edits work on the same held sword");
        }finally{
            AdaptationConfig.SWORD_SPECIAL_MOBS.set(oldTargets);AdaptationConfig.SWORD_MOB_MULTIPLIERS.set(oldRules);AdaptationConfig.SWORD_CURSED_MULTIPLIER.set(oldCommon);reload(config);
        }
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=60)
    public static void configuredSpecialMobListAddsRemovesAndClearsRealDamageTargets(GameTestHelper h) {
        var config=ConfigTracker.INSTANCE.configSets().get(ModConfig.Type.SERVER).stream()
            .filter(c->c.getModId().equals(AdaptationWheel.MOD_ID)).findFirst().orElseThrow();
        try {com.electronwill.nightconfig.core.file.FileWatcher.defaultInstance().setWatch(config.getFullPath(),()->{});}
        catch(java.io.IOException failure){throw new java.io.UncheckedIOException(failure);}
        var old=java.util.List.copyOf(AdaptationConfig.SWORD_SPECIAL_MOBS.get());
        TestPlayer p=new TestPlayer(h.getLevel());p.stopUsingItem();p.setOnGround(true);ItemStack original=p.getMainHandItem();
        try {
            AdaptationConfig.SWORD_SPECIAL_MOBS.set(java.util.List.of("minecraft:creeper","minecraft:zombie","examplemod:missing_spirit"));reload(config);
            actualStrike(h,p,EntityType.CREEPER,34);actualStrike(h,p,EntityType.ZOMBIE,34);
            actualStrike(h,p,EntityType.WITHER,17);actualStrike(h,p,EntityType.WARDEN,8.5F);actualStrike(h,p,EntityType.VEX,8.5F);
            actualStrike(h,p,EntityType.ZOMBIE_VILLAGER,17);
            check(h,ru.pasha.adaptationwheel.core.SwordSettings.current().specialMobs().contains("examplemod:missing_spirit"),"Unknown mod IDs are retained without affecting existing creatures");
            AdaptationConfig.SWORD_SPECIAL_MOBS.set(java.util.List.of());reload(config);
            actualStrike(h,p,EntityType.CREEPER,8.5F);actualStrike(h,p,EntityType.ZOMBIE,17);actualStrike(h,p,EntityType.WITHER,17);
            check(h,ru.pasha.adaptationwheel.core.SwordSettings.current().specialMobs().isEmpty(),"An explicitly empty list never falls back to defaults or legacy tags");
            AdaptationConfig.SWORD_SPECIAL_MOBS.set(java.util.List.of("minecraft:wither"));reload(config);
            actualStrike(h,p,EntityType.WITHER,34);actualStrike(h,p,EntityType.WARDEN,8.5F);
            check(h,p.getMainHandItem()==original,"All list edits apply to the same held sword without recreating it");
        }finally{AdaptationConfig.SWORD_SPECIAL_MOBS.set(old);reload(config);}
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=60)
    public static void defaultSpecialCreaturesReceiveFourfoldActualDamage(GameTestHelper h) {
        TestPlayer p=new TestPlayer(h.getLevel());p.stopUsingItem();p.setOnGround(true);
        for(EntityType<? extends LivingEntity> type:java.util.List.of(EntityType.WITHER,EntityType.WARDEN,EntityType.ELDER_GUARDIAN,
                EntityType.GHAST,EntityType.VEX,EntityType.WITHER_SKELETON)) {
            check(h,ExterminationSwordEvents.energyMultiplier(type.create(h.getLevel()))==4,"Built-in roster receives x4: "+type);
            actualStrike(h,p,type,34);
        }
        actualStrike(h,p,EntityType.ZOMBIE,17);actualStrike(h,p,EntityType.SKELETON,17);actualStrike(h,p,EntityType.COW,8.5F);
        check(h,ExterminationSwordEvents.energyMultiplier(EntityType.ENDER_DRAGON.create(h.getLevel()))==1,"Boss status alone does not mark unrelated creatures as spirits");
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=60)
    public static void configuredSwordValuesChangeRealAttacksWithoutSwappingExistingSword(GameTestHelper h) {
        var config=ConfigTracker.INSTANCE.configSets().get(ModConfig.Type.SERVER).stream()
            .filter(c->c.getModId().equals(AdaptationWheel.MOD_ID)).findFirst().orElseThrow();
        try {com.electronwill.nightconfig.core.file.FileWatcher.defaultInstance().setWatch(config.getFullPath(),()->{});}
        catch(java.io.IOException failure){throw new java.io.UncheckedIOException(failure);}
        double oldBase=AdaptationConfig.SWORD_BASE_DAMAGE.get(),oldUndead=AdaptationConfig.SWORD_UNDEAD_MULTIPLIER.get(),oldCursed=AdaptationConfig.SWORD_CURSED_MULTIPLIER.get();
        var oldMobs=java.util.List.copyOf(AdaptationConfig.SWORD_SPECIAL_MOBS.get());
        TestPlayer p=new TestPlayer(h.getLevel());p.stopUsingItem();p.setOnGround(true);
        ItemStack originalSword=p.getMainHandItem();
        try {
            var targets=new java.util.ArrayList<String>(oldMobs);targets.add("minecraft:zombie_villager");AdaptationConfig.SWORD_SPECIAL_MOBS.set(targets);
            AdaptationConfig.SWORD_BASE_DAMAGE.set(5.5);AdaptationConfig.SWORD_UNDEAD_MULTIPLIER.set(1.5);AdaptationConfig.SWORD_CURSED_MULTIPLIER.set(3.0);reload(config);
            actualStrike(h,p,EntityType.COW,4.675F);
            actualStrike(h,p,EntityType.ZOMBIE,7.0125F);
            actualStrike(h,p,EntityType.VEX,14.025F);
            actualStrike(h,p,EntityType.ZOMBIE_VILLAGER,14.025F);
            AdaptationConfig.SWORD_BASE_DAMAGE.set(25.0);reload(config);
            actualStrike(h,p,EntityType.COW,21.25F);actualStrike(h,p,EntityType.ZOMBIE,31.875F);actualStrike(h,p,EntityType.VEX,63.75F);
            check(h,p.getMainHandItem()==originalSword,"Configuration edits update an already held sword without recreating or swapping it");
            UUID otherModifier=UUID.randomUUID();
            p.getAttribute(Attributes.ATTACK_DAMAGE).addTransientModifier(new AttributeModifier(otherModifier,"Other mod strength",2,AttributeModifier.Operation.ADDITION));
            ExterminationSwordItem.refreshHeldDamage(p);actualStrike(h,p,EntityType.COW,22.95F,2);
            p.getAttribute(Attributes.ATTACK_DAMAGE).removeModifier(otherModifier);
            AdaptationConfig.SWORD_UNDEAD_MULTIPLIER.set(0.0);reload(config);actualStrike(h,p,EntityType.ZOMBIE,0);
            actualStrike(h,p,EntityType.VEX,63.75F);
            AdaptationConfig.SWORD_BASE_DAMAGE.set(0.0);reload(config);actualStrike(h,p,EntityType.COW,0);
        }finally{
            AdaptationConfig.SWORD_BASE_DAMAGE.set(oldBase);AdaptationConfig.SWORD_UNDEAD_MULTIPLIER.set(oldUndead);AdaptationConfig.SWORD_CURSED_MULTIPLIER.set(oldCursed);AdaptationConfig.SWORD_SPECIAL_MOBS.set(oldMobs);reload(config);
        }
        h.succeed();
    }
    private static void actualStrike(GameTestHelper h,TestPlayer p,EntityType<? extends LivingEntity> type,float expected) {
        actualStrike(h,p,type,expected,0);
    }
    private static void actualStrike(GameTestHelper h,TestPlayer p,EntityType<? extends LivingEntity> type,float expected,double extraAttribute) {
        LivingEntity target=type.create(h.getLevel());target.setPos(0,100,1);
        target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(200);target.setHealth(200);target.getAttribute(Attributes.ARMOR).setBaseValue(0);
        p.attack(target);
        check(h,Math.abs(target.getHealth()-(200-expected))<1e-4,"Real player attack on "+type+" expected "+expected+" damage, got "+(200-target.getHealth()));
        double base=ru.pasha.adaptationwheel.core.SwordSettings.current().baseDamage();
        check(h,Math.abs(p.getAttributeValue(Attributes.ATTACK_DAMAGE)-(base+extraAttribute))<1e-4,"Held attack attribute preserves configured base damage and independent modifiers");
    }
    private static void reload(ModConfig config){AdaptationConfig.SPEC.afterReload();AdaptationConfig.changed(new ModConfigEvent.Reloading(config));}
    @GameTest(template="empty",timeoutTicks=60)
    public static void positiveEnergyChangesRealMeleeDamageAndRespectsEquipment(GameTestHelper h) {
        TestPlayer p=new TestPlayer(h.getLevel());
        checkDamage(h,p,EntityType.COW,8.5F,p.damageSources().playerAttack(p));
        checkDamage(h,p,EntityType.ZOMBIE,17,p.damageSources().playerAttack(p));
        checkDamage(h,p,EntityType.VEX,34,p.damageSources().playerAttack(p));
        var arrow=EntityType.ARROW.create(h.getLevel());arrow.setOwner(p);
        checkDamage(h,p,EntityType.ZOMBIE,10,p.damageSources().arrow(arrow,p));
        p.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.IRON_SWORD));
        p.setItemInHand(InteractionHand.OFF_HAND,new ItemStack(AdaptationWheel.EXTERMINATION_SWORD.get()));
        checkDamage(h,p,EntityType.ZOMBIE,10,p.damageSources().playerAttack(p));
        h.succeed();
    }
    private static void checkDamage(GameTestHelper h,TestPlayer player,EntityType<? extends LivingEntity> type,float expected,DamageSource source) {
        LivingEntity target=type.create(h.getLevel());
        target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(100);target.setHealth(100);
        target.getAttribute(Attributes.ARMOR).setBaseValue(0);
        target.hurt(source,10);
        check(h,Math.abs(target.getHealth()-(100-expected))<1e-4,"Expected "+expected+" actual health damage to "+type);
    }

    @GameTest(template="empty",timeoutTicks=60)
    public static void learnedParryReturnsArrowAndAcceleratesExistingAdaptation(GameTestHelper h) {
        TestPlayer p=new TestPlayer(h.getLevel());var shooter=EntityType.SKELETON.create(h.getLevel());shooter.setPos(0,100,8);
        var unlearned=arrow(p,shooter,true);var first=impact(unlearned,p);
        check(h,!first.isCanceled() && unlearned.getOwner()==shooter,"Unlearned projectiles are not blocked for free");
        learn(p,shooter);var state=AdaptationEvents.state(p);var before=state.snapshots().get(0);
        var arrow=arrow(p,shooter,true);var reflected=impact(arrow,p);
        check(h,reflected.isCanceled() && arrow.getOwner()==p && arrow.getDeltaMovement().lengthSqr()==0,"Learned frontal arrow stops at the blade with correct ownership");
        check(h,arrow.getZ()>.3 && arrow.getZ()<1.3,"Contact remains on the blade in front of the body, without jumping to the eyes");
        check(h,p.getUseItem().getDamageValue()==2,"Successful reflection spends sword durability exactly once");
        p.tickCount++;MinecraftForge.EVENT_BUS.post(new TickEvent.PlayerTickEvent(TickEvent.Phase.END,p));
        check(h,state.snapshots().stream().anyMatch(e->e.key().equals(before.key()) && e.hits()==before.hits()+1),"Parried contact still accelerates the running adaptation once");
        h.runAfterDelay(3,()->{check(h,arrow.getDeltaMovement().z>0,"After blade contact the same arrow flies back toward the shooter");h.succeed();});
    }

    @GameTest(template="empty",timeoutTicks=60)
    public static void parryRequiresFacingRaisedBladeAndActiveLearnedWheel(GameTestHelper h) {
        TestPlayer p=new TestPlayer(h.getLevel());var shooter=EntityType.SKELETON.create(h.getLevel());shooter.setPos(0,100,8);learn(p,shooter);
        check(h,!impact(arrow(p,shooter,false),p).isCanceled(),"Attacks from behind are not reflected");
        p.stopUsingItem();check(h,!impact(arrow(p,shooter,true),p).isCanceled(),"Merely carrying the sword does not parry");
        p.startUsingItem(InteractionHand.MAIN_HAND);var state=AdaptationEvents.state(p);
        state.setEnabled(false);check(h,!impact(arrow(p,shooter,true),p).isCanceled(),"Global adaptation toggle is respected");state.setEnabled(true);
        String key=DamageCategories.forEntity(shooter);state.setCategoryEnabled(key,false);
        check(h,!impact(arrow(p,shooter,true),p).isCanceled(),"Per-source adaptation toggle is respected");state.setCategoryEnabled(key,true);
        p.setItemSlot(EquipmentSlot.HEAD,ItemStack.EMPTY);
        check(h,!impact(arrow(p,shooter,true),p).isCanceled(),"Parry requires the wheel to be worn");
        h.succeed();
    }

    @GameTest(template="empty",timeoutTicks=60)
    public static void fireballParryRedirectsAccelerationAndPreservesProjectile(GameTestHelper h) {
        var level = h.getLevel();
        TestPlayer p = new TestPlayer(level);
        var blaze = EntityType.BLAZE.create(level);
        blaze.setPos(2, 102, 8);
        learn(p, blaze);

        var ball = EntityType.SMALL_FIREBALL.create(level);
        ball.setOwner(blaze);
        aimAtBlade(ball, p, 1, 1);
        ball.zPower = -0.1;
        var tracked = EntityType.SMALL_FIREBALL.create(level);
        tracked.recreateFromPacket((ClientboundAddEntityPacket) ball.getAddEntityPacket());
        check(h, tracked.zPower < 0, "The tracking replica starts with the incoming acceleration");

        var reflected = impact(ball, p);
        check(h, reflected.isCanceled() && !ball.isRemoved() && ball.getOwner() == p,
                "Parry reuses the original fireball");
        check(h, ball.getDeltaMovement().z > 0 && ball.zPower > 0,
                "Both fireball velocity and acceleration point back at the attacker");
        ProjectileParry.applyReflection(tracked, p, ball.position(), ball.getDeltaMovement());
        var acceleration = new Vec3(ball.xPower, ball.yPower, ball.zPower);
        check(h, Math.abs(acceleration.length() - 0.1) < 1e-9,
                "Reflection preserves the magnitude of the acceleration");
        check(h, acceleration.distanceTo(new Vec3(tracked.xPower, tracked.yPower, tracked.zPower)) < 1e-9,
                "The same owner, position and velocity update must steer the tracked fireball identically");
        h.succeed();
    }

    @GameTest(template="empty",timeoutTicks=60)
    public static void earlierVanillaEntityHitWinsOverBladeContact(GameTestHelper h) {
        var level = h.getLevel();
        TestPlayer p = new TestPlayer(level);
        p.setPos(Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(1, 3, 1))));
        var shooter = EntityType.SKELETON.create(level);
        shooter.setPos(p.position().add(0, 0, 8));
        learn(p, shooter);

        Vec3 centre = bladeCentre(p);
        var zombie = EntityType.ZOMBIE.create(level);
        zombie.setPos(centre.x, p.getY(), centre.z + 1.25);
        zombie.setNoAi(true);
        check(h, level.addFreshEntity(zombie), "The earlier target must be in the level's entity queries");
        try {
            var shot = arrow(p, shooter, true);
            aimAtBlade(shot, p, 3, 4);
            check(h, !ProjectileParry.tryParry(shot, p) && shot.getOwner() == shooter,
                    "A vanilla target before the blade prevents reflection");
            float health = zombie.getHealth();
            shot.tick();
            check(h, zombie.getHealth() < health, "The ordinary arrow tick must hit that earlier target");

            zombie.setPos(centre.x, p.getY(), centre.z - 0.65);
            var clear = arrow(p, shooter, true);
            aimAtBlade(clear, p, 3, 4);
            check(h, ProjectileParry.tryParry(clear, p) && clear.getOwner() == p,
                    "The same vanilla target behind the blade must not prevent reflection");
        } finally {
            zombie.discard();
        }
        h.succeed();
    }

    @GameTest(template="empty",timeoutTicks=60)
    public static void bladeSweepUsesVanillaOwnerCollision(GameTestHelper h) {
        var level = h.getLevel();
        TestPlayer p = new TestPlayer(level);
        p.setPos(Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(1, 3, 1))));
        Vec3 centre = bladeCentre(p);
        var shooter = EntityType.SKELETON.create(level);
        shooter.setPos(centre.x, p.getY(), centre.z + 1.25);
        shooter.setNoAi(true);
        check(h, level.addFreshEntity(shooter), "The owner must be visible to collision queries");
        try {
            learn(p, shooter);
            var shot = arrow(p, shooter, true);
            aimAtBlade(shot, p, 3, 4);
            var data = new CompoundTag();
            shot.addAdditionalSaveData(data);
            data.putBoolean("LeftOwner", true);
            shot.readAdditionalSaveData(data);
            check(h, shot.getOwner() == shooter && !ProjectileParry.tryParry(shot, p),
                    "An arrow can hit its owner after leaving the owner");

            var fresh = arrow(p, shooter, true);
            aimAtBlade(fresh, p, 3, 4);
            check(h, ProjectileParry.tryParry(fresh, p), "A fresh arrow ignores its owner as vanilla does");
        } finally {
            shooter.discard();
        }
        h.succeed();
    }

    @GameTest(template="empty",timeoutTicks=60)
    public static void parryPreservesArrowPickupRules(GameTestHelper h) {
        var level = h.getLevel();
        TestPlayer p = new TestPlayer(level);
        var shooter = EntityType.SKELETON.create(level);
        shooter.setPos(0, 100, 8);
        learn(p, shooter);
        for (var pickup : AbstractArrow.Pickup.values()) {
            var shot = arrow(p, shooter, true);
            shot.pickup = pickup;
            check(h, impact(shot, p).isCanceled() && shot.getOwner() == p, "The arrow must be reflected");
            check(h, shot.pickup == pickup, "Reflection must preserve arrow pickup rule " + pickup);
        }
        h.succeed();
    }

    @GameTest(template="empty",timeoutTicks=60)
    public static void fishingBobberKeepsItsOriginalFishingLine(GameTestHelper h) {
        var level = h.getLevel();
        TestPlayer p = new TestPlayer(level);
        TestPlayer angler = new TestPlayer(level);
        angler.setPos(0, 100, 8);
        learn(p, angler);
        var bobber = new FishingHook(angler, level, 0, 0);
        aimAtBlade(bobber, p, 1, 1);
        check(h, !ProjectileParry.tryParry(bobber, p) && !impact(bobber, p).isCanceled(),
                "Neither the sweep nor the impact handler reflects a fishing bobber");
        check(h, bobber.getOwner() == angler && angler.fishing == bobber && p.fishing == null,
                "The original fishing line must remain attached only to the angler");
        check(h, p.getUseItem().getDamageValue() == 0, "Ignoring a bobber must not spend durability");
        bobber.discard();
        check(h, angler.fishing == null, "Removing the bobber must leave the angler free to cast again");
        h.succeed();
    }

    @GameTest(template="empty",timeoutTicks=60)
    public static void swordRecipeAttributesAndNormalDamageWhileGuarding(GameTestHelper h) {
        TestPlayer p=new TestPlayer(h.getLevel());ItemStack sword=p.getMainHandItem();
        check(h,sword.getMaxStackSize()==1 && sword.getMaxDamage()==2031,"Sword has netherite durability and cannot stack");
        check(h,!p.isBlocking(),"Raised sword is not a generic shield that blocks unadapted damage");
        float health=p.getHealth();p.damage(p.damageSources().mobAttack(EntityType.ZOMBIE.create(h.getLevel())),3);
        check(h,p.getHealth()==health-3,"Unadapted melee still damages a guarding player");
        var menu=new AbstractContainerMenu(null,0) {
            public ItemStack quickMoveStack(Player player,int slot){return ItemStack.EMPTY;}
            public boolean stillValid(Player player){return true;}
        };
        var grid=new TransientCraftingContainer(menu,3,3);
        Item[] ingredients={Items.AIR,Items.QUARTZ_BLOCK,Items.AIR,Items.STRING,Items.QUARTZ_BLOCK,Items.STRING,Items.END_ROD,Items.NETHERITE_INGOT,Items.END_ROD};
        for(int i=0;i<9;i++)grid.setItem(i,new ItemStack(ingredients[i]));
        var recipe=h.getLevel().getRecipeManager().getRecipeFor(RecipeType.CRAFTING,grid,h.getLevel());
        check(h,recipe.isPresent() && recipe.get().assemble(grid,h.getLevel().registryAccess()).is(AdaptationWheel.EXTERMINATION_SWORD.get()),"Survival crafting produces the registered sword");
        h.succeed();
    }
    private static void learn(TestPlayer p,LivingEntity attacker) {
        var state=AdaptationEvents.state(p);String key=DamageCategories.forEntity(attacker);state.hit(key,DamageCategories.boss(attacker));
        while(state.stage(key)<1)state.tick();
    }
    @GameTest(template="empty",timeoutTicks=60)
    public static void bladeSweepRejectsNearMissAndCatchesFastArrowExactlyOnce(GameTestHelper h) {
        TestPlayer p=new TestPlayer(h.getLevel());
        var shooter=EntityType.SKELETON.create(h.getLevel());shooter.setPos(0,100,6);learn(p,shooter);
        var edge=ru.pasha.adaptationwheel.item.BladeGuard.edge(p);
        var centre=edge[0].add(edge[1]).scale(.5);
        var miss=arrow(p,shooter,true);miss.setPos(centre.add(2,0,3));miss.setDeltaMovement(0,0,-6);
        check(h,!ProjectileParry.tryParry(miss,p)&&miss.getOwner()==shooter,"A nearby arrow missing the blade must remain unreflected");
        var outgoing = arrow(p, shooter, true);
        aimAtBlade(outgoing, p, -1, -2);
        check(h, BladeGuard.contact(p, outgoing.position(), outgoing.position().add(outgoing.getDeltaMovement())) != null,
                "The outgoing test shot crosses the blade capsule");
        check(h, !ProjectileParry.tryParry(outgoing, p) && outgoing.getOwner() == shooter,
                "A shot moving with the defender's current aim cannot be reflected");
        var fast=arrow(p,shooter,true);fast.setPos(centre.add(0,0,3));fast.setDeltaMovement(0,0,-6);
        check(h,ProjectileParry.tryParry(fast,p),"Swept collision catches an arrow crossing the whole blade in one tick");
        check(h,fast.position().distanceTo(centre)<.3,"The contact stays on the physical blade");
        check(h,!ProjectileParry.tryParry(fast,p)&&p.getUseItem().getDamageValue()==2,"The same contact cannot spend durability twice");
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=60)
    public static void leftHandGuardHasAMirroredPhysicalBlade(GameTestHelper h) {
        TestPlayer p=new TestPlayer(h.getLevel());
        var right=ru.pasha.adaptationwheel.item.BladeGuard.edge(p);
        p.setMainArm(HumanoidArm.LEFT);
        var left=ru.pasha.adaptationwheel.item.BladeGuard.edge(p);
        for(int i=0;i<2;i++)check(h,Math.abs(right[i].x+left[i].x)<1e-5 && Math.abs(right[i].y-left[i].y)<1e-5
                && Math.abs(right[i].z-left[i].z)<1e-5,"Both handedness settings must mirror the physical worn blade");
        h.succeed();
    }
    @GameTest(template = "empty", batch = "sword_grounded_arrow")
    public static void raisedBladeIgnoresAnAlreadyEmbeddedArrow(GameTestHelper h) {
        var level = h.getLevel();
        var stone = h.absolutePos(new BlockPos(2, 4, 2));
        var previous = level.getBlockState(stone);
        var defender = new TestPlayer(level);
        var skeleton = EntityType.SKELETON.create(level);
        var arrow = EntityType.ARROW.create(level);
        try {
            level.setBlockAndUpdate(stone, Blocks.STONE.defaultBlockState());
            skeleton.setPos(stone.getX() + .5, stone.getY() + 4, stone.getZ() + .08);
            arrow.setOwner(skeleton);
            arrow.setPos(stone.getX() + .5, stone.getY() + 1.65, stone.getZ() + .08);
            arrow.setDeltaMovement(0, -1.2, 0);
            h.assertTrue(level.addFreshEntity(arrow), "The ordinary skeleton arrow must be in the level");
            arrow.tick();
            Vec3 lodged = arrow.position();
            arrow.tick();
            arrow.tick();
            h.assertTrue(arrow.saveWithoutId(new CompoundTag()).getBoolean("inGround")
                            && arrow.position().distanceToSqr(lodged) < 1e-10,
                    "Vanilla must lodge the arrow in solid stone and leave it motionless for two ticks");

            learn(defender, skeleton);
            defender.setYRot(0);
            defender.setXRot(-25);
            defender.setPos(stone.getX(), stone.getY(), stone.getZ());
            var edge = BladeGuard.edge(defender);
            var middle = edge[0].add(edge[1]).scale(.5);
            defender.setPos(defender.position().add(lodged.subtract(middle)));
            h.assertTrue(level.noCollision(defender), "The wearer must fit beside the block");
            h.assertTrue(level.getEntitiesOfClass(arrow.getClass(), defender.getBoundingBox().inflate(8)).contains(arrow),
                    "The embedded arrow must be inside the normal server sweep");
            // Same entry as ProjectileParry.tick for a raised blade. No synthetic impact event.
            int before = defender.getUseItem().getDamageValue();
            boolean reflected = ProjectileParry.tryParry(arrow, defender);
            int spent = defender.getUseItem().getDamageValue() - before;
            boolean stillEmbedded = arrow.saveWithoutId(new CompoundTag()).getBoolean("inGround");
            h.assertTrue(!reflected && stillEmbedded && arrow.getOwner() == skeleton && spent == 0,
                    "An embedded arrow must retain its owner and cost no durability");
        } finally {
            arrow.discard();
            level.setBlockAndUpdate(stone, previous);
        }
        h.succeed();
    }

    @GameTest(template="empty")
    public static void reflectedShulkerBulletHomesOnItsShooter(GameTestHelper h) {
        var level=h.getLevel();
        var defender=new TestPlayer(level);
        var shulker=EntityType.SHULKER.create(level);
        shulker.setPos(defender.position().add(0,0,8));
        learn(defender,shulker);
        var shot=new ShulkerBullet(level,shulker,defender,net.minecraft.core.Direction.Axis.Y);
        aimAtBlade(shot,defender,1,1);
        h.assertTrue(shot.saveWithoutId(new CompoundTag()).getUUID("Target").equals(defender.getUUID()),
                "The incoming bullet must home on the defender");
        h.assertTrue(ProjectileParry.tryParry(shot,defender),"The raised sword must reflect the bullet");
        shot.tick();
        var data=shot.saveWithoutId(new CompoundTag());
        h.assertTrue(shot.getOwner()==defender&&data.hasUUID("Target")&&data.getUUID("Target").equals(shulker.getUUID()),
                "Vanilla homing must keep the original shooter as the reflected bullet's target");
        h.succeed();
    }

    @GameTest(template="empty",timeoutTicks=60)
    public static void movingBladeMustReachTheOriginalPathWithEitherArm(GameTestHelper h) {
        TestPlayer player = new TestPlayer(h.getLevel());
        var skeleton = EntityType.SKELETON.create(h.getLevel());
        skeleton.setPos(0,100,8);
        learn(player, skeleton);
        for (var arm : HumanoidArm.values()) {
            player.setMainArm(arm);
            for (double y : new double[]{.24, .67, 1.22, 1.74, 1.95}) {
                for (double x : new double[]{-.22, .21}) {
                    var shot = arrow(player, skeleton, true);
                    Vec3 start = player.position().add(x,y,1.8);
                    Vec3 end = player.position().add(x,y,0);
                    shot.setPos(start);
                    shot.setDeltaMovement(end.subtract(start));
                    var plan = BladeGuard.predict(shot, player);
                    String location = arm+" x="+x+" y="+y;
                    check(h,plan != null, "Missing intercept " + location);
                    for (float turn : new float[]{-1.2F, -.35F, 0, .35F, 1.2F}) {
                        var p = plan.pose();
                        var r = p.relativeToBody(turn);
                        var expected = new org.joml.Matrix3f().rotationY(turn).rotateZYX(p.roll(), p.yaw(), p.pitch());
                        var rendered = new org.joml.Matrix3f().rotationZYX(r.roll(), r.yaw(), r.pitch());
                        check(h,expected.equals(rendered, .0001F), "Third-person pose differs at " + location + " turn " + turn);
                    }
                    BladeGuard.move(player,plan.pose(),false);
                    Vec3 hit = ProjectileParry.contact(shot,player);
                    check(h,hit != null && hit.z > 0 && hit.z < start.z
                            && Math.abs(hit.x-start.x) < 1e-6 && Math.abs(hit.y-start.y) < 1e-6,
                            "The blade must intersect the unchanged shot segment " + location);
                }
            }
        }
        h.succeed();
    }

    @GameTest(template="empty",timeoutTicks=60)
    public static void manualParryUsesSightOnlyOnContactAndForgetsOnRelease(GameTestHelper h) {
        TestPlayer player = new TestPlayer(h.getLevel());
        var skeleton = EntityType.SKELETON.create(h.getLevel());
        skeleton.setPos(5,100,9);
        learn(player,skeleton);
        ParryAim.setManual(player,true);
        var shot = arrow(player,skeleton,true);
        aimAtBlade(shot,player,1,1.5);
        check(h,ProjectileParry.tryParry(shot,player),"The manually aimed shot must touch the blade");
        player.stopUsingItem();
        player.startUsingItem(InteractionHand.MAIN_HAND);
        check(h,!ParryAim.manual(player),"Lowering the blade clears the manual key");
        h.runAfterDelay(3,()->{
            check(h,shot.getDeltaMovement().z>0 && Math.abs(shot.getDeltaMovement().x)<.05,
                    "The arrow must travel down the selected sight line");
            h.succeed();
        });
    }

    private static Vec3 bladeCentre(TestPlayer player) {
        var edge = BladeGuard.edge(player);
        return edge[0].add(edge[1]).scale(0.5);
    }
    private static void aimAtBlade(Projectile shot, TestPlayer player, double distance, double speed) {
        shot.setPos(bladeCentre(player).add(0, 0, distance));
        shot.setDeltaMovement(0, 0, -speed);
    }
    private static AbstractArrow arrow(TestPlayer p,LivingEntity owner,boolean front) {
        var edge=ru.pasha.adaptationwheel.item.BladeGuard.edge(p);
        var arrow=EntityType.ARROW.create(p.level());arrow.setOwner(owner);arrow.setPos(0,(edge[0].y+edge[1].y)/2,front?1.5:-1);arrow.setDeltaMovement(0,0,front?-2:1);return arrow;
    }
    private static ProjectileImpactEvent impact(Projectile projectile,TestPlayer p) {
        var event=new ProjectileImpactEvent(projectile,new EntityHitResult(p));MinecraftForge.EVENT_BUS.post(event);return event;
    }
    private static void check(GameTestHelper h,boolean value,String message){if(!value)h.fail(message);}
    private static final class TestPlayer extends FakePlayer {
        TestPlayer(ServerLevel level) {
            super(level,new GameProfile(UUID.randomUUID(),"SwordTest"));setPos(0,100,0);setYRot(0);setXRot(0);setHealth(20);
            setItemSlot(EquipmentSlot.HEAD,new ItemStack(AdaptationWheel.WHEEL.get()));
            setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(AdaptationWheel.EXTERMINATION_SWORD.get()));startUsingItem(InteractionHand.MAIN_HAND);
        }
        @Override public boolean isInvulnerableTo(DamageSource source){return false;}
        @Override public float getAttackStrengthScale(float partialTick){return 1;}
        void damage(DamageSource source,float amount){super.actuallyHurt(source,amount);}
    }
}
