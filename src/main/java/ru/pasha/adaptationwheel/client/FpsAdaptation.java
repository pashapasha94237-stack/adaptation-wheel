package ru.pasha.adaptationwheel.client;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.FpsAdaptationConfig;
import ru.pasha.adaptationwheel.core.AdaptationProfile;
import ru.pasha.adaptationwheel.core.FpsAdaptationState;
import ru.pasha.adaptationwheel.core.FpsFrameSampler;
import ru.pasha.adaptationwheel.core.StageDurations;
import ru.pasha.adaptationwheel.core.StageProtections;
import ru.pasha.adaptationwheel.net.CatalogueEntry;
import ru.pasha.adaptationwheel.net.WheelEntry;

import java.lang.reflect.Method;

/** Local frame-time adaptation; never changes server health, damage or tick rate. */
public final class FpsAdaptation {
    public static final String KEY = "client:low_fps";
    private static final StageDurations DURATIONS = FpsAdaptationState.DURATIONS;
    private static final CatalogueEntry CATALOGUE = new CatalogueEntry(KEY,"adaptationwheel.fps.name","Low FPS",AdaptationProfile.ENVIRONMENT,DURATIONS);
    private static final StageProtections NO_DAMAGE_BONUS = new StageProtections(0,0,0,0);
    private static final FpsAdaptationState STATE = new FpsAdaptationState();
    private static final FpsFrameSampler FRAMES = new FpsFrameSampler();
    private static boolean loaded, checkedApi, bridgeFailed, boostApplied;
    private static Method boostSetter;
    private static long lastSaved, turnStarted;
    private static int measuredFps, sampledBatteryCap=-1;
    private static boolean settlingBatteryCap;
    private static final ClassicWheelMotion.StageQueue CLASSIC_TURNS = new ClassicWheelMotion.StageQueue();
    private static WheelEntry cachedEntry;

    private static void load() {
        if(loaded) return;
        loaded=true;
        STATE.restore(FpsAdaptationConfig.STAGE.get(),FpsAdaptationConfig.WORK.get(),FpsAdaptationConfig.STARTED.get());
        resetMotion();
        refreshEntry();
    }

    public static boolean eligible() {
        Minecraft mc=Minecraft.getInstance();
        if(mc.player==null || mc.level==null || mc.screen!=null || mc.getOverlay()!=null
                || mc.isPaused() || !mc.isWindowActive() || !mc.player.isAlive() || mc.player.isSpectator()) return false;
        var state=ClientWheelState.get(mc.player.getId());
        return state!=null && state.equipped() && state.enabled() && enabled();
    }

    public static void frame() {
        load();
        if(!eligible()) { pauseWindow(); return; }
        int batteryCap=SenseClient.appliedFrameLimit();
        if(batteryCap!=sampledBatteryCap) {
            pauseWindow();
            sampledBatteryCap=batteryCap;
            settlingBatteryCap=batteryCap>0;
        }
        long now=System.nanoTime();
        var measurement=FRAMES.frame(now);
        if(measurement==null) return;
        if(!measurement.valid()) { STATE.interruptQualification();refreshEntry();return; }
        // Applying and saving a new limiter can slow the first render window. Ignore it,
        // then allow sustained low FPS below the cap with one frame of measurement tolerance.
        if(settlingBatteryCap || batteryCap>0 && measurement.fps()>=batteryCap-1.0) {
            settlingBatteryCap=false;
            measuredFps=(int)Math.round(measurement.fps());
            STATE.interruptQualification();
            refreshEntry();
            return;
        }
        acceptMeasurement(measurement.fps(),measurement.seconds(),now);
    }

    private static void acceptMeasurement(double fps,double seconds,long now) {
        measuredFps=(int)Math.round(fps);
        int completed=0;
        // A valid low-FPS window can straddle the one-second measurement boundary.
        // Individual frame gaps were already checked; split the window without rounding FPS.
        while(seconds>0) {
            double chunk=Math.min(FpsAdaptationState.MAX_SAMPLE_SECONDS,seconds);
            int stage=STATE.sample(fps,chunk,true);
            if(stage>0) completed=stage;
            seconds-=chunk;
        }
        refreshEntry();
        if(completed>0) completeStage(now);
    }

    /** Checks equipment even on low frame rates; learned work survives temporary pauses. */
    public static void tick() {
        load();
        Minecraft mc=Minecraft.getInstance();
        var state=mc.player==null?null:ClientWheelState.get(mc.player.getId());
        boolean equipped=state!=null && state.equipped() && state.enabled() && enabled()
                && mc.player.isAlive() && !mc.player.isSpectator();
        if (!equipped && STATE.qualifyingSeconds()>0 && !STATE.started()) {
            STATE.interruptQualification();
            refreshEntry();
        }
        applyBoost(equipped && STATE.completed());
        if(!eligible()) pauseWindow();
        long now=System.nanoTime();
        if(STATE.started() && now-lastSaved>30_000_000_000L) save();
    }

    private static void completeStage(long now) {
        save();
        // Keep the first three milestones private, including the visible wheel angle.
        if (!STATE.completed()) return;
        var mc=Minecraft.getInstance();
        turnStarted=now;
        CLASSIC_TURNS.advance(now / 1e9);
        mc.player.playSound(AdaptationWheel.ADAPTED_SOUND.get(),0.8F,1.0F);
        applyBoost(true);
        mc.gui.setTimes(10,70,20);
        mc.gui.setTitle(Component.translatable("adaptationwheel.fps.title"));
        mc.gui.setSubtitle(Component.translatable(boostSubtitle()));
    }

    private static void pauseWindow() {
        FRAMES.pause();
        if(STATE.progressing()) { STATE.pause(); refreshEntry(); }
    }

    private static void refreshEntry() {
        cachedEntry=STATE.completed()?new WheelEntry(KEY,"adaptationwheel.fps.name",enabled(),false,STATE.level(),
                STATE.currentElapsedSeconds()*20,0,true,STATE.progressing(),AdaptationProfile.ENVIRONMENT,DURATIONS,0,
                NO_DAMAGE_BONUS,false,false):null;
    }

    public static WheelEntry entry() {
        load();
        if(cachedEntry!=null && cachedEntry.enabled()!=enabled()) refreshEntry();
        return cachedEntry;
    }
    public static CatalogueEntry catalogue() { return CATALOGUE; }
    static Component explanation() {
        return Component.translatable("adaptationwheel.fps.explained",
                (int) FpsAdaptationState.REQUIRED_LOW_FPS_SECONDS, DURATIONS.first()/20,
                DURATIONS.second()/20, DURATIONS.third()/20, DURATIONS.fourth()/20);
    }
    public static boolean enabled() { return FpsAdaptationConfig.ENABLED.get(); }
    public static int measuredFps() { return measuredFps; }
    public static boolean completed() { load(); return STATE.completed(); }
    public static void setEnabled(boolean value) {
        load(); ru.pasha.adaptationwheel.ConfigWatch.ownSave(FpsAdaptationConfig.SPEC,()->FpsAdaptationConfig.ENABLED.set(value));
        enabledChanged();
        save();
    }
    static void enabledChanged() {
        load();
        pauseWindow(); refreshEntry();
        if(!enabled()) { applyBoost(false);STATE.interruptQualification();refreshEntry(); }
    }
    public static float angle(float partialTick) {
        return (float)classicPose().yaw();
    }
    public static float completionAge(float partialTick) {
        return turnStarted==0?Float.MAX_VALUE:(System.nanoTime()-turnStarted)/50_000_000.0F;
    }
    static ClassicWheelMotion.Pose classicPose() {
        return CLASSIC_TURNS.sample(System.nanoTime() / 1e9);
    }
    private static void save() {
        if(!loaded) return;
        // Each set() already saves the file (Forge autosave), so all of them count as the wheel's own write.
        ru.pasha.adaptationwheel.ConfigWatch.ownSave(FpsAdaptationConfig.SPEC,()->{
            FpsAdaptationConfig.STAGE.set(STATE.level());
            FpsAdaptationConfig.WORK.set(STATE.currentElapsedSeconds());
            FpsAdaptationConfig.STARTED.set(STATE.started());
            FpsAdaptationConfig.SPEC.save();
        });
        lastSaved=System.nanoTime();
    }
    public static void logout() {
        if(loaded) save();
        applyBoost(false); pauseWindow(); measuredFps=0; sampledBatteryCap=-1; settlingBatteryCap=false;
        STATE.interruptQualification();refreshEntry();
        resetMotion();
    }

    private static void resetMotion() {
        int visibleTurns = loaded && STATE.completed() ? 1 : 0;
        CLASSIC_TURNS.reset(visibleTurns*ClassicWheelMotion.STEP);
        turnStarted=0;
    }
    public static boolean optimizerAvailable() {
        if(!checkedApi) {
            checkedApi=true;
            try {
                boostSetter=Class.forName("ru.pasha.pashaboost.api.FpsAdaptationBoost").getMethod("setActive",boolean.class);
            } catch(ReflectiveOperationException | LinkageError absent) { boostSetter=null; }
        }
        return boostSetter!=null && !bridgeFailed;
    }
    private static String boostSubtitle() {
        if (!optimizerAvailable()) return "adaptationwheel.fps.missing";
        try {
            if (Boolean.TRUE.equals(Class.forName("ru.pasha.pashaboost.BoostConfig").getMethod("active").invoke(null)))
                return "adaptationwheel.fps.subtitle";
        } catch (ReflectiveOperationException | LinkageError unavailable) {
            LogUtils.getLogger().debug("Could not read the active Adapt Boost setting ({})", unavailable.getClass().getSimpleName());
        }
        return "adaptationwheel.fps.unlocked";
    }

    private static void applyBoost(boolean wanted) {
        if(wanted==boostApplied || !optimizerAvailable()) return;
        try {
            boostSetter.invoke(null,wanted);
            boostApplied=wanted;
        } catch(ReflectiveOperationException | LinkageError error) {
            bridgeFailed=true;
            LogUtils.getLogger().warn("FPS adaptation could not activate the optional Adapt Boost integration ({})",error.getClass().getSimpleName());
        }
    }

    private FpsAdaptation() {}
}
