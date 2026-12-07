package ru.pasha.adaptationwheel.test;

import com.mojang.authlib.GameProfile;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.slf4j.LoggerFactory;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.core.AdaptationProfile;
import ru.pasha.adaptationwheel.server.AdaptationEvents;
import ru.pasha.adaptationwheel.server.LearningController;

import java.util.UUID;

@GameTestHolder(AdaptationWheel.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RespawnCacheAuditGameTest {
    @GameTest(template = "empty", batch = "audit_respawn_cache", timeoutTicks = 80)
    public static void vanillaRespawnIdChangeKeepsClonedContexts(GameTestHelper h) {
        var world = h.getLevel();
        var server = world.getServer();
        var profile = new GameProfile(UUID.randomUUID(), "RespawnCacheQa");
        var old = new ServerPlayer(server, world, profile);
        old.connection = new ServerGamePacketListenerImpl(server, new Connection(PacketFlow.SERVERBOUND), old);
        var replacement = new ServerPlayer(server, world, profile);
        replacement.connection = old.connection;
        var key = "damage:minecraft:fall";
        try {
            AdaptationEvents.state(old).setStage(key, 2, AdaptationProfile.PHYSICAL);
            LearningController.memory(old);

            // PlayerList.respawn calls restoreFrom, which posts Forge Clone, then reuses the old id.
            replacement.restoreFrom(old, false);
            var clonedState = AdaptationEvents.state(replacement);
            var clonedMemory = LearningController.memory(replacement);
            int cloneHash = replacement.hashCode();
            h.assertTrue(clonedState.stage(key) == 2, "earned protection before id reassignment");

            replacement.setId(old.getId());
            var rebuiltState = AdaptationEvents.state(replacement);
            var rebuiltMemory = LearningController.memory(replacement);
            h.assertTrue(cloneHash != replacement.hashCode(), "vanilla reassignment changes the map key hash");
            h.assertTrue(clonedState == rebuiltState && clonedMemory == rebuiltMemory,
                    "id reassignment must preserve both copied contexts");
            h.assertTrue(rebuiltState.stage(key) == 2 && !rebuiltState.snapshot(key).running(),
                    "earned protection survives, pending work remains stopped");
            LoggerFactory.getLogger(RespawnCacheAuditGameTest.class).info(
                    "RESPAWN CACHE AUDIT hash={} -> {}, copiedStateReused={}, copiedLearningReused={}, stage={} -> {}",
                    cloneHash, replacement.hashCode(), clonedState == rebuiltState, clonedMemory == rebuiltMemory,
                    clonedState.stage(key), rebuiltState.stage(key));
        } finally {
            LearningController.forget(old);
            LearningController.forget(replacement);
        }
        h.succeed();
    }
}