package ru.pasha.adaptationwheel.core;

import java.util.*;
import static ru.pasha.adaptationwheel.core.CombatKnowledge.*;

public final class CombatKnowledgeTest {
    private static Fact fact(String key,String actor,String direct,String phase,Kind kind,long tick){return new Fact(key,actor,"mod:boss",direct,"mod:pulse","mod:slow","far",phase,kind,tick);}
    public static void run(){
        var k=new CombatKnowledge();String key="attack:mod:pulse";
        k.describe(fact(key,"a","mod:beam","health-band:4",Kind.IMPACT,0));
        k.describe(fact(key,"a","mod:missile","health-band:4",Kind.IMPACT,20));
        check(k.summary(key).variants()==2,"Different projectiles collapsed into one observation");
        for(long tick=40;tick<=140;tick+=20)k.describe(fact(key,"a","mod:beam","health-band:4",Kind.IMPACT,tick));
        check(k.summary(key).intervalTicks()==20,"Consistent boss interval not learned");
        k.protection(key,false,0);k.protection(key,true,3.25);check(k.summary(key).verified()==1&&k.summary(key).leaks()==1&&k.summary(key).maxLeak()==3.25,"Measured leak not distinguished from successful protection");
        k.revised(key,AdaptationProfile.FIRE,AdaptationProfile.ELECTRIC);check(k.summary(key).previousProfile().equals("FIRE")&&k.summary(key).revisedProfile().equals("ELECTRIC"),"Category correction lost explanation");
        k.advisor(key,"pending");
        var restored=CombatKnowledge.restore(k.save());
        check(restored.summary(key).leaks()==1 && restored.summary(key).previousProfile().equals("FIRE"),
                "Persistence lost actual protection diagnostics");
        check(restored.summary(key).advisor().equals("local"),"A pending request survived a reload");
        for(int i=0;i<1000;i++)k.describe(fact("attack:mod:"+i,"x","mod:a","",Kind.IMPACT,i));
        check(k.save().size()>=1000&&k.summary("attack:mod:0").variants()==1,"Every observed attack stays: nothing is evicted to make room");
        for(int i=0;i<40;i++)k.describe(new Fact("attack:mod:many","x","mod:boss","mod:orb"+i,"mod:pulse","","far","",Kind.IMPACT,5000+i));
        check(k.summary("attack:mod:many").variants()==40,"Variants of one attack are counted past eight");
        for(String invalid:List.of("{\"profile\":\"MAGIC\",\"firstSeconds\":0,\"stepSeconds\":30,\"confidence\":80}","{\"profile\":\"MAGIC\",\"firstSeconds\":20.5,\"stepSeconds\":30,\"confidence\":80}","{\"profile\":\"GODMODE\",\"firstSeconds\":20,\"stepSeconds\":30,\"confidence\":80}","{\"profile\":\"MAGIC\",\"firstSeconds\":20,\"stepSeconds\":30,\"confidence\":80,\"command\":\"kill\"}")){
            boolean rejected=false;try{NeuralAdvice.parse(invalid);}catch(RuntimeException expected){rejected=true;}check(rejected,"Unsafe neural advice accepted");
        }
        var advice=NeuralAdvice.parse("{\"profile\":\"MAGIC\",\"firstSeconds\":25,\"stepSeconds\":35,\"confidence\":80}");check(advice.timings().fourth()==130*20,"Neural timings conversion incorrect");
        timingContexts();observedEvents();
        System.out.println("CombatKnowledgeTest: attack/actor/phase timing, cadence changes, contradiction/relearning, live hint expiry, ordered/legacy persistence, identities, measured leaks, revisions, bounds and strict neural data passed.");
    }
    private static void timingContexts(){
        var k=new CombatKnowledge();String key="attack:mod:pulse";
        String[] actors={"a","b","a","b","a","a","b","a","b"};long[] ticks={0,5,20,35,40,60,65,80,95};
        for(int i=0;i<ticks.length;i++){
            k.describe(fact(key,actors[i],"mod:beam","native:one",Kind.IMPACT,ticks[i]));
            if(ticks[i]==60||ticks[i]==80)check(k.summary(key).intervalTicks()==20,"Interleaved actors contaminated the 20-tick cadence");
        }
        check(k.summary(key).intervalTicks()==30,"Interleaved actors contaminated the 30-tick cadence");
        k.describe(fact(key,"a","mod:beam","native:two",Kind.IMPACT,100));check(k.summary(key).intervalTicks()==0,"A different phase inherited the old interval");
        k.describe(fact(key,"a","mod:missile","native:one",Kind.IMPACT,110));check(k.summary(key).intervalTicks()==0,"Different projectile inherited the old interval");
        k.describe(fact(key,"a","mod:beam","native:one",Kind.PROJECTILE,120));check(k.summary(key).intervalTicks()==0,"Projectile spawn and impact share timing evidence");
        var cadence=new CombatKnowledge();for(long tick=0;tick<=60;tick+=20){cadence.describe(fact(key,"a","mod:beam","",Kind.IMPACT,tick));cadence.describe(fact(key,"a","mod:beam","",Kind.IMPACT,tick+1));}
        check(cadence.summary(key).intervalTicks()==20,"Repeated callbacks moved the interval origin");
        cadence.describe(fact(key,"a","mod:beam","",Kind.IMPACT,140));check(cadence.summary(key).intervalTicks()==0,"Changed attack cadence kept a stale confident interval");
        for(long tick=220;tick<=620;tick+=80)cadence.describe(fact(key,"a","mod:beam","",Kind.IMPACT,tick));
        check(cadence.summary(key).intervalTicks()==80,"Changed cadence could not replace old timing evidence");
        cadence.describe(fact(key,"a","mod:beam","",Kind.IMPACT,10));check(cadence.summary(key).intervalTicks()==0,"Backwards world time retained old cadence");
    }
    private static void observedEvents(){
        var k=new CombatKnowledge();
        String phase="native:one", key="mob:minecraft:slime", shot="attack:mod:shot";
        for(int i=0;i<8;i++){
            String actor="actor"+i;
            var first=fact(key,actor,"",phase,Kind.WINDUP,100*i);
            k.event(first);
            k.event(first);
            check(k.summary(key).flow().equals("WINDUP:"+key),"Duplicate or cross-actor event");
            k.event(fact(shot,actor,"mod:shot",phase,Kind.PROJECTILE,100*i+1));
            check(k.summary(shot).flow().equals("WINDUP:"+key+" → PROJECTILE:"+shot),
                    "History must contain only the two events already observed");
            k.event(fact(key,actor,"",phase,Kind.IMPACT,100*i+2));
        }
        check(CombatKnowledge.restore(k.save()).summary(key).flow().isEmpty(),"Reload kept live events");
        k.event(fact(key,"actor7","","native:two",Kind.IMPACT,710));
        check(k.summary(shot).flow().isEmpty(),"Phase change kept prior events");
        check(k.summary(key).flow().equals("IMPACT:"+key),"Other phase leaked into the history");
        String timed="attack:mod:timed";
        for(long tick=5000;tick<=5060;tick+=20){Fact f=fact(timed,"timed-boss","mod:beam",phase,Kind.IMPACT,tick);k.describe(f);k.event(f);}
        check(k.summary(timed).intervalTicks()==20,"Missing cadence before expiry");
        k.expire(5261);check(k.summary(timed).intervalTicks()==0&&k.summary(timed).flow().isEmpty(),"Expired cadence remained visible");
        Fact first=fact(timed,"timed-boss","mod:beam",phase,Kind.IMPACT,5280);k.describe(first);k.event(first);
        check(k.summary(timed).intervalTicks()==0,"First post-expiry observation reused old interval samples");
        for(long tick=5300;tick<=5340;tick+=20){Fact f=fact(timed,"timed-boss","mod:beam",phase,Kind.IMPACT,tick);k.describe(f);k.event(f);}
        check(k.summary(timed).intervalTicks()==20&&!k.summary(timed).flow().isEmpty(),"Expired actor could not relearn live timing and flow");
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
}
