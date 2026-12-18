package ru.pasha.adaptationwheel.client;

import java.lang.management.ManagementFactory;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.common.Mod;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.MetaConfig;
import ru.pasha.adaptationwheel.core.*;
import ru.pasha.adaptationwheel.net.MetaNetwork;

/** Client observations are bounded; the server alone awards utility stages. */
@Mod.EventBusSubscriber(modid=AdaptationWheel.MOD_ID,value=Dist.CLIENT)
public final class MetaClient {
    private static final NotificationMemory NOTIFICATIONS=new NotificationMemory();
    private static final EnumMap<MetaMechanic,Integer> STAGES=new EnumMap<>(MetaMechanic.class);
    private static final Set<MetaMechanic> ENABLED=EnumSet.noneOf(MetaMechanic.class);
    private static final EnumMap<MetaMechanic,Long> SENT=new EnumMap<>(MetaMechanic.class);
    private static boolean equipped;
    private static int ticks;
    private static final SustainedPressure HEAP_WINDOW=new SustainedPressure();
    private static double heapRatio;
    private static String noise="";
    private static long noiseUntil;
    private static Component forwardedOverlay;
    private MetaClient(){}
    public static boolean active(MetaMechanic m){return equipped&&ENABLED.contains(m)&&MetaConfig.enabled(m);}
    public static int stage(MetaMechanic m){return STAGES.getOrDefault(m,0);}
    public static boolean full(MetaMechanic m){return active(m)&&stage(m)>=4;}
    public static double heapRatio(){return heapRatio;}
    static boolean canReport(MetaMechanic m){
        var listener=Minecraft.getInstance().getConnection();
        if(listener==null)return false;
        boolean local=listener.getConnection().isMemoryConnection();
        return MetaConfig.allowClientReport(m,local,MetaConfig.CLIENT.isLoaded()&&MetaConfig.SHARE_CLIENT_SIGNALS.get());
    }
    private static void expose(MetaMechanic m){
        // Recheck consent at send time, including callbacks from the config watcher.
        if(!equipped||!canReport(m))return;
        long now=System.nanoTime();if(now-SENT.getOrDefault(m,Long.MIN_VALUE/2)<5_000_000_000L)return;
        SENT.put(m,now);MetaNetwork.action(m.key);
    }
    public static void report(MetaMechanic m){expose(m);}
    public static void tick(){
        ticks++;Minecraft mc=Minecraft.getInstance();var state=mc.player==null?null:ClientWheelState.get(mc.player.getId());
        equipped=mc.player!=null&&mc.player.isAlive()&&state!=null&&state.enabled()&&state.equipped();ENABLED.clear();STAGES.clear();
        if(state!=null)for(var e:state.entries()){var m=MetaMechanic.fromKey(e.key());if(m!=null){STAGES.put(m,e.stage());if(e.enabled())ENABLED.add(m);}}
        for(var m:MetaMechanic.ALL)if(!STAGES.containsKey(m))ENABLED.add(m);
        if(mc.level==null||mc.player==null||mc.isPaused()){HEAP_WINDOW.clear();return;}
        if(ticks%20==0){var usage=ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();long max=usage.getMax()>0?usage.getMax():Runtime.getRuntime().maxMemory();heapRatio=max>0?(double)usage.getUsed()/max:0;
            double threshold=MetaConfig.CLIENT.isLoaded()?MetaConfig.HEAP_PRESSURE.get():.85;
            boolean pressure=equipped&&heapRatio>=threshold&&canReport(MetaMechanic.MEMORY);
            if(HEAP_WINDOW.sample(System.nanoTime(),pressure,10_000_000_000L,3_000_000_000L))expose(MetaMechanic.MEMORY);
            OutsideClient.second(heapRatio,threshold);
            if(full(MetaMechanic.BORDER)&&mc.screen==null&&mc.player.input.forwardImpulse>0&&Math.abs(mc.level.getWorldBorder().getDistanceToBorder(mc.player))<2){
                var dir=mc.player.getLookAngle();var b=mc.level.getWorldBorder();double x=mc.player.getX(),z=mc.player.getZ();
                boolean out=x<b.getMinX()||x>b.getMaxX()||z<b.getMinZ()||z>b.getMaxZ();
                if(out||x-b.getMinX()<2&&dir.x<-.4||b.getMaxX()-x<2&&dir.x>.4||z-b.getMinZ()<2&&dir.z<-.4||b.getMaxZ()-z<2&&dir.z>.4)MetaNetwork.action("border");
            }
        }
    }
    public static boolean overlay(Component component){if(component==forwardedOverlay){forwardedOverlay=null;return false;}return message(component,false);}
    private static boolean message(Component component,boolean playerChat){
        if(!equipped||!active(MetaMechanic.NOISE)||playerChat)return false;
        long now=System.currentTimeMillis();var repeat=NOTIFICATIONS.receive(component.getString(),now,full(MetaMechanic.NOISE));
        if(repeat.count()>=5)expose(MetaMechanic.NOISE);
        if(repeat.count()>1&&stage(MetaMechanic.NOISE)>0){noise=component.getString()+" ×"+repeat.count();noiseUntil=now+4000;}
        return repeat.group();
    }
    @SubscribeEvent public static void chat(ClientChatReceivedEvent e){if(message(e.getMessage(),!e.isSystem()))e.setCanceled(true);else if(e instanceof ClientChatReceivedEvent.System system&&system.isOverlay())forwardedOverlay=e.getMessage();}
    public static void render(GuiGraphics g,int width,int height){
        if(!equipped)return;var mc=Minecraft.getInstance();long now=System.currentTimeMillis();
        if(active(MetaMechanic.NOISE)&&now<noiseUntil)g.drawCenteredString(mc.font,mc.font.plainSubstrByWidth(noise,width-30),width/2,height-72,0xFFEBC568);
    }
    public static void logout(){equipped=false;ticks=0;HEAP_WINDOW.clear();heapRatio=0;STAGES.clear();ENABLED.clear();SENT.clear();NOTIFICATIONS.clear();forwardedOverlay=null;noise="";noiseUntil=0;OutsideClient.logout();}

    @SubscribeEvent public static void inventory(net.minecraftforge.client.event.ScreenEvent.Render.Post e){
        if(!active(MetaMechanic.POCKET)||stage(MetaMechanic.POCKET)<1||!(e.getScreen() instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> screen))return;
        var mc=Minecraft.getInstance();if(mc.player==null)return;var slots=screen.getMenu().slots;
        for(var slot:slots){var item=slot.getItem();if(slot.container!=mc.player.getInventory()||item.isEmpty()||!item.isStackable())continue;
            boolean duplicate=false;for(var other:slots)if(other!=slot&&other.container==slot.container&&net.minecraft.world.item.ItemStack.isSameItemSameTags(item,other.getItem())){duplicate=true;break;}
            if(duplicate)e.getGuiGraphics().renderOutline(screen.getGuiLeft()+slot.x-1,screen.getGuiTop()+slot.y-1,18,18,0xFFB99B50);
        }
    }
}
