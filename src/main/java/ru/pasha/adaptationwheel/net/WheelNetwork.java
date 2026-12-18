package ru.pasha.adaptationwheel.net;
import java.util.*;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.*;
import net.minecraftforge.network.simple.SimpleChannel;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.client.ClientWheelState;
import ru.pasha.adaptationwheel.client.AdaptationScreen;
import ru.pasha.adaptationwheel.server.*;
import ru.pasha.adaptationwheel.core.AdaptationProfile;
import ru.pasha.adaptationwheel.core.AdaptationState;
import ru.pasha.adaptationwheel.core.CombatKnowledge;
import ru.pasha.adaptationwheel.core.StageDurations;
import ru.pasha.adaptationwheel.core.AdaptationTimings;
import ru.pasha.adaptationwheel.core.StageProtections;
import ru.pasha.adaptationwheel.core.MetaMechanic;
import ru.pasha.adaptationwheel.core.SwordSettings;
import ru.pasha.adaptationwheel.core.WheelSkin;

public final class WheelNetwork {
    private static final com.google.gson.Gson ANALYSIS_JSON=new com.google.gson.Gson();
    private static final String PROTOCOL="38";
    /** Each player's wheel look, as their client chose it (cosmetic, so the client decides). Server thread only. */
    private static final Map<UUID,WheelSkin> SKINS=new HashMap<>();
    private static final Map<ServerPlayer,SwordSettings.Values> SWORD_SIGNATURES=new WeakHashMap<>();
    private static final Map<ServerPlayer,Integer> CATALOGUE_SIGNATURES=new WeakHashMap<>();
    private static final Map<ServerPlayer,Long> CATALOGUE_REQUESTS=new WeakHashMap<>();
    private static final Map<ServerPlayer,Long> LAST_GUARD_PULSE=new WeakHashMap<>();
    private static final Map<ServerPlayer,OwnerSync> OWNER_SYNC=new WeakHashMap<>();
    private static final Map<ServerPlayer,VisualPacket> LAST_VISUAL=new WeakHashMap<>();
    private static final Map<ServerPlayer,Long> OWNER_RESYNCS=new WeakHashMap<>();
    private static final int GUARD_PULSE_INTERVAL=10;
    private static long catalogueBatch;
    private static final SimpleChannel CHANNEL=NetworkRegistry.newSimpleChannel(
        new ResourceLocation(AdaptationWheel.MOD_ID,"state"),() -> PROTOCOL,PROTOCOL::equals,PROTOCOL::equals);
    private WheelNetwork() {}
    public static void register() {
        WorldSettingsNetwork.register(CHANNEL);
        SwordAbilityNetwork.register(CHANNEL, 18);
        WorldSlashVisualNetwork.register(CHANNEL,24);
        TrailNetwork.register(CHANNEL,25);
        ParryNetwork.register(CHANNEL,26);
        CHANNEL.messageBuilder(GuardHit.class,12,NetworkDirection.PLAY_TO_CLIENT)
            .encoder(GuardHit::encode).decoder(GuardHit::decode).consumerMainThread((hit,ctx) -> {
                DistExecutor.unsafeRunWhenOn(Dist.CLIENT,() -> () -> ClientReceiver.guardHit(hit));
                ctx.get().setPacketHandled(true);
            }).add();
        CHANNEL.messageBuilder(GuardPulse.class,13,NetworkDirection.PLAY_TO_CLIENT)
            .encoder(GuardPulse::encode).decoder(GuardPulse::decode).consumerMainThread(GuardPulse::handle).add();
        CHANNEL.messageBuilder(ParryPacket.class,11,NetworkDirection.PLAY_TO_CLIENT)
            .encoder(ParryPacket::encode).decoder(ParryPacket::decode).consumerMainThread(ParryPacket::handle).add();
        CHANNEL.messageBuilder(StatePacket.class,0,NetworkDirection.PLAY_TO_CLIENT)
            .encoder(StatePacket::encode).decoder(StatePacket::decode).consumerMainThread(StatePacket::handle).add();
        CHANNEL.messageBuilder(TogglePacket.class,1,NetworkDirection.PLAY_TO_SERVER)
            .encoder(TogglePacket::encode).decoder(TogglePacket::decode).consumerMainThread(TogglePacket::handle).add();
        CHANNEL.messageBuilder(OpenPacket.class,2,NetworkDirection.PLAY_TO_CLIENT)
            .encoder((p,b) -> {}).decoder(b -> new OpenPacket()).consumerMainThread(OpenPacket::handle).add();
        CHANNEL.messageBuilder(CataloguePacket.class,3,NetworkDirection.PLAY_TO_CLIENT)
            .encoder(CataloguePacket::encode).decoder(CataloguePacket::decode).consumerMainThread(CataloguePacket::handle).add();
        CHANNEL.messageBuilder(CatalogueRequest.class,4,NetworkDirection.PLAY_TO_SERVER)
            .encoder((p,b) -> {}).decoder(b -> new CatalogueRequest()).consumerMainThread(CatalogueRequest::handle).add();
        CHANNEL.messageBuilder(SwordSettingsPacket.class,5,NetworkDirection.PLAY_TO_CLIENT)
            .encoder(SwordSettingsPacket::encode).decoder(SwordSettingsPacket::decode).consumerMainThread(SwordSettingsPacket::handle).add();
        CHANNEL.messageBuilder(SkinChoicePacket.class,6,NetworkDirection.PLAY_TO_SERVER)
            .encoder(SkinChoicePacket::encode).decoder(SkinChoicePacket::decode).consumerMainThread(SkinChoicePacket::handle).add();
        CHANNEL.messageBuilder(SkinPacket.class,7,NetworkDirection.PLAY_TO_CLIENT)
            .encoder(SkinPacket::encode).decoder(SkinPacket::decode).consumerMainThread(SkinPacket::handle).add();
        CHANNEL.messageBuilder(VoidTextPacket.class,8,NetworkDirection.PLAY_TO_CLIENT)
            .encoder(VoidTextPacket::encode).decoder(VoidTextPacket::decode).consumerMainThread(VoidTextPacket::handle).add();
        CHANNEL.messageBuilder(VoidTextWatch.class,9,NetworkDirection.PLAY_TO_SERVER)
            .encoder(VoidTextWatch::encode).decoder(VoidTextWatch::decode).consumerMainThread(VoidTextWatch::handle).add();
        CHANNEL.messageBuilder(CategoryFixPacket.class,10,NetworkDirection.PLAY_TO_SERVER)
            .encoder(CategoryFixPacket::encode).decoder(CategoryFixPacket::decode).consumerMainThread(CategoryFixPacket::handle).add();
        CHANNEL.messageBuilder(VisualPacket.class,22,NetworkDirection.PLAY_TO_CLIENT)
            .encoder(VisualPacket::encode).decoder(VisualPacket::decode).consumerMainThread(VisualPacket::handle).add();
        CHANNEL.messageBuilder(OwnerResync.class,23,NetworkDirection.PLAY_TO_SERVER)
            .encoder((packet,buffer) -> {}).decoder(buffer -> new OwnerResync()).consumerMainThread(OwnerResync::handle).add();
    }
    public static void sync(ServerPlayer player) {
        syncSwordSettings(player);
        StatePacket update=ownerUpdate(player,false);
        sendOwner(player,update);
        VisualPacket visual=OWNER_SYNC.get(player).visual;
        if (!visual.samePose(LAST_VISUAL.get(player))) {
            CHANNEL.send(PacketDistributor.TRACKING_ENTITY.with(() -> player),visual);
            LAST_VISUAL.put(player,visual);
        }
        syncCatalogue(player,false,OWNER_SYNC.get(player).catalogueSignature);
    }
    public static void sendTo(ServerPlayer subject,ServerPlayer viewer) {
        if(subject==viewer) {
            sendOwner(viewer,snapshot(subject));
            syncSwordSettings(viewer);
            syncCatalogue(subject,false,OWNER_SYNC.get(subject).catalogueSignature);
        } else {
            var target=PacketDistributor.PLAYER.with(() -> viewer);
            CHANNEL.send(target,visualSnapshot(subject));
            CHANNEL.send(target,new SkinPacket(subject.getId(),skin(subject).id));
        }
    }
    /** Client side: tells the server this computer's look; false when the server has no wheel channel. */
    public static boolean chooseSkin(net.minecraft.network.Connection connection,String id) {
        if(!CHANNEL.isRemotePresent(connection)) return false;
        CHANNEL.sendToServer(new SkinChoicePacket(id));
        return true;
    }
    /** A player's look changed: everyone who sees that player is told (the player's own client already knows). */
    public static void chooseSkin(ServerPlayer player,WheelSkin skin) {
        WheelSkin old=skin(player);
        if(skin==WheelSkin.CLASSIC) SKINS.remove(player.getUUID()); else SKINS.put(player.getUUID(),skin);
        if(old!=skin) CHANNEL.send(PacketDistributor.TRACKING_ENTITY.with(() -> player),new SkinPacket(player.getId(),skin.id));
    }
    public static WheelSkin skin(ServerPlayer player) { return SKINS.getOrDefault(player.getUUID(),WheelSkin.CLASSIC); }
    private record SkinChoicePacket(String id) {
        void encode(FriendlyByteBuf b) { b.writeUtf(id,64); }
        static SkinChoicePacket decode(FriendlyByteBuf b) { return new SkinChoicePacket(b.readUtf(64)); }
        void handle(Supplier<NetworkEvent.Context> ctx) {
            ServerPlayer player=ctx.get().getSender();
            // an unknown id (a newer mod's look) is the classic wheel here, as on every client of this version
            if(player!=null) chooseSkin(player,WheelSkin.byId(id));
            ctx.get().setPacketHandled(true);
        }
    }
    private record SkinPacket(int entityId,String id) {
        void encode(FriendlyByteBuf b) { b.writeVarInt(entityId); b.writeUtf(id,64); }
        static SkinPacket decode(FriendlyByteBuf b) { return new SkinPacket(b.readVarInt(),b.readUtf(64)); }
        void handle(Supplier<NetworkEvent.Context> ctx) {
            DistExecutor.unsafeRunWhenOn(Dist.CLIENT,() -> () -> ClientReceiver.skin(this));
            ctx.get().setPacketHandled(true);
        }
    }
    /** Client side: the look menu started or stopped showing the Infinite Void; false when the server has no wheel channel. */
    public static boolean watchVoidText(net.minecraft.network.Connection connection,boolean watching) {
        if(!CHANNEL.isRemotePresent(connection)) return false;
        CHANNEL.sendToServer(new VoidTextWatch(watching));
        return true;
    }
    public static void voidText(ServerPlayer player,int ticks,boolean read) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),new VoidTextPacket(ticks,read));
    }
    private record VoidTextWatch(boolean watching) {
        void encode(FriendlyByteBuf b) { b.writeBoolean(watching); }
        static VoidTextWatch decode(FriendlyByteBuf b) { return new VoidTextWatch(b.readBoolean()); }
        void handle(Supplier<NetworkEvent.Context> ctx) {
            ServerPlayer player=ctx.get().getSender();
            if(player!=null) VoidTextAdaptation.watch(player,watching);
            ctx.get().setPacketHandled(true);
        }
    }
    private record VoidTextPacket(int ticks,boolean read) {
        void encode(FriendlyByteBuf b) { b.writeVarInt(ticks); b.writeBoolean(read); }
        static VoidTextPacket decode(FriendlyByteBuf b) { return new VoidTextPacket(b.readVarInt(),b.readBoolean()); }
        void handle(Supplier<NetworkEvent.Context> ctx) {
            DistExecutor.unsafeRunWhenOn(Dist.CLIENT,() -> () -> ClientReceiver.voidText(this));
            ctx.get().setPacketHandled(true);
        }
    }
    public static void openMenu(ServerPlayer player) {
        if (!ru.pasha.adaptationwheel.item.WheelItem.canOpenMenu(player)) return;
        sync(player);
        syncCatalogue(player,true);
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),new OpenPacket());
    }
    public static void setEnabled(String key,boolean enabled) { CHANNEL.sendToServer(new TogglePacket(key,enabled ? ToggleAction.ENABLE : ToggleAction.DISABLE)); }
    public static void toggle(String key) { CHANNEL.sendToServer(new TogglePacket(key,ToggleAction.FLIP)); }
    /** Client side: the player's category for a row, or null to give it back to the analyzer. */
    public static void fixCategory(String key,AdaptationProfile profile) { CHANNEL.sendToServer(new CategoryFixPacket(key,profile==null?"":profile.name())); }
    /** Server side: only the sender's own rows the analyzer has an opinion on; stages and protection never come from this. */
    public static boolean fixCategory(ServerPlayer player,String key,AdaptationProfile profile) {
        var state=AdaptationEvents.state(player);
        if(!SmartAttackAnalyzer.fixable(player,state.snapshot(key)) || !state.setManualCategory(key,profile))return false;
        AdaptationEvents.saveAndSync(player);
        return true;
    }
    public static void requestCatalogue() { CHANNEL.sendToServer(new CatalogueRequest()); }
    public static void refreshWorldSettings() { WorldSettingsNetwork.request(CHANNEL); }
    public static boolean saveWorldSettings(int id,ru.pasha.adaptationwheel.WheelSettings.Scope scope,
                                             Map<String,ru.pasha.adaptationwheel.WheelSettings.Change> changes) {
        return WorldSettingsNetwork.save(CHANNEL,id,scope,changes);
    }
    public static void forget(ServerPlayer player) {
        CATALOGUE_SIGNATURES.remove(player);CATALOGUE_REQUESTS.remove(player);SWORD_SIGNATURES.remove(player);
        SKINS.remove(player.getUUID());LAST_GUARD_PULSE.remove(player);OWNER_SYNC.remove(player);
        LAST_VISUAL.remove(player);OWNER_RESYNCS.remove(player);
    }
    public static void clearServerState() {
        CATALOGUE_SIGNATURES.clear();CATALOGUE_REQUESTS.clear();SWORD_SIGNATURES.clear();SKINS.clear();LAST_GUARD_PULSE.clear();
        OWNER_SYNC.clear();LAST_VISUAL.clear();OWNER_RESYNCS.clear();
    }
    private static void syncSwordSettings(ServerPlayer player) {
        // The integrated client already reads the server's settings in the same process.
        if (player.connection.connection.isMemoryConnection()) return;
        var values=SwordSettings.current();
        if(values.equals(SWORD_SIGNATURES.get(player)))return;
        CHANNEL.send(PacketDistributor.PLAYER.with(()->player),new SwordSettingsPacket(values));
        SWORD_SIGNATURES.put(player,values);
    }
    private record SwordSettingsPacket(SwordSettings.Values values) {
        void encode(FriendlyByteBuf b){
            b.writeDouble(values.baseDamage());b.writeDouble(values.undeadMultiplier());b.writeDouble(values.cursedSpiritMultiplier());
            b.writeVarInt(values.specialMobs().size());for(String id:values.specialMobs())b.writeUtf(id,256);
            b.writeVarInt(values.mobMultipliers().size());values.mobMultipliers().forEach((id,multiplier)->{b.writeUtf(id,256);b.writeDouble(multiplier);});
        }
        static SwordSettingsPacket decode(FriendlyByteBuf b){
            double base=b.readDouble(),undead=b.readDouble(),cursed=b.readDouble();int count=b.readVarInt();
            if(count<0 || count>65536)throw new IllegalArgumentException("Invalid special mob count");
            List<String> mobs=new ArrayList<>(count);for(int i=0;i<count;i++)mobs.add(b.readUtf(256));
            int overrides=b.readVarInt();if(overrides<0 || overrides>65536)throw new IllegalArgumentException("Invalid multiplier count");
            Map<String,Double> multipliers=new LinkedHashMap<>();for(int i=0;i<overrides;i++)multipliers.put(b.readUtf(256),b.readDouble());
            return new SwordSettingsPacket(new SwordSettings.Values(base,undead,cursed,mobs,multipliers));
        }
        void handle(Supplier<NetworkEvent.Context> ctx) {
            var context = ctx.get();
            if (!context.getNetworkManager().isMemoryConnection()) context.enqueueWork(() -> SwordSettings.replace(values));
            context.setPacketHandled(true);
        }
    }
    private static void syncCatalogue(ServerPlayer player,boolean requested) {
        int[] signature={catalogueSeed(AdaptationTimings.revision(),WorldStudy.registryRevision(player))};
        AdaptationEvents.state(player).forEachSnapshot(row -> signature[0]=foldCategory(signature[0],row));
        syncCatalogue(player,requested,signature[0]);
    }
    private static int catalogueSeed(long timingRevision,int registryRevision) {
        return 31*Long.hashCode(timingRevision)+registryRevision;
    }
    private static int foldCategory(int signature,AdaptationState.Snapshot row) {
        return (31*signature+row.key().hashCode())*31+row.category().ordinal();
    }
    private static void syncCatalogue(ServerPlayer player,boolean requested,int signature) {
        boolean changed=!Objects.equals(CATALOGUE_SIGNATURES.get(player),signature);
        long now=player.serverLevel().getGameTime();
        if(!changed && (!requested || now-CATALOGUE_REQUESTS.getOrDefault(player,Long.MIN_VALUE/2)<20)) return;
        var catalogue=AdaptationCatalogue.entries(player);
        CATALOGUE_SIGNATURES.put(player,signature);CATALOGUE_REQUESTS.put(player,now);
        long batch=++catalogueBatch;
        int count=Math.max(1,(catalogue.size()+255)/256);
        for(int i=0;i<count;i++) {
            var chunk=catalogue.subList(i*256,Math.min(catalogue.size(),(i+1)*256));
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),new CataloguePacket(batch,i,count,chunk));
        }
    }
    // The full snapshot and delta both pass through StatePacket.encode and the same chunking path.
    private static StatePacket snapshot(ServerPlayer player) { return ownerUpdate(player,true); }
    private static StatePacket ownerUpdate(ServerPlayer player,boolean force) {
        return OWNER_SYNC.computeIfAbsent(player,ignored -> new OwnerSync()).update(player,force);
    }
    private static boolean progressing(ServerPlayer player,AdaptationState.Snapshot row,boolean active) {
        return active && row.enabled() && row.running() && AdaptationState.canProgress(row.boss(),row.stage())
            && AdaptationEvents.serverAllowsProgress(row.key())
            && (!row.key().equals(AdaptationProfile.DARK_KEY) || DarknessLight.isDark(player));
    }
    private static WheelEntry encodeRow(ServerPlayer player,AdaptationState.Snapshot row,boolean progressing,int experience) {
        String key=row.key();
        boolean utility=MetaMechanic.fromKey(key)!=null;
        AnalysisInfo analysis=SmartAttackAnalyzer.info(player,row);
        return new WheelEntry(key,DamageCategories.translationKey(key),row.enabled(),row.boss(),row.stage(),row.work(),
            row.hits(),row.running(),progressing,row.category(),row.timings(),AdaptationTimings.hitAccelerationPercent(),
            MetaMechanic.protections(key),!utility && AdaptationTimings.existenceEnabled(),
            !utility && AdaptationTimings.oneHitKillEnabled(),analysis,row.manualProfile()==null ? null : row.profile(),
            !utility && (row.manualProfile()!=null || analysis.present()),experience);
    }

    private static final class CachedRow {
        final AdaptationState.Snapshot snapshot;
        final CombatKnowledge.Summary knowledge;
        final WheelEntry entry;
        long seen,position;

        CachedRow(AdaptationState.Snapshot snapshot,CombatKnowledge.Summary knowledge,WheelEntry entry,long position) {
            this.snapshot=snapshot;
            this.knowledge=knowledge;
            this.entry=entry;
            this.position=position;
        }
    }

    private static final class OwnerSync {
        private final Map<String,CachedRow> rows=new HashMap<>();
        private AdaptationState source;
        private ResourceKey<net.minecraft.world.level.Level> dimension;
        private long sequence,position,timingRevision;
        private int catalogueSignature,registryRevision;
        private boolean analysisEnabled;
        private VisualPacket visual;

        StatePacket update(ServerPlayer player,boolean force) {
            var state=AdaptationEvents.state(player);
            var level=player.serverLevel();
            int id=player.getId();
            boolean full=force || source!=state || dimension!=level.dimension() || visual.entityId!=id;
            if (full) {
                rows.clear();
                position=0;
                source=state;
                dimension=level.dimension();
            }
            long timing=AdaptationTimings.revision();
            int registry=WorldStudy.registryRevision(player);
            boolean analysis=AdaptationTimings.analysisEnabled();
            boolean refresh=timing!=timingRevision || registry!=registryRevision || analysis!=analysisEnabled;
            timingRevision=timing;
            registryRevision=registry;
            analysisEnabled=analysis;
            boolean enabled=state.enabled();
            boolean equipped=AdaptationEvents.equipped(player);

            var scan=new OwnerScan(this,player,enabled && equipped,refresh,state.experiencePercents(),
                analysis ? CombatObserver.knowledge(player) : null,++sequence,catalogueSeed(timing,registry));
            state.forEachSnapshot(scan::visit);
            rows.entrySet().removeIf(entry -> {
                if (entry.getValue().seen==sequence) return false;
                scan.removed.add(entry.getKey());
                return true;
            });
            catalogueSignature=scan.catalogueSignature;
            long serverTick=level.getGameTime();
            visual=new VisualPacket(id,enabled,equipped,scan.existence,state.revision(),serverTick);
            return new StatePacket(id,enabled,equipped,state.nightVisionEnabled(),scan.changed,state.revision(),serverTick,
                sequence,full,scan.removed,0,true);
        }
    }

    /** A single ordered pass. Stable rows keep their encoded values; only changed rows become packet entries. */
    private static final class OwnerScan {
        private final OwnerSync owner;
        private final ServerPlayer player;
        private final boolean active,refresh;
        private final Map<String,Integer> experience;
        private final CombatKnowledge knowledge;
        private final long sequence;
        private final List<WheelEntry> changed=new ArrayList<>();
        private final List<String> removed=new ArrayList<>();
        private long previousPosition;
        private boolean appending,existence;
        private int catalogueSignature;

        OwnerScan(OwnerSync owner,ServerPlayer player,boolean active,boolean refresh,Map<String,Integer> experience,
                  CombatKnowledge knowledge,long sequence,int catalogueSignature) {
            this.owner=owner;
            this.player=player;
            this.active=active;
            this.refresh=refresh;
            this.experience=experience;
            this.knowledge=knowledge;
            this.sequence=sequence;
            this.catalogueSignature=catalogueSignature;
        }

        void visit(AdaptationState.Snapshot row) {
            String key=row.key();
            catalogueSignature=foldCategory(catalogueSignature,row);
            boolean advancing=progressing(player,row,active);
            existence|=advancing && row.boss() && row.stage()==4 && MetaMechanic.fromKey(key)==null;
            int percent=experience.getOrDefault(key,0);
            var summary=knowledge==null ? CombatKnowledge.Summary.EMPTY : knowledge.summary(key);
            var cached=owner.rows.get(key);

            // Keep the longest in-order prefix. A moved key is removed then reinserted at the tail.
            // New progress appends in normal play; forget + recreate can also move an existing key.
            boolean added=cached==null;
            boolean moved=!added && (appending || cached.position<=previousPosition);
            if (added || moved) appending=true;
            else previousPosition=cached.position;
            if (moved) removed.add(key);
            boolean rebuild=added || refresh || !cached.snapshot.equals(row) || !cached.knowledge.equals(summary)
                || cached.entry.progressing()!=advancing || cached.entry.experiencePercent()!=percent;
            if (rebuild) {
                WheelEntry entry=encodeRow(player,row,advancing,percent);
                if (added || moved || !entry.equals(cached.entry)) changed.add(entry);
                long rowPosition=added || moved ? ++owner.position : cached.position;
                cached=new CachedRow(row,summary,entry,rowPosition);
                owner.rows.put(key,cached);
            } else if (moved) {
                cached.position=++owner.position;
                changed.add(cached.entry);
            }
            cached.seen=sequence;
        }
    }

    private static VisualPacket visualSnapshot(ServerPlayer player) {
        var state=AdaptationEvents.state(player);
        boolean equipped=AdaptationEvents.equipped(player);
        boolean enabled=state.enabled();
        boolean[] existence={false};
        if (enabled && equipped && AdaptationTimings.existenceEnabled()) {
            state.forEachSnapshot(row -> {
                if (!existence[0] && row.boss() && row.stage()==4 && MetaMechanic.fromKey(row.key())==null
                        && progressing(player,row,true)) existence[0]=true;
            });
        }
        return new VisualPacket(player.getId(),enabled,equipped,existence[0],state.revision(),player.serverLevel().getGameTime());
    }

    private record VisualPacket(int entityId,boolean enabled,boolean equipped,boolean existence,long revision,long serverTick) {
        boolean samePose(VisualPacket other) {
            return other!=null && entityId==other.entityId && enabled==other.enabled && equipped==other.equipped
                && existence==other.existence && revision==other.revision;
        }
        void encode(FriendlyByteBuf b) {
            b.writeVarInt(entityId);
            b.writeByte((enabled ? 1 : 0) | (equipped ? 2 : 0) | (existence ? 4 : 0));
            b.writeVarLong(revision);
            b.writeVarLong(serverTick);
        }
        static VisualPacket decode(FriendlyByteBuf b) {
            int id=b.readVarInt(),flags=b.readUnsignedByte();
            return new VisualPacket(id,(flags&1)!=0,(flags&2)!=0,(flags&4)!=0,b.readVarLong(),b.readVarLong());
        }
        void handle(Supplier<NetworkEvent.Context> ctx) {
            DistExecutor.unsafeRunWhenOn(Dist.CLIENT,() -> () -> ClientReceiver.visual(this));
            ctx.get().setPacketHandled(true);
        }
    }

    private record OwnerResync() {
        void handle(Supplier<NetworkEvent.Context> ctx) {
            ServerPlayer player=ctx.get().getSender();
            if (player!=null) {
                long now=player.serverLevel().getGameTime();
                Long previous=OWNER_RESYNCS.get(player);
                if (previous==null || now<previous || now-previous>=20) {
                    OWNER_RESYNCS.put(player,now);
                    sendTo(player,player);
                }
            }
            ctx.get().setPacketHandled(true);
        }
    }

    private static void sendOwner(ServerPlayer player,StatePacket update) {
        var target=PacketDistributor.PLAYER.with(() -> player);
        for (StatePacket part:update.chunks()) CHANNEL.send(target,part);
    }

    private record StatePacket(int entityId,boolean enabled,boolean equipped,boolean nightVision,List<WheelEntry> entries,
                               long revision,long serverTick,long sequence,boolean full,List<String> removed,int chunk,boolean last) {
        // Vanilla's custom payload ceiling is 1 MiB. Keep a margin for the channel and packet headers.
        private static final int CHUNK_BUDGET=768*1024;

        List<StatePacket> chunks() {
            if (entries.size()<=40 && removed.size()<=40) return List.of(this);
            List<StatePacket> batches=new ArrayList<>();
            int nextEntry=0,nextRemoval=0;
            while (nextEntry<entries.size() || nextRemoval<removed.size()) {
                int firstEntry=nextEntry,firstRemoval=nextRemoval;
                int bytes=64;
                while (nextRemoval<removed.size()) {
                    int cost=utfBudget(removed.get(nextRemoval));
                    if (bytes+cost>CHUNK_BUDGET) break;
                    bytes+=cost;
                    nextRemoval++;
                }
                while (nextEntry<entries.size()) {
                    int cost=rowBudget(entries.get(nextEntry));
                    if (bytes+cost>CHUNK_BUDGET) break;
                    bytes+=cost;
                    nextEntry++;
                }
                boolean finalPart=nextEntry==entries.size() && nextRemoval==removed.size();
                if (batches.isEmpty() && finalPart) return List.of(this);
                batches.add(new StatePacket(entityId,enabled,equipped,nightVision,entries.subList(firstEntry,nextEntry),
                    revision,serverTick,sequence,full,removed.subList(firstRemoval,nextRemoval),batches.size(),finalPart));
            }
            return batches;
        }
        private static int utfBudget(String value) { return 5+3*value.length(); }
        private static int rowBudget(WheelEntry row) {
            int budget=128+utfBudget(row.key())+utfBudget(row.translationKey());
            var info=row.analysis();
            if (info.present()) {
                budget+=64+utfBudget(info.kind())+utfBudget(info.reason())+utfBudget(info.originMod())+utfBudget(info.originWithout());
                if (!info.insight().equals(CombatKnowledge.Summary.EMPTY)) budget+=5+3*4096;
            }
            return budget;
        }
        void encode(FriendlyByteBuf b) {
            b.writeVarInt(entityId);
            b.writeByte((enabled ? 1 : 0) | (equipped ? 2 : 0) | (nightVision ? 4 : 0) | (full ? 8 : 0) | (last ? 16 : 0));
            b.writeVarLong(revision); b.writeVarLong(serverTick); b.writeVarLong(sequence); b.writeVarInt(chunk);
            b.writeVarInt(removed.size());
            for (String key:removed) b.writeUtf(key,256);
            b.writeVarInt(entries.size());
            for (WheelEntry p:entries) {
                b.writeUtf(p.key(),256); b.writeUtf(p.translationKey(),256); b.writeBoolean(p.enabled()); b.writeBoolean(p.boss());
                b.writeVarInt(p.stage()); b.writeDouble(p.work()); b.writeVarInt(p.hits()); b.writeBoolean(p.running()); b.writeBoolean(p.progressing());
                b.writeUtf(p.profile().name(),32);
                writeTimings(b,p.timings());
                b.writeVarInt(p.hitAccelerationPercent());
                for(int stage=1;stage<=4;stage++)b.writeVarInt(p.protections().percent(stage));
                b.writeBoolean(p.existenceEnabled());b.writeBoolean(p.oneHitKillEnabled());
                writeAnalysis(b,p.analysis());
                b.writeUtf(p.analyzerProfile()==null?"":p.analyzerProfile().name(),32);b.writeBoolean(p.fixable());
                b.writeVarInt(p.experiencePercent());
            }
        }
        static StatePacket decode(FriendlyByteBuf b) {
            int id=b.readVarInt(),flags=b.readUnsignedByte();
            long revision=b.readVarLong(),serverTick=b.readVarLong(),sequence=b.readVarLong();
            int chunk=b.readVarInt(),removalCount=b.readVarInt();
            if (chunk<0 || sequence<=0 || removalCount<0 || removalCount>b.readableBytes())
                throw new IllegalArgumentException("Invalid wheel update header");
            List<String> removed=new ArrayList<>();
            for (int i=0;i<removalCount;i++) removed.add(b.readUtf(256));
            int size=b.readVarInt();
            if (size<0 || size>b.readableBytes()) throw new IllegalArgumentException("Invalid category count");
            List<WheelEntry> entries=new ArrayList<>();
            for (int i=0;i<size;i++) entries.add(new WheelEntry(b.readUtf(256),b.readUtf(256),b.readBoolean(),b.readBoolean(),
                Math.max(0,Math.min(5,b.readVarInt())),b.readDouble(),Math.max(0,Math.min(AdaptationState.MAX_BONUS_HITS,b.readVarInt())),b.readBoolean(),b.readBoolean(),readProfile(b),readTimings(b),b.readVarInt(),new StageProtections(b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt()),b.readBoolean(),b.readBoolean(),readAnalysis(b)).withCategory(readOptionalProfile(b),b.readBoolean()).withExperience(b.readVarInt()));
            return new StatePacket(id,(flags&1)!=0,(flags&2)!=0,(flags&4)!=0,List.copyOf(entries),revision,serverTick,
                sequence,(flags&8)!=0,List.copyOf(removed),chunk,(flags&16)!=0);
        }
        void handle(Supplier<NetworkEvent.Context> ctx) {
            DistExecutor.unsafeRunWhenOn(Dist.CLIENT,() -> () -> ClientReceiver.accept(this));
            ctx.get().setPacketHandled(true);
        }
    }

    private record CategoryFixPacket(String key,String profile) {
        void encode(FriendlyByteBuf b) { b.writeUtf(key,256); b.writeUtf(profile,32); }
        static CategoryFixPacket decode(FriendlyByteBuf b) { return new CategoryFixPacket(b.readUtf(256),b.readUtf(32)); }
        void handle(Supplier<NetworkEvent.Context> ctx) {
            ServerPlayer player=ctx.get().getSender();
            try { if(player!=null) fixCategory(player,key,profile.isEmpty()?null:AdaptationProfile.valueOf(profile)); }
            catch(IllegalArgumentException unknown) { } // a newer client's category means nothing here
            ctx.get().setPacketHandled(true);
        }
    }
    private enum ToggleAction {
        DISABLE, ENABLE, FLIP;

        boolean apply(boolean current) {
            return this == FLIP ? !current : this == ENABLE;
        }
    }

    private record TogglePacket(String key,ToggleAction action) {
        void encode(FriendlyByteBuf b) { b.writeUtf(key,256); b.writeEnum(action); }
        static TogglePacket decode(FriendlyByteBuf b) { return new TogglePacket(b.readUtf(256),b.readEnum(ToggleAction.class)); }
        void handle(Supplier<NetworkEvent.Context> ctx) {
            ServerPlayer player=ctx.get().getSender();
            if (player!=null) {
                // Only the sender's own existing categories can be changed. No progression comes from clients.
                var state = AdaptationEvents.state(player);
                if (key.isEmpty()) {
                    boolean enabled = action.apply(state.enabled());
                    if (!enabled) AdaptationEvents.discardQueuedDamage(player);
                    state.setEnabled(enabled);
                } else if (key.equals("@nightvision")) {
                    if (state.nightVisionUnlocked()) state.setNightVisionEnabled(action.apply(state.nightVisionEnabled()));
                } else {
                    boolean enabled = action.apply(state.categoryEnabled(key));
                    state.setCategoryEnabled(key,enabled);
                    if (!enabled) AdaptationEvents.discardQueuedDamage(player,key);
                }
                AdaptationEvents.saveAndSync(player);
            }
            ctx.get().setPacketHandled(true);
        }
    }
    private record OpenPacket() {
        void handle(Supplier<NetworkEvent.Context> ctx) {
            DistExecutor.unsafeRunWhenOn(Dist.CLIENT,() -> ClientReceiver::open);
            ctx.get().setPacketHandled(true);
        }
    }
    private static AdaptationProfile readProfile(FriendlyByteBuf b) {
        try { return AdaptationProfile.valueOf(b.readUtf(32)); }
        catch(IllegalArgumentException ex) { return AdaptationProfile.ENVIRONMENT; }
    }
    private static AdaptationProfile readOptionalProfile(FriendlyByteBuf b) {
        String name=b.readUtf(32);
        try { return name.isEmpty()?null:AdaptationProfile.valueOf(name); }
        catch(IllegalArgumentException ex) { return AdaptationProfile.ENVIRONMENT; }
    }
    /** The menu is opening (every way of opening it sends this). The advancement is cosmetic, so a client may report it. */
    public static void catalogueRequested(ServerPlayer player) {
        WheelAdvancements.award(player,WheelAdvancements.MENU);
        syncCatalogue(player,true);
    }
    private record CatalogueRequest() {
        void handle(Supplier<NetworkEvent.Context> ctx) {
            var player=ctx.get().getSender();
            if(player!=null) catalogueRequested(player);
            ctx.get().setPacketHandled(true);
        }
    }
    private record CataloguePacket(long batch,int index,int count,List<CatalogueEntry> entries) {
        void encode(FriendlyByteBuf b) {
            b.writeLong(batch);b.writeVarInt(index);b.writeVarInt(count);b.writeVarInt(entries.size());
            for(var e:entries) {
                b.writeUtf(e.key(),256);b.writeUtf(e.translationKey(),256);b.writeUtf(e.fallbackName(),512);b.writeUtf(e.profile().name(),32);
                writeTimings(b,e.timings());
                for (int stage=1; stage<=4; stage++) b.writeVarInt(e.protections().percent(stage));
            }
        }
        static CataloguePacket decode(FriendlyByteBuf b) {
            long batch=b.readLong();int index=b.readVarInt(),count=b.readVarInt(),size=b.readVarInt();
            if(count<1 || count>512 || index<0 || index>=count || size<0 || size>256)
                throw new IllegalArgumentException("Invalid catalogue chunk");
            List<CatalogueEntry> entries=new ArrayList<>();
            for(int i=0;i<size;i++) entries.add(new CatalogueEntry(b.readUtf(256),b.readUtf(256),b.readUtf(512),readProfile(b),readTimings(b),
                new StageProtections(b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt())));
            return new CataloguePacket(batch,index,count,List.copyOf(entries));
        }
        void handle(Supplier<NetworkEvent.Context> ctx) {
            DistExecutor.unsafeRunWhenOn(Dist.CLIENT,() -> () -> ClientReceiver.catalogue(this));
            ctx.get().setPacketHandled(true);
        }
    }
    private static void writeTimings(FriendlyByteBuf b,StageDurations timings) {for(int stage=0;stage<5;stage++)b.writeVarInt(timings.ticks(stage));}
    private static StageDurations readTimings(FriendlyByteBuf b) {return new StageDurations(b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt());}
    private static void writeAnalysis(FriendlyByteBuf b,AnalysisInfo info) {
        b.writeBoolean(info.present());
        if(!info.present())return;
        b.writeUtf(info.kind(),16);b.writeVarInt(info.confidence());b.writeUtf(info.reason(),128);
        b.writeVarInt(info.observations());writeTimings(b,info.recommendedTimings());
        boolean detailed=!info.insight().equals(ru.pasha.adaptationwheel.core.CombatKnowledge.Summary.EMPTY);
        b.writeBoolean(detailed);if(detailed)b.writeUtf(ANALYSIS_JSON.toJson(info.insight()),4096);
        b.writeUtf(info.originMod(),64);b.writeUtf(info.originWithout(),32);
    }
    private static AnalysisInfo readAnalysis(FriendlyByteBuf b) {
        if(!b.readBoolean())return AnalysisInfo.NONE;
        String kind=b.readUtf(16);int confidence=b.readVarInt();String reason=b.readUtf(128);int count=b.readVarInt();StageDurations timings=readTimings(b);
        var insight=b.readBoolean()?ANALYSIS_JSON.fromJson(b.readUtf(4096),ru.pasha.adaptationwheel.core.CombatKnowledge.Summary.class):ru.pasha.adaptationwheel.core.CombatKnowledge.Summary.EMPTY;
        return new AnalysisInfo(kind,confidence,reason,count,timings,insight,b.readUtf(64),b.readUtf(32));
    }
    public static void parryProjectile(net.minecraft.world.entity.projectile.Projectile shot) {
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY.with(() -> shot),new ParryPacket(shot.getId(),
                shot.getOwner()==null?-1:shot.getOwner().getId(),shot.position(),shot.getDeltaMovement()));
    }
    public static void guardHit(ServerPlayer wearer, GuardHit hit) {
        if (wearer.connection != null)
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> wearer), hit);
    }

    public static void guardPulse(ServerPlayer wearer, float dx, float dz) {
        WheelSkin look = skin(wearer);
        if (wearer.connection == null || (look != WheelSkin.INFINITE_VOID && look != WheelSkin.MALEVOLENT_SHRINE)) return;
        long now = wearer.serverLevel().getGameTime();
        Long last = LAST_GUARD_PULSE.get(wearer);
        if (last != null && now >= last && now - last < GUARD_PULSE_INTERVAL) return;
        LAST_GUARD_PULSE.put(wearer, now);
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> wearer), new GuardPulse(wearer.getId(), dx, dz));
    }

    private record GuardPulse(int id, float dx, float dz) {
        void encode(FriendlyByteBuf buf) { buf.writeVarInt(id); buf.writeFloat(dx); buf.writeFloat(dz); }
        static GuardPulse decode(FriendlyByteBuf buf) { return new GuardPulse(buf.readVarInt(), buf.readFloat(), buf.readFloat()); }
        void handle(Supplier<NetworkEvent.Context> ctx) {
            DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientReceiver.guardPulse(this));
            ctx.get().setPacketHandled(true);
        }
    }
    private record ParryPacket(int id,int owner,net.minecraft.world.phys.Vec3 point,net.minecraft.world.phys.Vec3 velocity) {
        void encode(FriendlyByteBuf b){b.writeVarInt(id);b.writeInt(owner);b.writeDouble(point.x);b.writeDouble(point.y);b.writeDouble(point.z);b.writeDouble(velocity.x);b.writeDouble(velocity.y);b.writeDouble(velocity.z);}
        static ParryPacket decode(FriendlyByteBuf b){return new ParryPacket(b.readVarInt(),b.readInt(),new net.minecraft.world.phys.Vec3(b.readDouble(),b.readDouble(),b.readDouble()),new net.minecraft.world.phys.Vec3(b.readDouble(),b.readDouble(),b.readDouble()));}
        void handle(Supplier<NetworkEvent.Context> ctx){DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->ClientReceiver.parry(this));ctx.get().setPacketHandled(true);}
    }
    private static final class ClientReceiver {
        static void guardHit(GuardHit hit) { AdaptationScreen.guardHit(hit); }
        static void guardPulse(GuardPulse pulse) { ru.pasha.adaptationwheel.client.GuardPulseVisual.receive(pulse.id(), pulse.dx(), pulse.dz()); }
        static void parry(ParryPacket p){ru.pasha.adaptationwheel.client.ClientProjectileParry.accept(p.id,p.owner,p.point,p.velocity);}
        static void accept(StatePacket p) {
            boolean accepted=ClientWheelState.acceptOwnerChunk(p.entityId,p.enabled,p.equipped,p.nightVision,p.entries,p.removed,
                p.revision,p.serverTick,p.sequence,p.full,p.chunk,p.last);
            if (!accepted && ClientWheelState.reserveOwnerResync()) CHANNEL.sendToServer(new OwnerResync());
        }
        static void visual(VisualPacket p) {
            ClientWheelState.acceptVisual(p.entityId,p.enabled,p.equipped,p.existence,p.revision,p.serverTick);
        }
        static void open() { AdaptationScreen.open(); }
        static void catalogue(CataloguePacket p) { ClientWheelState.acceptCatalogue(p.batch,p.index,p.count,p.entries); }
        static void skin(SkinPacket p) { ru.pasha.adaptationwheel.client.WheelSkinClient.accept(p.entityId,p.id); }
        static void voidText(VoidTextPacket p) { ru.pasha.adaptationwheel.client.ClientVoidText.accept(p.ticks,p.read); }
    }
}
