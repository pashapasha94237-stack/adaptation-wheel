package ru.pasha.adaptationwheel.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.core.WheelSkin;

import java.util.IdentityHashMap;
import java.util.Map;

/** Short, wearer-local reactions to a guard hit. All accesses are on the client thread. */
@Mod.EventBusSubscriber(modid = AdaptationWheel.MOD_ID, value = Dist.CLIENT)
public final class GuardPulseVisual {
    private static final int COOLDOWN_TICKS = 10, FREEZE_TICKS = 6;
    private static final Map<Player, Pulse> PULSES = new IdentityHashMap<>();
    private static ClientLevel level;

    private GuardPulseVisual() {}

    record Pulse(WheelSkin skin, double start, double frozenBefore, double dx, double dz) {
        double frozenTicks(double tick) {
            return frozenBefore + Math.min(FREEZE_TICKS, Math.max(0, tick - start));
        }
    }

    /** Called by the PLAY_TO_CLIENT handler. The horizontal vector points from wearer to source. */
    public static void receive(int entityId, float dx, float dz) {
        Minecraft mc = Minecraft.getInstance();
        changeLevel(mc.level);
        if (level == null || !(level.getEntity(entityId) instanceof Player player)) return;
        WheelSkin skin = WheelSkinClient.of(player);
        if (!active(player, skin)) return;
        double tick = player.tickCount + (double) mc.getFrameTime();
        Pulse old = PULSES.get(player);
        if (old != null && player.tickCount - (int) Math.floor(old.start) < COOLDOWN_TICKS) return;
        double held = old != null && old.skin == skin && skin == WheelSkin.INFINITE_VOID ? old.frozenTicks(tick) : 0;
        double length = Math.hypot(dx, dz);
        boolean known = Double.isFinite(length) && length > 0;
        PULSES.put(player, new Pulse(skin, tick, held, known ? dx / length : 0, known ? dz / length : 0));
    }

    private static boolean active(Player player, WheelSkin skin) {
        ClientWheelState.State state = ClientWheelState.get(player.getId());
        return state != null && state.equipped() && state.enabled() && player.isAlive()
                && !player.isInvisible() && !player.isSpectator()
                && player.getItemBySlot(EquipmentSlot.HEAD).is(AdaptationWheel.WHEEL.get())
                && ((skin == WheelSkin.INFINITE_VOID && VoidWorld.starsOn())
                || (skin == WheelSkin.MALEVOLENT_SHRINE && ShrineCuts.enabled()));
    }

    private static void changeLevel(ClientLevel current) {
        if (current != level) {
            PULSES.clear();
            level = current;
        }
    }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        changeLevel(Minecraft.getInstance().level);
        PULSES.entrySet().removeIf(entry -> {
            Player player = entry.getKey();
            Pulse pulse = entry.getValue();
            return player.isRemoved() || player.level() != level || WheelSkinClient.of(player) != pulse.skin
                    || !active(player, pulse.skin) || (pulse.skin == WheelSkin.MALEVOLENT_SHRINE
                    && player.tickCount >= Math.floor(pulse.start) + COOLDOWN_TICKS);
        });
    }

    /** One clock for the orbit, streak, twinkle and core flash. Resume at the frozen phase. */
    static double starSeconds(Player player, float partial) {
        double tick = player.tickCount + (double) partial;
        Pulse pulse = PULSES.get(player);
        if (pulse != null && pulse.skin == WheelSkin.INFINITE_VOID && player.level() == level && active(player, pulse.skin))
            tick -= pulse.frozenTicks(tick);
        return tick / 20;
    }

    static Pulse shrinePulse(Player player) {
        Pulse pulse = PULSES.get(player);
        return pulse != null && pulse.skin == WheelSkin.MALEVOLENT_SHRINE && player.level() == level
                && active(player, pulse.skin) ? pulse : null;
    }
}
