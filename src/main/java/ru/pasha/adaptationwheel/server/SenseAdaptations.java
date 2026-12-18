package ru.pasha.adaptationwheel.server;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.effect.MobEffects;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import ru.pasha.adaptationwheel.core.MetaMechanic;

/**
 * Server triggers of the fluid sense adaptations. The effects are drawn by the
 * client ({@code client/SenseClient}); the battery adaptation is reported by the client and routed in MetaNetwork.
 */
public final class SenseAdaptations {
    public static final String LAVA_KEY="damage:minecraft:lava";
    private SenseAdaptations(){}
    /** Fire Resistance or full protection from the shared fire and lava adaptation. */
    public static boolean lavaIsHarmless(ServerPlayer p){
        return p.hasEffect(MobEffects.FIRE_RESISTANCE)||AdaptationEvents.state(p).isImmune(LAVA_KEY);
    }
    /** Windows reports a battery that is not there as "not discharging", so only a real discharge off the mains counts. */
    public static boolean runsOnBattery(boolean powerOnLine,boolean discharging){return discharging&&!powerOnLine;}
    @SubscribeEvent public static void tick(TickEvent.PlayerTickEvent e){
        if(e.phase!=TickEvent.Phase.END||!(e.player instanceof ServerPlayer p)||p.tickCount%20!=7||!p.isAlive()||p.isSpectator()||!AdaptationEvents.active(p))return;
        // Two fluid-tag reads a second per wearer; MetaServer.expose rate-limits and never accelerates.
        if(p.isEyeInFluid(FluidTags.WATER))MetaServer.expose(p,MetaMechanic.MURKY);
        else if(p.isEyeInFluid(FluidTags.LAVA)&&lavaIsHarmless(p))MetaServer.expose(p,MetaMechanic.LAVA_SIGHT);
    }
}
