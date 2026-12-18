package ru.pasha.adaptationwheel.client;

import java.util.List;
import ru.pasha.adaptationwheel.net.WheelEntry;
import net.minecraft.util.Mth;

public final class ClientWheelStateTest {
    private static final int ID=9701;
    public static void run() {
        clockRateChangesWithoutJump();
        exactRatesBetweenUpdates();
        delayedSnapshotsKeepTheSameRate();
        slowServerCountdownDoesNotRewind();
        slowServerCannotAccumulatePredictionDrift();
        countdownHonorsStageChangesAndWorkResets();
        classicMotionKeepsItsPose();
        turnAudioFollowsMotion();
        ownerDeltasAndVisuals();
        ClientWheelState.clear();
        accept(true,true,entry(3,true,true,true),3);
        float idle=state().turn(0);ticks(100);
        close(state().turn(0),idle,"Ordinary stages never spin continuously");
        accept(true,true,entry(4,true,true,true),4);ticks(60);
        float a=state().turn(0);ticks(20);float b=state().turn(0);
        close(b-a,Mth.PI/2,"Fifth stage continues rotating after its completion step animation");
        accept(true,true,entry(4,true,true,true),4);
        close(state().turn(0),b,"State packet must not reset rotation");
        ticks(20);float before=state().turn(0);
        accept(true,true,entry(4,false,true,true),4);ticks(100);
        close(state().turn(0),before,"Disabled adaptation freezes continuous rotation");
        accept(true,true,entry(4,true,true,true),4);ticks(20);
        close(state().turn(0)-before,Mth.PI/2,"Resuming starts at the saved angle");
        accept(false,true,entry(4,true,true,true),4);float paused=state().turn(0);ticks(20);
        close(state().turn(0),paused,"Global switch freezes continuous rotation");
        accept(true,false,entry(4,true,true,true),4);ticks(20);
        close(state().turn(0),paused,"Unequipped wheel cannot spin");
        accept(true,true,entry(4,true,true,true),4);ticks(10);float finishStart=state().turn(0);
        accept(true,true,entry(5,true,false,false),5);ticks(60);
        close(state().turn(0)-finishStart,Mth.PI/4,"Completion adds one final discrete turn");
        float finished=state().turn(0);ticks(100);
        close(state().turn(0),finished,"Completed existence adaptation stops rotating");
        ClientWheelState.clear();
        System.out.println("ClientWheelStateTest: normal and slow server clocks, jitter, pause, reset and wheel rotation passed.");
    }
    private static void ownerDeltasAndVisuals() {
        ClientWheelState.clear();
        var old = new WheelEntry("damage:minecraft:fall","",true,false,1,400,0,true,true);
        var hit = new WheelEntry(old.key(),"",true,false,1,410,2,true,true);
        var removed = new WheelEntry("mob:minecraft:zombie","",true,false,4,0,0,false,false);
        var added = entry(4,true,true,true);
        if (ClientWheelState.acceptOwner(ID,true,true,true,List.of(old),List.of(),1,100,2,false))
            throw new AssertionError("A delta needs an owner baseline");
        ClientWheelState.acceptOwner(ID,true,true,true,List.of(old,removed),List.of(),1,100,1,true);
        ticks(10);
        double before = state().remaining(old,0);
        if (!ClientWheelState.acceptOwner(ID,true,true,false,List.of(hit,added),List.of(removed.key()),2,110,2,false))
            throw new AssertionError("The next delta must apply");
        if (!state().entries().equals(List.of(hit,added)) || state().nightVision())
            throw new AssertionError("Replace, remove and append in order, and apply owner flags");
        linearClose(state().remaining(hit,0),before,"Hit and membership deltas preserve the timer");
        linearClose(state().hitFlashAge(hit.key(),0),0,"Repeat-hit delta flashes");
        if (ClientWheelState.acceptOwner(ID,false,false,false,List.of(),List.of(hit.key()),3,111,4,false)
                || !state().entries().equals(List.of(hit,added)))
            throw new AssertionError("A gap must not partially apply");
        ClientWheelState.acceptOwner(ID,true,true,true,List.of(),List.of(),2,112,5,true);
        if (!state().entries().isEmpty() || state().existenceAdapting())
            throw new AssertionError("Full resync must replace rows and exit the old spin");

        if (!ClientWheelState.acceptOwnerChunk(ID,true,true,true,List.of(hit),List.of(),2,113,6,true,0,false)
                || !state().entries().isEmpty())
            throw new AssertionError("A partial full snapshot stays invisible");
        if (!ClientWheelState.acceptOwnerChunk(ID,true,true,true,List.of(added),List.of(),2,113,6,true,1,true)
                || !state().entries().equals(List.of(hit,added)))
            throw new AssertionError("The complete chunk batch replaces rows in transmission order");
        if (ClientWheelState.acceptOwnerChunk(ID,true,true,true,List.of(removed),List.of(),2,114,7,false,1,true)
                || !state().entries().equals(List.of(hit,added)))
            throw new AssertionError("An incomplete chunk batch needs a resync");

        int watcher = ID + 1;
        ClientWheelState.acceptVisual(watcher,true,true,true,4,112);
        var remote = ClientWheelState.get(watcher);
        if (!remote.entries().isEmpty() || !remote.existenceAdapting() || remote.nightVision())
            throw new AssertionError("Remote state contains visual activity only");
        float start = remote.turn(0);
        ticks(20);
        float turned = remote.turn(0);
        close(turned-start,Mth.PI/2,"Display-only existence spins without rows");
        ClientWheelState.acceptVisual(watcher,true,true,false,5,132);
        close(ClientWheelState.get(watcher).turn(0),turned,"Stopping remote spin keeps the angle");
        ticks(60);
        close(ClientWheelState.get(watcher).turn(0),turned+Mth.PI/4,"A remote revision queues the discrete turn");
        ClientWheelState.acceptVisual(watcher,true,true,true,4,112);
        if (ClientWheelState.get(watcher).existenceAdapting())
            throw new AssertionError("An older visual packet cannot rewind state");
        ClientWheelState.remove(ID);
        if (ClientWheelState.acceptOwner(ID,true,true,true,List.of(),List.of(),2,150,7,false))
            throw new AssertionError("Respawn or level leave discards the baseline");
        ClientWheelState.clear();
    }
    private static void turnAudioFollowsMotion() {
        var cadence = new ru.pasha.adaptationwheel.core.WheelTurnCadence();
        cadence.add(2);
        for (int i=0; i<=240; i++) {
            if (i==6 || i==129) cadence.add(1);
            boolean due = i==0 || i==60 || i==120 || i==180;
            if (cadence.startDue(i)!=due || cadence.startDue(i)) throw new AssertionError("Sound overlap or missed turn at "+i);
        }
        if (!cadence.idle(240)) throw new AssertionError("Finished sound queue retained");
        cadence.add(1);
        if (!cadence.startDue(300)) throw new AssertionError("A later turn starts immediately");
        var preview = new ClassicWheelMotion.StageQueue();
        preview.advance(0);
        preview.advance(.1);
        if (!preview.takeSound(0) || preview.takeSound(0) || preview.takeSound(2.999)
                || !preview.takeSound(3.0) || preview.takeSound(6.01)) throw new AssertionError("Preview sound cadence");
        preview.advance(7);
        preview.reset(0);
        if (preview.takeSound(7)) throw new AssertionError("Preview sound survived switching skins");
        linearClose(ClassicWheelMotion.stages(0, ClassicWheelMotion.STEP, 1, 1.55).yaw(), Math.toRadians(48.5),
                "Strike at maximum overshoot");
        linearClose(ClassicWheelMotion.stages(0, ClassicWheelMotion.STEP, 1, 1.75).yaw(), Math.toRadians(43.8),
                "Return catch at the recoil");
        double last = 0;
        for (int ms = 1; ms <= 3000; ms++) {
            double time = ms / 1000.0;
            double yaw = Math.toDegrees(ClassicWheelMotion.stepYaw(time));
            if (Math.abs(yaw - last) > .10 || yaw < -5.0001 || yaw > 48.5001)
                throw new AssertionError("Discontinuous motion at " + ms + " ms");
            if (ms > 160 && ms <= 1550 && yaw < last) throw new AssertionError("Tooth reversed at " + ms);
            last = yaw;
        }
        linearClose(last,45,"One full recording leaves the wheel exactly one step ahead");
        var tail = ClassicWheelMotion.stages(0, ClassicWheelMotion.STEP, 1, 2.4);
        if (tail.lift() <= 0) throw new AssertionError("Resonance ends prematurely");
        closePose(ClassicWheelMotion.stages(0,ClassicWheelMotion.STEP,1,3.0),
                ClassicWheelMotion.still(ClassicWheelMotion.STEP),"No motion left after the recording");
    }

    private static void classicMotionKeepsItsPose() {
        ClientWheelState.clear();
        accept(true,true,entry(2,true,true,true),2);
        accept(true,true,entry(3,true,true,true),3);
        double start=state().classicPose(0).yaw();
        ticks(3);
        var anticipation=state().classicPose(.2f);
        linearClose(anticipation.yaw(),start-Math.toRadians(5),"First classic click winds back five degrees");
        linearClose(anticipation.lift(),-.018,"First classic click dips");
        ticks(28);
        var inFlight=state().classicPose(0);
        linearClose(inFlight.yaw(), start + Math.toRadians(48.5), "Classic strike on tick 31");
        linearClose(state().turn(0),inFlight.yaw(),"Alternate looks share the stage impact");
        accept(true,true,entry(3,true,true,true),4);
        closePose(state().classicPose(0),inFlight,"A queued click keeps the current pose");
        ticks(29);
        closePose(state().classicPose(0),ClassicWheelMotion.still(start+ClassicWheelMotion.STEP),"The second click starts at the first latch");
        ticks(60);
        closePose(state().classicPose(0),ClassicWheelMotion.still(start+2*ClassicWheelMotion.STEP),"Two clicks produce exactly 90 degrees");

        var settled=state().classicPose(0);
        accept(true,true,entry(4,true,true,true),4);
        closePose(state().classicPose(0),settled,"Existence starts at the latched angle");
        ticks(23);
        var spinning=state().classicPose(0);
        accept(true,true,entry(4,true,true,true),4);
        closePose(state().classicPose(0),spinning,"A refresh keeps the spin phase");
        ticks(80);
        closePose(state().classicPose(0),spinning.plus(ClassicWheelMotion.still(2*Math.PI)),"The spin repeats every four seconds");
        var beforeStop=state().classicPose(0);
        accept(true,true,entry(5,true,false,false),5);
        closePose(state().classicPose(0),beforeStop,"The fifth-stage click starts at the current spin angle");
        ticks(60);
        var afterStop=state().classicPose(0);
        closePose(afterStop,ClassicWheelMotion.still(afterStop.yaw()),"The wheel settles level again");
        ticks(80);
        closePose(state().classicPose(0),afterStop,"The final angle persists after the fifth stage");
        ClientWheelState.clear();
    }
    private static void closePose(ClassicWheelMotion.Pose actual,ClassicWheelMotion.Pose expected,String message) {
        linearClose(actual.yaw(),expected.yaw(),message+" (yaw)");
        linearClose(actual.lift(),expected.lift(),message+" (lift)");
        linearClose(actual.pitch(),expected.pitch(),message+" (pitch)");
        linearClose(actual.roll(),expected.roll(),message+" (roll)");
    }
    private static void exactRatesBetweenUpdates() {
        for(int hits:new int[]{1,4,6}) {
            ClientWheelState.clear();
            var e=new WheelEntry("damage:minecraft:fall","",true,false,1,0,hits,true,true);
            accept(true,true,e,1);
            for(int tick=1;tick<=40;tick++) {
                ticks(1);
                linearClose(state().remaining(e,0),1000-tick*e.speed(),
                    "Clock must keep x"+e.speed()+" past the old ten-tick prediction limit");
            }
        }
        ClientWheelState.clear();
    }
    private static void delayedSnapshotsKeepTheSameRate() {
        for(int hits:new int[]{1,4,6}) {
            ClientWheelState.clear();
            var e=new WheelEntry("damage:minecraft:fall","",true,false,1,0,hits,true,true);
            ClientWheelState.accept(ID,true,true,true,List.of(e),1,100);
            ticks(15);float predicted=state().remaining(e,0);
            var delayed=new WheelEntry(e.key(),"",true,false,1,10*e.speed(),hits,true,true);
            ClientWheelState.accept(ID,true,true,true,List.of(delayed),1,110);
            linearClose(state().remaining(delayed,0),predicted,"Five-tick network delay must not rewind x"+e.speed());
            ticks(7);
            var next=new WheelEntry(e.key(),"",true,false,1,20*e.speed(),hits,true,true);
            ClientWheelState.accept(ID,true,true,true,List.of(next),1,120);
            linearClose(state().remaining(next,0),1000-22*e.speed(),"Jitter must not change the rate");
            ClientWheelState.accept(ID,true,true,true,List.of(delayed),1,110);
            linearClose(state().remaining(next,0),1000-22*e.speed(),"Stale samples must not reset the clock");
            var boosted=new WheelEntry(e.key(),"",true,false,1,22*e.speed(),hits+1,true,true);
            float before=state().remaining(next,0);
            ClientWheelState.accept(ID,true,true,true,List.of(boosted),1,122);
            linearClose(state().remaining(boosted,0),before,"A timely hit changes rate without jumping the clock");
            ticks(5);
            linearClose(state().remaining(boosted,.5f),before-5.5*boosted.speed(),"New rate applies once to fractional frames");
            var paused=new WheelEntry(e.key(),"",true,false,1,22*e.speed()+5*boosted.speed(),hits+1,true,false);
            ClientWheelState.accept(ID,true,true,true,List.of(paused),1,127);float frozen=state().remaining(paused,0);
            ticks(40);linearClose(state().remaining(paused,.5f),frozen,"Paused entries remain frozen without incoming packets");
        }
        ClientWheelState.clear();
    }
    private static void slowServerCountdownDoesNotRewind() {
        ClientWheelState.clear();
        ClientWheelState.accept(ID,true,true,true,List.of(),0,80);
        ticks(40);
        WheelEntry initial=fall(1,400);
        sync(initial,100);
        double speed=initial.speed();
        ticks(40);
        float before=state().remaining(initial,0);
        linearClose(before/20.0,27.20,"A 10 TPS heartbeat advances the countdown by 20 server ticks");

        WheelEntry first=fall(1,400+20*speed);
        sync(first,120);
        linearClose(state().remaining(first,0),before,"A steady 10 TPS snapshot must not rewind the countdown");
        ticks(40);
        WheelEntry caughtUp=fall(1,400+40*speed);
        sync(caughtUp,140);
        before=state().remaining(caughtUp,0);
        linearClose(before,600-40*speed,"A second 10 TPS snapshot stays in sync");

        ticks(25);
        float delayedPrediction=state().remaining(caughtUp,.5f);
        linearClose(delayedPrediction,before-12.75*speed,"At 10 TPS fractional frames advance at half the client rate");
        WheelEntry delayed=fall(1,400+50*speed);
        sync(delayed,150);
        linearClose(state().remaining(delayed,.5f),delayedPrediction,"Five client ticks of jitter preserve a slow countdown");

        ticks(15);
        WheelEntry onTime=fall(1,400+60*speed);
        sync(onTime,160);
        linearClose(state().remaining(onTime,0),before-20*speed,"The next heartbeat absorbs the jitter");
        for (int step=1;step<=5;step++) {
            ticks(10);
            sync(fall(1,400+(60+step*10)*speed),160+step*10);
        }
        WheelEntry recovered=state().entries().get(0);
        ticks(10);
        linearClose(state().remaining(recovered,0),600-120*speed,"The clock follows the server back to 20 TPS");
        ClientWheelState.clear();
    }
    private static void slowServerCannotAccumulatePredictionDrift() {
        ClientWheelState.clear();
        var e=new WheelEntry("damage:minecraft:fall","",true,false,1,0,6,true,true);
        ClientWheelState.accept(ID,true,true,true,List.of(e),1,100);
        for(int sample=1;sample<=20;sample++) {
            ticks(20);double work=sample*5*e.speed();
            var update=new WheelEntry(e.key(),"",true,false,1,work,6,true,true);
            ClientWheelState.accept(ID,true,true,true,List.of(update),1,100+sample*5);
            double projectedWork=1000-state().remaining(update,0);
            if(projectedWork-work>5*e.speed()+1e-4)throw new AssertionError("Server lag must not accumulate unbounded prediction error");
        }
        ClientWheelState.clear();
    }
    private static void countdownHonorsStageChangesAndWorkResets() {
        ClientWheelState.clear();
        sync(fall(1,400),100);
        ticks(40);
        sync(fall(1,456),120);
        WheelEntry newStage=fall(2,0);
        sync(newStage,120);
        linearClose(state().remaining(newStage,0),newStage.duration(),"A completed stage starts a fresh countdown");
        sync(fall(2,100),121);
        ticks(12);
        sync(fall(2,120),127);
        WheelEntry reset=fall(2,0);
        sync(reset,127);
        linearClose(state().remaining(reset,0),reset.duration(),"An authoritative work reset restarts the same stage");
        ClientWheelState.clear();
    }
    private static WheelEntry fall(int stage,double work) {
        return new WheelEntry("damage:minecraft:fall","",true,false,stage,work,6,true,true);
    }
    private static void sync(WheelEntry entry,long serverTick) {
        ClientWheelState.accept(ID,true,true,true,List.of(entry),entry.stage(),serverTick);
    }
    private static void clockRateChangesWithoutJump() {
        ClientWheelState.clear();
        var normal=new WheelEntry("damage:minecraft:fall","",true,false,1,400,0,true,true);
        accept(true,true,normal,1);
        linearClose(state().remaining(normal,0),600,"Clock starts with 30 adaptation seconds");
        ticks(10);float before=state().remaining(normal,0);
        var faster=new WheelEntry(normal.key(),"",true,false,1,410,4,true,true);
        accept(true,true,faster,1);
        linearClose(state().remaining(faster,0),before,"A bonus packet changes speed without dividing or subtracting from the clock");
        ticks(5);
        linearClose(before-state().remaining(faster,0),11,"Five real ticks advance eleven adaptation ticks at x2.20");
        var sync=new WheelEntry(normal.key(),"",true,false,1,421,4,true,true);
        float atSync=state().remaining(faster,0);accept(true,true,sync,1);
        linearClose(state().remaining(sync,0),atSync,"Periodic server updates preserve the fast clock");
        ClientWheelState.clear();
    }
    private static WheelEntry entry(int stage,boolean enabled,boolean running,boolean progressing) {
        return new WheelEntry("mob:minecraft:warden","entity.minecraft.warden",enabled,true,stage,0,0,running,progressing);
    }
    private static void accept(boolean enabled,boolean equipped,WheelEntry e,long rev) {ClientWheelState.accept(ID,enabled,equipped,true,List.of(e),rev);}
    private static ClientWheelState.State state(){return ClientWheelState.get(ID);}
    private static void ticks(int count){for(int i=0;i<count;i++)ClientWheelState.tick();}
    private static void close(float actual,float expected,String message) {
        float delta=(actual-expected)%Mth.TWO_PI;
        if(Math.abs(delta)>1e-4 && Math.abs(Math.abs(delta)-Mth.TWO_PI)>1e-4)throw new AssertionError(message+": "+actual+" expected "+expected);
    }
    private static void linearClose(double actual,double expected,String message) {
        if(Math.abs(actual-expected)>1e-4)throw new AssertionError(message+": "+actual+" expected "+expected);
    }
}
