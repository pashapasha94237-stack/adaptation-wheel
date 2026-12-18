package ru.pasha.adaptationwheel.server;

import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.core.AdaptationProfile;
import ru.pasha.adaptationwheel.core.CombatKnowledge;
import ru.pasha.adaptationwheel.core.MetaMechanic;

import java.nio.file.Files;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

@GameTestHolder(AdaptationWheel.MOD_ID)
@PrefixGameTestTemplate(false)
public final class PlayerPersistenceGameTests {
    private static final String PENDING = "damage:persistence_test:projectile";
    private static final String MASTERED = "damage:minecraft:cactus";
    private static final String RETAINED = MetaMechanic.VOID_FALL.key;

    @GameTest(template = "empty", batch = "player_persistence")
    public static void ordinaryActiveTicksDoNotSerializeHistory(GameTestHelper h) {
        var player = player(h, profile());
        var state = AdaptationEvents.state(player);
        for (int i = 0; i < 128; i++) {
            state.setStage("damage:persistence_test:history_" + i, 4, AdaptationProfile.MAGIC);
        }
        state.hit(PENDING, false, AdaptationProfile.PROJECTILE);
        AdaptationEvents.save(player);
        var lastSaved = wheel(player);
        double before = state.snapshot(PENDING).work();

        for (int i = 1; i <= 3; i++) {
            player.tickCount = i;
            AdaptationEvents.onTick(new TickEvent.PlayerTickEvent(TickEvent.Phase.END, player));
        }
        h.assertTrue(state.snapshot(PENDING).work() > before, "The active timer must advance");
        h.assertTrue(wheel(player) == lastSaved, "Ordinary active ticks must not rebuild the wheel NBT");
        h.assertTrue(AdaptationEvents.loadState(player).snapshot(PENDING).work() == before,
                "The stored row must still reflect the prior checkpoint");

        AdaptationEvents.save(player);
        h.assertTrue(wheel(player) != lastSaved && AdaptationEvents.loadState(player).snapshot(PENDING).work()
                        == state.snapshot(PENDING).work(),
                "The explicit save API must still immediately serialize the latest progress");
        AdaptationEvents.onLogout(new PlayerEvent.PlayerLoggedOutEvent(player));
        h.succeed();
    }

    @GameTest(template = "empty", batch = "player_persistence")
    public static void vanillaPlayerFileCapturesLiveStateAndHistory(GameTestHelper h) throws Exception {
        var profile = profile();
        var original = player(h, profile);
        var state = AdaptationEvents.state(original);
        state.hit(PENDING, false, AdaptationProfile.PROJECTILE);
        original.getPersistentData().putInt("persistence_test_other_mod", 42);
        AdaptationEvents.save(original);
        var oldCheckpoint = wheel(original);
        state.hit(PENDING, false, AdaptationProfile.PROJECTILE);
        state.tick();
        state.tick();
        var latest = state.snapshot(PENDING);
        CombatObserver.knowledge(original).describe(fact());
        CompletableFuture.runAsync(() -> AdaptationEvents.beforeEntitySave(original)).join();
        h.assertTrue(wheel(original) == oldCheckpoint, "An off-thread save hook must leave the live player untouched");

        var root = Files.createTempDirectory(original.server.getWorldPath(LevelResource.ROOT), "wheel-storage-");
        try (var access = LevelStorageSource.createDefault(root).createAccess("checkpoints")) {
            try {
                var storage = access.createPlayerStorage();
                storage.save(original);
                var reloaded = player(h, profile);
                h.assertTrue(storage.load(reloaded) != null, "Vanilla must read the compressed player file");
                AdaptationEvents.onLogin(new PlayerEvent.PlayerLoggedInEvent(reloaded));
                h.assertTrue(AdaptationEvents.state(reloaded).snapshot(PENDING).equals(latest),
                        "A player file must contain the live stage, fractional work, hits and timing");
                h.assertTrue(CombatObserver.knowledge(reloaded).summary(PENDING).variants() == 1,
                        "A player file must contain combat observations made after the last explicit save");
                h.assertTrue(reloaded.getPersistentData().getInt("persistence_test_other_mod") == 42,
                        "The wheel must preserve neighboring Forge data");

                // PlayerList posts the logout event before its final vanilla save.
                original.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
                state.setNightVisionEnabled(false);
                state.setStage(MASTERED, 4, AdaptationProfile.PHYSICAL);
                MinecraftForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(original));
                storage.save(original);
                var relogged = player(h, profile);
                h.assertTrue(storage.load(relogged) != null, "The final logout file must be readable");
                var loggedOut = AdaptationEvents.loadState(relogged);
                h.assertTrue(loggedOut.snapshot(PENDING).equals(latest) && loggedOut.stage(MASTERED) == 4
                                && !loggedOut.nightVisionEnabled(),
                        "The last vanilla save must retain the logout checkpoint after the live caches are cleared");
                AdaptationEvents.onLogout(new PlayerEvent.PlayerLoggedOutEvent(reloaded));
            } finally {
                access.deleteLevel();
            }
        } finally {
            Files.deleteIfExists(root);
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "player_persistence")
    public static void vanillaCloneUsesLiveStateAfterLegacyLoad(GameTestHelper h) {
        var profile = profile();
        var original = player(h, profile);
        var completed = new ListTag();
        completed.add(StringTag.valueOf(MASTERED));
        var legacy = new CompoundTag();
        legacy.put("Completed", completed);
        original.getPersistentData().put(AdaptationWheel.MOD_ID, legacy);
        var untouched = original.saveWithoutId(new CompoundTag()).getCompound("ForgeData")
                .getCompound(AdaptationWheel.MOD_ID);
        h.assertTrue(untouched.equals(legacy), "Saving an unloaded player must preserve its existing legacy data");

        var state = AdaptationEvents.state(original);
        state.hit(PENDING, false, AdaptationProfile.PROJECTILE);
        state.hit(RETAINED, false, AdaptationProfile.ENVIRONMENT);
        state.tick();
        state.setNightVisionEnabled(false);
        CombatObserver.knowledge(original).describe(fact());

        var clone = player(h, profile);
        clone.restoreFrom(original, true);
        var transferred = AdaptationEvents.state(clone);
        h.assertTrue(transferred.stage(MASTERED) == 4 && transferred.snapshot(PENDING).equals(state.snapshot(PENDING)),
                "Vanilla non-death replacement must keep both legacy mastery and unsaved live progress");
        h.assertTrue(CombatObserver.knowledge(clone).summary(PENDING).variants() == 1,
                "The clone must inherit in-memory combat history");

        var respawned = player(h, profile);
        respawned.restoreFrom(clone, false);
        var afterDeath = AdaptationEvents.loadState(respawned);
        h.assertTrue(afterDeath.stage(MASTERED) == 4 && !afterDeath.nightVisionEnabled()
                        && !afterDeath.snapshot(PENDING).running()
                        && afterDeath.snapshot(RETAINED).equals(transferred.snapshot(RETAINED)),
                "Death must clear ordinary progress and retain the accepted void progress and mastery");
        AdaptationEvents.onLogout(new PlayerEvent.PlayerLoggedOutEvent(respawned));
        h.succeed();
    }

    private static GameProfile profile() {
        return new GameProfile(UUID.randomUUID(), "PersistQa");
    }

    private static ServerPlayer player(GameTestHelper h, GameProfile profile) {
        var level = h.getLevel();
        var player = new ServerPlayer(level.getServer(), level, profile);
        var sink = new Connection(PacketFlow.SERVERBOUND) {
            @Override public void send(Packet<?> packet) {}
            @Override public void send(Packet<?> packet, PacketSendListener listener) {}
        };
        player.connection = new ServerGamePacketListenerImpl(level.getServer(), sink, player);
        var pos = h.absolutePos(new BlockPos(1, 3, 1));
        player.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(AdaptationWheel.WHEEL.get()));
        return player;
    }

    private static CompoundTag wheel(ServerPlayer player) {
        return player.getPersistentData().getCompound(AdaptationWheel.MOD_ID);
    }

    private static CombatKnowledge.Fact fact() {
        return new CombatKnowledge.Fact(PENDING, "", "persistence_test:mob", "minecraft:arrow", PENDING,
                "", "near", "", CombatKnowledge.Kind.IMPACT, 1);
    }
}
