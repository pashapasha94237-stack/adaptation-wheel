package ru.pasha.adaptationwheel.server;

import com.mojang.authlib.GameProfile;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.core.AdaptationProfile;
import ru.pasha.adaptationwheel.net.GuardHit;

@GameTestHolder(AdaptationWheel.MOD_ID)
@PrefixGameTestTemplate(false)
public final class GuardJournalGameTests {
    private static final String ZOMBIE = "mob:minecraft:zombie";
    private static final ResourceLocation CHANNEL = new ResourceLocation(AdaptationWheel.MOD_ID,"state");

    /** Read the journal packet a real ServerPlayer receives after the normal damage and END handlers. */
    private static final class Wearer {
        final List<GuardHit> hits = new ArrayList<>();
        final ServerPlayer player;
        Wearer(GameTestHelper h) {
            var level = h.getLevel();
            player = new ServerPlayer(level.getServer(),level,new GameProfile(UUID.randomUUID(),"JournalTest"));
            var connection = new Connection(PacketFlow.SERVERBOUND) {
                @Override public void send(Packet<?> packet) { capture(packet); }
                @Override public void send(Packet<?> packet, PacketSendListener listener) { capture(packet); }
            };
            player.connection = new ServerGamePacketListenerImpl(level.getServer(),connection,player);
            for(int i=0;i<60;i++) player.tick();
            player.setPos(0,100,0);
            player.setHealth(20);
            player.setItemSlot(EquipmentSlot.HEAD,new ItemStack(AdaptationWheel.WHEEL.get()));
        }
        void capture(Packet<?> packet) {
            if(!(packet instanceof ClientboundCustomPayloadPacket payload) || !CHANNEL.equals(payload.getIdentifier())) return;
            var data = payload.getData();
            if(data.readUnsignedByte()==12) hits.add(new GuardHit(data.readUtf(256),data.readUtf(256),data.readUtf(256),
                    data.readUnsignedByte(),data.readUnsignedByte(),data.readFloat(),data.readVarInt()));
        }
        void playerEnd() { MinecraftForge.EVENT_BUS.post(new TickEvent.PlayerTickEvent(TickEvent.Phase.END,player)); }
        // Synchronous cases drain only this fixture. The boundary test below uses real server ticks.
        void end() { playerEnd(); GuardJournal.finish(player); }
        GuardHit one(GameTestHelper h) {
            end();
            check(h,hits.size()==1,"Expected one journal entry, received "+hits);
            return hits.remove(0);
        }
    }

    @GameTest(template="empty")
    public static void journalMeasuresArmorAbsorptionAndHealing(GameTestHelper h) {
        var wearer=new Wearer(h);
        var p=wearer.player;
        var source=p.damageSources().mobAttack(EntityType.HUSK.create(h.getLevel()));
        AdaptationEvents.state(p).setStage(ZOMBIE,2,AdaptationProfile.PHYSICAL);
        p.getAttribute(Attributes.ARMOR).setBaseValue(16);
        p.setAbsorptionAmount(1);
        p.hurt(source,10);
        float loss=20-p.getHealth();
        check(h,loss>0 && loss<5,"Armor and absorption must reduce the six remaining HP of incoming damage: "+loss);
        p.heal(10);
        var hit=wearer.one(h);
        check(h,p.getHealth()==20 && hit.equals(new GuardHit(ZOMBIE,"minecraft:husk",ZOMBIE,2,40,loss,1)),
                "HP before healing and the winning canonical species must survive: "+hit);
        p.invulnerableTime=0;
        p.setAbsorptionAmount(20);
        p.hurt(source,10);
        hit=wearer.one(h);
        check(h,hit.healthLoss()==0 && hit.percent()==40 && p.getAbsorptionAmount()<20,
                "Absorption can bring HP loss to zero after partial protection: "+hit);
        h.succeed();
    }

    @GameTest(template="empty")
    public static void journalCountsOnlyCommittedContactsAndGroupsMixedSources(GameTestHelper h) {
        var wearer=new Wearer(h);
        var p=wearer.player;
        var source=p.damageSources().mobAttack(EntityType.ZOMBIE.create(h.getLevel()));
        p.hurt(source,2);
        p.hurt(source,2); // Vanilla hurt cooldown.
        p.invulnerableTime=0;
        p.hurt(source,2);
        var hit=wearer.one(h);
        check(h,hit.equals(new GuardHit(ZOMBIE,"minecraft:zombie","",0,0,4,2)),"Two committed hits of three attempts: "+hit);
        AdaptationEvents.state(p).setStage(ZOMBIE,4,AdaptationProfile.PHYSICAL);
        var foreign=new LivingAttackEvent(p,source,2);
        foreign.setCanceled(true);
        MinecraftForge.EVENT_BUS.post(foreign);
        wearer.end();
        check(h,wearer.hits.isEmpty(),"A previously canceled attack must never produce wheel credit");
        var nextForeign=new LivingAttackEvent(p,source,2);
        nextForeign.setCanceled(true);
        MinecraftForge.EVENT_BUS.post(nextForeign);
        check(h,!p.hurt(source,2),"The wheel must cancel the next real attack of the same type");
        hit=wearer.one(h);
        check(h,hit.equals(new GuardHit(ZOMBIE,"minecraft:zombie",ZOMBIE,4,100,0,1)),
                "Only the wheel's own cancellation counts when the same source is reused: "+hit);
        check(h,!p.hurt(source,2),"Wheel must cancel this actual attack");
        p.invulnerableTime=0;
        p.hurt(p.damageSources().fall(),3);
        hit=wearer.one(h);
        check(h,hit.contacts()==2 && hit.healthLoss()==3 && hit.protectionKey().isEmpty() && hit.stage()==0 && hit.percent()==0,
                "Distinct winners retain total measured HP loss without a shared protection verdict: "+hit);
        p.invulnerableTime=0;
        p.hurt(p.damageSources().fall(),2);
        p.setHealth(p.getHealth()+1); // Direct write without a pre-heal event: the measured interval no longer agrees.
        p.hurt(source,2);
        hit=wearer.one(h);
        check(h,hit.contacts()==2 && hit.healthLoss()==-1 && hit.protectionKey().isEmpty(),
                "One unexplained HP change makes the aggregate loss unknown: "+hit);
        p.setItemSlot(EquipmentSlot.HEAD,ItemStack.EMPTY);
        p.invulnerableTime=0;
        p.hurt(source,2);
        wearer.end();
        check(h,wearer.hits.isEmpty(),"No journal without the wheel");
        h.succeed();
    }

    @GameTest(template="empty")
    public static void journalNamesPreciseAndLegacyProtectionWinners(GameTestHelper h) {
        var wearer=new Wearer(h);
        var p=wearer.player;
        var mob=EntityType.HUSK.create(h.getLevel());
        mob.setPos(p.getX()+3,p.getY()+20,p.getZ()+4);
        var towardMob=GuardJournal.direction(p,p.damageSources().mobAttack(mob));
        var unknown=GuardJournal.direction(p,p.damageSources().fall());
        check(h,Math.abs(towardMob.x-.6f)<.001f && Math.abs(towardMob.y-.8f)<.001f && unknown.x==0 && unknown.y==0,
                "The pulse points horizontally toward the source, or stays undirected for a fall");
        var state=AdaptationEvents.state(p);
        String family="attack:iceandfire:dragon_charge", legacy=family+"/fire";
        state.setStage(ZOMBIE,1,AdaptationProfile.PHYSICAL);
        state.setStage(legacy,4,AdaptationProfile.FIRE);
        ModAttackCompatibility.hurt(p,p.damageSources().mobAttack(mob),6,family);
        var hit=wearer.one(h);
        check(h,p.getHealth()==20 && hit.equals(new GuardHit(ZOMBIE,"minecraft:husk",legacy,4,100,0,1)),
                "Legacy protection can win a plain blow: "+hit);
        state.setStage(ZOMBIE,4,AdaptationProfile.PHYSICAL);
        state.setStage(legacy,2,AdaptationProfile.FIRE);
        ModAttackCompatibility.hurt(p,p.damageSources().thorns(mob),5,family);
        hit=wearer.one(h);
        check(h,p.getHealth()<20 && hit.sourceKey().equals(legacy) && hit.protectionKey().equals(legacy)
                        && hit.percent()==40 && Math.abs(hit.healthLoss()-(20-p.getHealth()))<.001,
                "Ordinary species immunity cannot replace the distinct attack's actual partial protection: "+hit);
        h.succeed();
    }

    @GameTest(template="empty")
    public static void journalSamplesBeforeStageCompletionAndDropsDisabledWheel(GameTestHelper h) {
        var wearer=new Wearer(h);
        var p=wearer.player;
        var state=AdaptationEvents.state(p);
        String key="damage:minecraft:fall";
        String completing="damage:minecraft:cactus";
        state.hit(completing,false);
        while(state.snapshot(completing).remaining()>1) state.tick();
        p.hurt(p.damageSources().fall(),3);
        var hit=wearer.one(h);
        check(h,state.stage(completing)==1 && p.getHealth()==20 && hit.equals(new GuardHit(key,"","",0,0,3,1)),
                "Completion healing and the new stage must not rewrite the hit: "+hit);
        state.setEnabled(false);
        p.invulnerableTime=0;
        p.hurt(p.damageSources().fall(),3);
        wearer.end();
        check(h,p.getHealth()==17 && wearer.hits.isEmpty(),"A disabled wheel must let damage through silently");
        h.succeed();
    }

    private static void check(GameTestHelper h, boolean ok, String message) { if(!ok) h.fail(message); }

    @GameTest(template="empty")
    public static void journalGroupsByRealServerTickAcrossPlayerTickEnd(GameTestHelper h) {
        var wearer=new Wearer(h);
        var p=wearer.player;
        var source=p.damageSources().fall();
        var server=h.getLevel().getServer();
        int firstTick=server.getTickCount();
        p.hurt(source,1);
        wearer.playerEnd();
        check(h,wearer.hits.isEmpty(),"Player END must leave the server frame open");
        p.invulnerableTime=0;
        p.hurt(source,3);
        h.runAfterDelay(1,()->{
            check(h,server.getTickCount()==firstTick+1,"The control must run in the next real server tick");
            check(h,wearer.hits.equals(List.of(new GuardHit("damage:minecraft:fall","","",0,0,4,2))),
                    "Both sides of Player END on the first tick must form one packet: "+wearer.hits);
            p.invulnerableTime=0;
            p.hurt(source,2);
            wearer.playerEnd();
            check(h,wearer.hits.size()==1,"The new server frame must wait for its own END");
        });
        h.runAfterDelay(2,()->{
            check(h,wearer.hits.size()==2 && wearer.hits.get(1).equals(new GuardHit("damage:minecraft:fall","","",0,0,2,1)),
                    "The hit before the next Player END must have its own server tick: "+wearer.hits);
            h.succeed();
        });
    }
}
