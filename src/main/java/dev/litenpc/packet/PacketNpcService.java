package dev.litenpc.packet;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.manager.player.PlayerManager;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.protocol.attribute.Attributes;
import com.github.retrooper.packetevents.protocol.component.builtin.item.ItemSwingAnimation;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.Equipment;
import com.github.retrooper.packetevents.protocol.player.GameMode;
import com.github.retrooper.packetevents.protocol.player.InteractionHand;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityAnimation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityEquipment;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityHeadLook;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRelativeMoveAndRotation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityTeleport;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerHurtAnimation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoRemove;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoUpdate;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetPassengers;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSwingAnimation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerTeams;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateAttributes;
import dev.litenpc.manager.NpcManager;
import dev.litenpc.model.LiteNpc;
import dev.litenpc.model.NpcAnimation;
import dev.litenpc.model.NpcData;
import dev.litenpc.model.NpcPose;
import dev.litenpc.spatial.SpatialChunkIndex;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Handles zero-entity packet spawning, despawning, TEXT_DISPLAY holograms,
 * and async Look-Close rotation updates via PacketEvents.
 */
public final class PacketNpcService {

    private static final String HIDDEN_TEAM_NAME = "litenpc_hide";
    private static final double PLAYER_BASE_HEIGHT = 1.80;
    private static final double PLAYER_EYE_HEIGHT = 1.62;
    private static final double HOLOGRAM_GAP = 0.25;

    private final Plugin plugin;
    private final NpcManager npcManager;
    private final MetadataResolver metadataResolver;
    private final AnimationIdResolver animationIdResolver;
    private final Set<String> warnedAnimationErrors = ConcurrentHashMap.newKeySet();

    // Per-player visible NPC entity IDs (strictly cleaned up on PlayerQuitEvent)
    private final ConcurrentHashMap<UUID, Set<Integer>> visibleNpcs = new ConcurrentHashMap<>();
    // Per-player NPC entity IDs that currently have a spawned TEXT_DISPLAY hologram
    private final ConcurrentHashMap<UUID, Set<Integer>> visibleHolograms = new ConcurrentHashMap<>();
    // Per-player NPC entity IDs that currently have a spawned virtual seat
    private final ConcurrentHashMap<UUID, Set<Integer>> visibleSeats = new ConcurrentHashMap<>();
    // Per-player last sent packed (yawByte << 8 | pitchByte) per NPC entity ID
    private final ConcurrentHashMap<UUID, ConcurrentHashMap<Integer, Integer>> lastHeadAngles = new ConcurrentHashMap<>();
    // Tracks players that have received the hidden-nametag scoreboard team packet
    private final Set<UUID> initializedTeams = ConcurrentHashMap.newKeySet();

    private final ThreadLocal<Location> scratchLocation = ThreadLocal.withInitial(() -> new Location(null, 0, 0, 0));
    private final ThreadLocal<HashSet<Integer>> scratchSeenIds = ThreadLocal.withInitial(HashSet::new);
    private final ThreadLocal<HashSet<LiteNpc>> scratchDueLoopAnims = ThreadLocal.withInitial(HashSet::new);
    private final AtomicLong schedulerTicks = new AtomicLong(0L);

    private volatile double renderDistanceSq;
    private volatile int chunkRadius;
    private volatile double defaultLookDistance;
    private volatile long tabRemoveDelayTicks;
    private volatile long updateIntervalTicks;

    private BukkitTask visibilityTask;

    public PacketNpcService(
            @NotNull Plugin plugin,
            @NotNull NpcManager npcManager,
            @NotNull MetadataResolver metadataResolver,
            @NotNull AnimationIdResolver animationIdResolver,
            double renderDistance,
            double defaultLookDistance,
            long updateIntervalTicks,
            long tabRemoveDelayTicks
    ) {
        this.plugin = plugin;
        this.npcManager = npcManager;
        this.metadataResolver = metadataResolver;
        this.animationIdResolver = animationIdResolver;
        configure(renderDistance, defaultLookDistance, updateIntervalTicks, tabRemoveDelayTicks);
    }

    public void configure(double renderDistance, double defaultLookDistance, long updateIntervalTicks, long tabRemoveDelayTicks) {
        double rd = Math.max(8.0, renderDistance);
        this.renderDistanceSq = rd * rd;
        this.chunkRadius = (int) Math.ceil(rd / 16.0);
        this.defaultLookDistance = Math.max(1.0, defaultLookDistance);
        this.updateIntervalTicks = Math.max(1L, updateIntervalTicks);
        this.tabRemoveDelayTicks = Math.max(10L, tabRemoveDelayTicks);
    }

    public void start() {
        stop();
        visibilityTask = Bukkit.getScheduler().runTaskTimerAsynchronously(
                plugin,
                this::tickVisibilityAndLookClose,
                updateIntervalTicks,
                updateIntervalTicks
        );
    }

    public void stop() {
        if (visibilityTask != null) {
            visibilityTask.cancel();
            visibilityTask = null;
        }
    }

    /**
     * Despawns all visible packet NPCs for all online players and clears per-player state.
     */
    public void despawnAllForAllPlayers() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            despawnAllForPlayer(player);
        }
        visibleNpcs.clear();
        visibleHolograms.clear();
        visibleSeats.clear();
        lastHeadAngles.clear();
        initializedTeams.clear();
    }

    /**
     * Immediate cleanup on PlayerQuitEvent to guarantee zero memory leaks.
     */
    public void handlePlayerQuit(@NotNull UUID playerUuid) {
        visibleNpcs.remove(playerUuid);
        visibleHolograms.remove(playerUuid);
        visibleSeats.remove(playerUuid);
        lastHeadAngles.remove(playerUuid);
        initializedTeams.remove(playerUuid);
    }

    public void despawnAllForPlayer(@NotNull Player player) {
        UUID uuid = player.getUniqueId();
        Set<Integer> visible = visibleNpcs.remove(uuid);
        visibleHolograms.remove(uuid);
        Set<Integer> seats = visibleSeats.remove(uuid);
        lastHeadAngles.remove(uuid);
        if (initializedTeams.remove(uuid)) {
            sendPacket(player, new WrapperPlayServerTeams(
                    HIDDEN_TEAM_NAME,
                    WrapperPlayServerTeams.TeamMode.REMOVE,
                    (WrapperPlayServerTeams.ScoreBoardTeamInfo) null
            ));
        }

        if (visible == null || visible.isEmpty()) {
            return;
        }
        List<Integer> destroyIds = new ArrayList<>(visible.size() * 3);
        for (Integer npcEntityId : visible) {
            destroyIds.add(npcEntityId);
            LiteNpc npc = npcManager.getByEntityId(npcEntityId);
            if (npc != null) {
                destroyIds.add(npc.hologramEntityId());
                if (seats != null && seats.contains(npcEntityId)) {
                    sendPacket(player, new WrapperPlayServerSetPassengers(npc.seatEntityId(), new int[0]));
                    destroyIds.add(npc.seatEntityId());
                }
            }
        }
        sendPacket(player, new WrapperPlayServerDestroyEntities(toIntArray(destroyIds)));
    }

    private void tickVisibilityAndLookClose() {
        if (npcManager.count() == 0 && visibleNpcs.isEmpty()) {
            return;
        }

        long nowTick = schedulerTicks.addAndGet(updateIntervalTicks);
        SpatialChunkIndex index = npcManager.spatialIndex();
        Location loc = scratchLocation.get();
        HashSet<Integer> seenInRange = scratchSeenIds.get();
        HashSet<LiteNpc> dueLoopAnims = scratchDueLoopAnims.get();
        dueLoopAnims.clear();

        for (Player player : Bukkit.getOnlinePlayers()) {
            if (!player.isOnline()) {
                continue;
            }
            World world;
            try {
                player.getLocation(loc);
                world = loc.getWorld();
            } catch (Exception ignored) {
                continue;
            }
            if (world == null) {
                continue;
            }

            UUID playerUuid = player.getUniqueId();
            String worldName = world.getName();
            double px = loc.getX();
            double py = loc.getY();
            double pz = loc.getZ();

            int pChunkX = ((int) Math.floor(px)) >> 4;
            int pChunkZ = ((int) Math.floor(pz)) >> 4;

            Set<Integer> playerVisible = visibleNpcs.computeIfAbsent(playerUuid, ignored -> ConcurrentHashMap.newKeySet());
            seenInRange.clear();

            for (int dx = -chunkRadius; dx <= chunkRadius; dx++) {
                for (int dz = -chunkRadius; dz <= chunkRadius; dz++) {
                    List<LiteNpc> bucket = index.getChunkNpcs(worldName, pChunkX + dx, pChunkZ + dz);
                    if (bucket.isEmpty()) {
                        continue;
                    }

                    for (LiteNpc npc : bucket) {
                        NpcData data = npc.data();
                        if (!data.world().equals(worldName)) {
                            continue;
                        }
                        double distSq = distanceSq(px, py, pz, data.x(), data.y(), data.z());
                        if (distSq > renderDistanceSq) {
                            continue;
                        }

                        int entityId = npc.entityId();
                        seenInRange.add(entityId);

                        if (playerVisible.add(entityId)) {
                            spawnNpcFor(player, npc);
                        } else {
                            if (data.lookClose()) {
                                double lookDist = data.lookDistance() > 0 ? data.lookDistance() : defaultLookDistance;
                                if (distSq <= lookDist * lookDist) {
                                    updateLookClose(player, npc, px, py, pz);
                                }
                            }
                            if (data.loopAnimation() != NpcAnimation.NONE && nowTick >= npc.nextLoopAnimTick()) {
                                dueLoopAnims.add(npc);
                                playAnimation(npc, data.loopAnimation(), player);
                            }
                        }
                    }
                }
            }

            // Despawn any previously visible NPCs that moved out of range, changed world, or were deleted
            if (!playerVisible.isEmpty()) {
                List<Integer> toDestroy = null;
                for (Integer existingId : playerVisible) {
                    if (!seenInRange.contains(existingId)) {
                        if (toDestroy == null) {
                            toDestroy = new ArrayList<>(4);
                        }
                        toDestroy.add(existingId);
                    }
                }
                if (toDestroy != null) {
                    for (Integer npcId : toDestroy) {
                        playerVisible.remove(npcId);
                        LiteNpc npc = npcManager.getByEntityId(npcId);
                        if (npc != null) {
                            despawnNpcFor(player, npc);
                        } else {
                            // NPC was already removed from manager; still destroy its synthetic ID
                            sendPacket(player, new WrapperPlayServerDestroyEntities(npcId));
                            Set<Integer> holos = visibleHolograms.get(playerUuid);
                            if (holos != null) {
                                holos.remove(npcId);
                            }
                            Set<Integer> seats = visibleSeats.get(playerUuid);
                            if (seats != null) {
                                seats.remove(npcId);
                            }
                        }
                        ConcurrentHashMap<Integer, Integer> angles = lastHeadAngles.get(playerUuid);
                        if (angles != null) {
                            angles.remove(npcId);
                        }
                    }
                }
            }
        }

        if (!dueLoopAnims.isEmpty()) {
            for (LiteNpc npc : dueLoopAnims) {
                npc.setNextLoopAnimTick(nowTick + npc.data().loopIntervalTicks());
            }
            dueLoopAnims.clear();
        }
    }

    private void spawnNpcFor(@NotNull Player player, @NotNull LiteNpc npc) {
        if (!player.isOnline()) {
            return;
        }
        NpcData data = npc.data();
        ensureHiddenTeam(player);

        // 1. PLAYER_INFO_UPDATE (ADD_PLAYER, listed = false)
        WrapperPlayServerPlayerInfoUpdate.PlayerInfo info = new WrapperPlayServerPlayerInfoUpdate.PlayerInfo(
                npc.cachedProfile(),
                false,
                0,
                GameMode.SURVIVAL,
                null,
                null
        );
        sendPacket(player, new WrapperPlayServerPlayerInfoUpdate(
                WrapperPlayServerPlayerInfoUpdate.Action.ADD_PLAYER,
                info
        ));

        // 2. SPAWN_ENTITY (Player)
        sendPacket(player, new WrapperPlayServerSpawnEntity(
                npc.entityId(),
                Optional.of(npc.uuid()),
                EntityTypes.PLAYER,
                new Vector3d(data.x(), data.y(), data.z()),
                data.pitch(),
                data.yaw(),
                data.yaw(),
                0,
                Optional.empty()
        ));

        // 3. ENTITY_METADATA (skin layers 0x7F + glowing flag)
        sendPacket(player, buildPlayerMetadataPacket(npc));

        // 4. Scale attribute if non-default
        if (Math.abs(data.scale() - 1.0) > 0.001) {
            sendPacket(player, new WrapperPlayServerUpdateAttributes(
                    npc.entityId(),
                    List.of(new WrapperPlayServerUpdateAttributes.Property(
                            Attributes.SCALE,
                            data.scale(),
                            List.of()
                    ))
            ));
        }

        // 5. ENTITY_EQUIPMENT
        List<Equipment> equip = npc.cachedEquipment();
        if (!equip.isEmpty()) {
            sendPacket(player, new WrapperPlayServerEntityEquipment(npc.entityId(), equip));
        }

        // 6. Add NPC profile name to hidden-nametag team
        sendPacket(player, new WrapperPlayServerTeams(
                HIDDEN_TEAM_NAME,
                WrapperPlayServerTeams.TeamMode.ADD_ENTITIES,
                (WrapperPlayServerTeams.ScoreBoardTeamInfo) null,
                npc.profileName()
        ));

        // 7. Virtual seat for SITTING pose
        if (data.pose() == NpcPose.SITTING) {
            spawnSeatFor(player, npc);
        }

        // 8. TEXT_DISPLAY Hologram Nameplate
        if (npc.hasHologram()) {
            spawnHologramFor(player, npc);
        }

        // Record initial head angle
        lastHeadAngles
                .computeIfAbsent(player.getUniqueId(), ignored -> new ConcurrentHashMap<>())
                .put(npc.entityId(), packAngles(data.yaw(), data.pitch()));

        // 9. Schedule async PLAYER_INFO_REMOVE after ~2 seconds so client retains skin while hiding from Tab
        UUID targetUuid = player.getUniqueId();
        UUID npcUuid = npc.uuid();
        Bukkit.getScheduler().runTaskLaterAsynchronously(plugin, () -> {
            Player online = Bukkit.getPlayer(targetUuid);
            if (online != null && online.isOnline()) {
                sendPacket(online, new WrapperPlayServerPlayerInfoRemove(npcUuid));
            }
        }, tabRemoveDelayTicks);
    }

    private void despawnNpcFor(@NotNull Player player, @NotNull LiteNpc npc) {
        UUID playerUuid = player.getUniqueId();
        Set<Integer> holos = visibleHolograms.get(playerUuid);
        boolean hadHolo = holos != null && holos.remove(npc.entityId());

        Set<Integer> seats = visibleSeats.get(playerUuid);
        boolean hadSeat = seats != null && seats.remove(npc.entityId());

        if (hadSeat) {
            sendPacket(player, new WrapperPlayServerSetPassengers(npc.seatEntityId(), new int[0]));
        }

        if (hadHolo && hadSeat) {
            sendPacket(player, new WrapperPlayServerDestroyEntities(npc.entityId(), npc.hologramEntityId(), npc.seatEntityId()));
        } else if (hadHolo) {
            sendPacket(player, new WrapperPlayServerDestroyEntities(npc.entityId(), npc.hologramEntityId()));
        } else if (hadSeat) {
            sendPacket(player, new WrapperPlayServerDestroyEntities(npc.entityId(), npc.seatEntityId()));
        } else {
            sendPacket(player, new WrapperPlayServerDestroyEntities(npc.entityId()));
        }
    }

    private void spawnSeatFor(@NotNull Player player, @NotNull LiteNpc npc) {
        NpcData data = npc.data();
        sendPacket(player, new WrapperPlayServerSpawnEntity(
                npc.seatEntityId(),
                Optional.of(npc.seatUuid()),
                EntityTypes.TEXT_DISPLAY,
                new Vector3d(data.x(), data.y() + data.seatYOffset(), data.z()),
                0.0f,
                0.0f,
                0.0f,
                0,
                Optional.empty()
        ));
        sendPacket(player, new WrapperPlayServerSetPassengers(npc.seatEntityId(), new int[]{npc.entityId()}));
        visibleSeats.computeIfAbsent(player.getUniqueId(), ignored -> ConcurrentHashMap.newKeySet())
                .add(npc.entityId());
    }

    private void despawnSeatFor(@NotNull Player player, @NotNull LiteNpc npc) {
        Set<Integer> seats = visibleSeats.get(player.getUniqueId());
        if (seats != null && seats.remove(npc.entityId())) {
            sendPacket(player, new WrapperPlayServerSetPassengers(npc.seatEntityId(), new int[0]));
            sendPacket(player, new WrapperPlayServerDestroyEntities(npc.seatEntityId()));
        }
    }

    private void spawnHologramFor(@NotNull Player player, @NotNull LiteNpc npc) {
        NpcData data = npc.data();
        double holoY = hologramY(data);

        sendPacket(player, new WrapperPlayServerSpawnEntity(
                npc.hologramEntityId(),
                Optional.of(npc.hologramUuid()),
                EntityTypes.TEXT_DISPLAY,
                new Vector3d(data.x(), holoY, data.z()),
                0.0f,
                0.0f,
                0.0f,
                0,
                Optional.empty()
        ));
        sendPacket(player, buildHologramMetadataPacket(npc));
        visibleHolograms.computeIfAbsent(player.getUniqueId(), ignored -> ConcurrentHashMap.newKeySet())
                .add(npc.entityId());
    }

    private void updateLookClose(@NotNull Player player, @NotNull LiteNpc npc, double px, double py, double pz) {
        NpcData data = npc.data();
        double dx = px - data.x();
        double dy = (py + PLAYER_EYE_HEIGHT) - (data.y() + PLAYER_EYE_HEIGHT * data.scale());
        double dz = pz - data.z();

        double horizDist = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float pitch = (float) Math.toDegrees(-Math.atan2(dy, horizDist));

        int packed = packAngles(yaw, pitch);
        ConcurrentHashMap<Integer, Integer> playerAngles = lastHeadAngles.computeIfAbsent(
                player.getUniqueId(), ignored -> new ConcurrentHashMap<>()
        );
        Integer previous = playerAngles.put(npc.entityId(), packed);
        if (previous != null && previous == packed) {
            return;
        }

        sendPacket(player, new WrapperPlayServerEntityHeadLook(npc.entityId(), yaw));
        sendPacket(player, new WrapperPlayServerEntityRelativeMoveAndRotation(
                npc.entityId(), 0.0, 0.0, 0.0, yaw, pitch, true
        ));
    }

    /**
     * Immediately respawns an NPC for all viewers (e.g., after skin, location, or scale change).
     */
    public void respawnForViewers(@NotNull LiteNpc npc) {
        int entityId = npc.entityId();
        for (Player player : Bukkit.getOnlinePlayers()) {
            Set<Integer> visible = visibleNpcs.get(player.getUniqueId());
            if (visible != null && visible.contains(entityId)) {
                despawnNpcFor(player, npc);
                spawnNpcFor(player, npc);
            }
        }
    }

    /**
     * Immediately updates the hologram nameplate for all viewers of this NPC.
     */
    public void refreshHologramForViewers(@NotNull LiteNpc npc) {
        int entityId = npc.entityId();
        for (Player player : Bukkit.getOnlinePlayers()) {
            UUID playerUuid = player.getUniqueId();
            Set<Integer> visible = visibleNpcs.get(playerUuid);
            if (visible == null || !visible.contains(entityId)) {
                continue;
            }
            Set<Integer> holos = visibleHolograms.computeIfAbsent(playerUuid, ignored -> ConcurrentHashMap.newKeySet());
            boolean currentlySpawned = holos.contains(entityId);

            if (npc.hasHologram()) {
                if (currentlySpawned) {
                    sendPacket(player, buildHologramMetadataPacket(npc));
                } else {
                    spawnHologramFor(player, npc);
                }
            } else if (currentlySpawned) {
                holos.remove(entityId);
                sendPacket(player, new WrapperPlayServerDestroyEntities(npc.hologramEntityId()));
            }
        }
    }

    /**
     * Immediately pushes equipment changes to all viewers of this NPC.
     */
    public void refreshEquipmentForViewers(@NotNull LiteNpc npc) {
        int entityId = npc.entityId();
        List<Equipment> equipment = npc.cachedEquipment();
        if (equipment.isEmpty()) {
            // Send empty AIR slots to clear equipment visually if needed
            respawnForViewers(npc);
            return;
        }
        WrapperPlayServerEntityEquipment packet = new WrapperPlayServerEntityEquipment(entityId, equipment);
        for (Player player : Bukkit.getOnlinePlayers()) {
            Set<Integer> visible = visibleNpcs.get(player.getUniqueId());
            if (visible != null && visible.contains(entityId)) {
                sendPacket(player, packet);
            }
        }
    }

    /**
     * Immediately updates pose metadata, virtual seat mount, and hologram height for all viewers.
     */
    public void refreshPoseForViewers(@NotNull LiteNpc npc) {
        int entityId = npc.entityId();
        NpcData data = npc.data();
        WrapperPlayServerEntityMetadata metadataPacket = buildPlayerMetadataPacket(npc);

        for (Player player : Bukkit.getOnlinePlayers()) {
            UUID playerUuid = player.getUniqueId();
            Set<Integer> visible = visibleNpcs.get(playerUuid);
            if (visible == null || !visible.contains(entityId)) {
                continue;
            }

            sendPacket(player, metadataPacket);

            if (data.pose() == NpcPose.SITTING) {
                Set<Integer> seats = visibleSeats.get(playerUuid);
                if (seats != null && seats.contains(entityId)) {
                    sendPacket(player, new WrapperPlayServerEntityTeleport(
                            npc.seatEntityId(),
                            new Vector3d(data.x(), data.y() + data.seatYOffset(), data.z()),
                            0.0f,
                            0.0f,
                            false
                    ));
                    sendPacket(player, new WrapperPlayServerSetPassengers(npc.seatEntityId(), new int[]{entityId}));
                } else {
                    spawnSeatFor(player, npc);
                }
            } else {
                Set<Integer> seats = visibleSeats.get(playerUuid);
                if (seats != null && seats.contains(entityId)) {
                    despawnSeatFor(player, npc);
                    sendPacket(player, new WrapperPlayServerEntityTeleport(
                            entityId,
                            new Vector3d(data.x(), data.y(), data.z()),
                            data.yaw(),
                            data.pitch(),
                            true
                    ));
                }
            }

            if (npc.hasHologram()) {
                Set<Integer> holos = visibleHolograms.get(playerUuid);
                if (holos != null && holos.contains(entityId)) {
                    sendPacket(player, new WrapperPlayServerEntityTeleport(
                            npc.hologramEntityId(),
                            new Vector3d(data.x(), hologramY(data), data.z()),
                            0.0f,
                            0.0f,
                            false
                    ));
                }
            }
        }
    }

    /**
     * Plays a packet-based animation for a specific collection of viewers.
     */
    public void playAnimation(@NotNull LiteNpc npc, @NotNull NpcAnimation anim, @NotNull Collection<Player> viewers) {
        if (anim == NpcAnimation.NONE || viewers.isEmpty()) {
            return;
        }
        for (Player viewer : viewers) {
            playAnimation(npc, anim, viewer);
        }
    }

    /**
     * Plays a packet-based animation for a single viewer, safely handling Paper 26.3+ SwingAnimation
     * and falling back to raw ENTITY_ANIMATION packet encoding if an enum ID mapping is absent.
     */
    public void playAnimation(@NotNull LiteNpc npc, @NotNull NpcAnimation anim, @NotNull Player viewer) {
        if (anim == NpcAnimation.NONE || !viewer.isOnline()) {
            return;
        }
        ServerVersion serverVersion = null;
        ClientVersion clientVersion = null;
        try {
            var api = PacketEvents.getAPI();
            serverVersion = api.getServerManager().getVersion();
            clientVersion = api.getPlayerManager().getClientVersion(viewer);
            if (clientVersion == null) {
                clientVersion = ClientVersion.V_1_21_4;
            }
            PacketWrapper<?> packet = buildAnimationPacket(
                    npc.entityId(), anim, animationIdResolver, serverVersion, clientVersion
            );
            if (packet != null) {
                sendPacket(viewer, packet);
            }
        } catch (Throwable t) {
            warnAnimationFailureOnce(anim, serverVersion, clientVersion, t);
        }
    }

    /**
     * Broadcasts a one-shot animation to all players currently viewing this NPC.
     */
    public void playAnimationForViewers(@NotNull LiteNpc npc, @NotNull NpcAnimation anim) {
        if (anim == NpcAnimation.NONE) {
            return;
        }
        int entityId = npc.entityId();
        List<Player> viewers = new ArrayList<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            Set<Integer> visible = visibleNpcs.get(player.getUniqueId());
            if (visible != null && visible.contains(entityId)) {
                viewers.add(player);
            }
        }
        playAnimation(npc, anim, viewers);
    }

    public enum AnimationRouteKind {
        NONE,
        SWING_MAIN_DEDICATED,
        SWING_OFF_DEDICATED,
        WRAPPER_ENTITY_ANIMATION,
        RAW_ENTITY_ANIMATION,
        HURT
    }

    public record AnimationRoute(
            AnimationRouteKind kind,
            WrapperPlayServerEntityAnimation.EntityAnimationType peType,
            int rawActionId
    ) {
    }

    public static AnimationRoute selectAnimationRoute(
            NpcAnimation anim,
            AnimationIdResolver resolver,
            ServerVersion serverVersion,
            ClientVersion clientVersion
    ) {
        return switch (anim) {
            case NONE -> new AnimationRoute(AnimationRouteKind.NONE, null, -1);
            case HURT -> new AnimationRoute(AnimationRouteKind.HURT, null, -1);
            case SWING_MAIN_HAND -> selectSwingRoute(
                    AnimationRouteKind.SWING_MAIN_DEDICATED,
                    WrapperPlayServerEntityAnimation.EntityAnimationType.SWING_MAIN_ARM,
                    resolver,
                    resolver.swingMainHandId(),
                    serverVersion,
                    clientVersion
            );
            case SWING_OFF_HAND -> selectSwingRoute(
                    AnimationRouteKind.SWING_OFF_DEDICATED,
                    WrapperPlayServerEntityAnimation.EntityAnimationType.SWING_OFF_HAND,
                    resolver,
                    resolver.swingOffHandId(),
                    serverVersion,
                    clientVersion
            );
            case CRIT -> selectEntityAnimationRoute(
                    WrapperPlayServerEntityAnimation.EntityAnimationType.CRITICAL_HIT,
                    resolver.criticalHitId(),
                    serverVersion
            );
            case MAGIC_CRIT -> selectEntityAnimationRoute(
                    WrapperPlayServerEntityAnimation.EntityAnimationType.MAGIC_CRITICAL_HIT,
                    resolver.magicCriticalHitId(),
                    serverVersion
            );
        };
    }

    private static AnimationRoute selectSwingRoute(
            AnimationRouteKind dedicatedKind,
            WrapperPlayServerEntityAnimation.EntityAnimationType legacyType,
            AnimationIdResolver resolver,
            int fallbackActionId,
            ServerVersion serverVersion,
            ClientVersion clientVersion
    ) {
        // In Minecraft 26.3+, arm swings moved from ClientboundAnimatePacket to ClientboundSwingPacket (SWING_ANIMATION)
        if (serverVersion != null
                && serverVersion.isNewerThanOrEquals(ServerVersion.V_26_3)
                && clientVersion != null
                && clientVersion.isNewerThanOrEquals(ClientVersion.V_26_3)) {
            return new AnimationRoute(dedicatedKind, null, -1);
        }
        AnimationRoute legacy = selectEntityAnimationRoute(legacyType, fallbackActionId, serverVersion);
        if (legacy.kind() != AnimationRouteKind.NONE) {
            return legacy;
        }
        if (resolver.swingUsesDedicatedPacket()) {
            return new AnimationRoute(dedicatedKind, null, -1);
        }
        return new AnimationRoute(AnimationRouteKind.NONE, null, -1);
    }

    private static AnimationRoute selectEntityAnimationRoute(
            WrapperPlayServerEntityAnimation.EntityAnimationType peType,
            int resolvedActionId,
            ServerVersion serverVersion
    ) {
        if (hasValidAnimationId(peType, serverVersion)) {
            return new AnimationRoute(AnimationRouteKind.WRAPPER_ENTITY_ANIMATION, peType, -1);
        }
        if (resolvedActionId >= 0) {
            return new AnimationRoute(AnimationRouteKind.RAW_ENTITY_ANIMATION, null, resolvedActionId);
        }
        return new AnimationRoute(AnimationRouteKind.NONE, null, -1);
    }

    public static PacketWrapper<?> buildAnimationPacket(
            int entityId,
            NpcAnimation anim,
            AnimationIdResolver resolver,
            ServerVersion serverVersion,
            ClientVersion clientVersion
    ) {
        AnimationRoute route = selectAnimationRoute(anim, resolver, serverVersion, clientVersion);
        return switch (route.kind()) {
            case NONE -> null;
            case HURT -> new WrapperPlayServerHurtAnimation(entityId, 0.0f);
            case SWING_MAIN_DEDICATED -> new WrapperPlayServerSwingAnimation(
                    entityId,
                    InteractionHand.MAIN_HAND,
                    new ItemSwingAnimation(ItemSwingAnimation.Type.WHACK, 6)
            );
            case SWING_OFF_DEDICATED -> new WrapperPlayServerSwingAnimation(
                    entityId,
                    InteractionHand.OFF_HAND,
                    new ItemSwingAnimation(ItemSwingAnimation.Type.WHACK, 6)
            );
            case WRAPPER_ENTITY_ANIMATION -> new WrapperPlayServerEntityAnimation(entityId, route.peType());
            case RAW_ENTITY_ANIMATION -> new RawEntityAnimationPacket(entityId, route.rawActionId());
        };
    }

    private static boolean hasValidAnimationId(
            WrapperPlayServerEntityAnimation.EntityAnimationType type,
            ServerVersion serverVersion
    ) {
        if (serverVersion == null) {
            return false;
        }
        try {
            return type.getId(serverVersion) >= 0;
        } catch (IllegalStateException | IndexOutOfBoundsException ignored) {
            return false;
        }
    }

    private void warnAnimationFailureOnce(
            NpcAnimation anim,
            ServerVersion serverVersion,
            ClientVersion clientVersion,
            Throwable error
    ) {
        String key = anim.name() + ":" + serverVersion + ":" + clientVersion;
        if (warnedAnimationErrors.add(key)) {
            plugin.getLogger().warning("Failed to send NPC animation " + anim.name()
                    + " (server=" + serverVersion + ", client=" + clientVersion + "): "
                    + error.getClass().getSimpleName() + " - " + error.getMessage());
        }
    }

    /**
     * Raw ENTITY_ANIMATION wrapper fallback writing VarInt entityId + Unsigned Byte actionId directly.
     */
    private static final class RawEntityAnimationPacket extends PacketWrapper<RawEntityAnimationPacket> {
        private final int entityId;
        private final int actionId;

        private RawEntityAnimationPacket(int entityId, int actionId) {
            super(PacketType.Play.Server.ENTITY_ANIMATION);
            this.entityId = entityId;
            this.actionId = actionId;
        }

        @Override
        public void write() {
            writeVarInt(entityId);
            writeByte(actionId);
        }
    }

    /**
     * Immediately updates player metadata (glowing, pose, skin layers) for all viewers.
     */
    public void refreshMetadataForViewers(@NotNull LiteNpc npc) {
        int entityId = npc.entityId();
        WrapperPlayServerEntityMetadata packet = buildPlayerMetadataPacket(npc);
        for (Player player : Bukkit.getOnlinePlayers()) {
            Set<Integer> visible = visibleNpcs.get(player.getUniqueId());
            if (visible != null && visible.contains(entityId)) {
                sendPacket(player, packet);
            }
        }
    }

    /**
     * Immediately despawns a removed NPC for all online players.
     */
    public void despawnNpcEverywhere(@NotNull LiteNpc npc) {
        int entityId = npc.entityId();
        for (Player player : Bukkit.getOnlinePlayers()) {
            UUID playerUuid = player.getUniqueId();
            Set<Integer> visible = visibleNpcs.get(playerUuid);
            if (visible != null && visible.remove(entityId)) {
                despawnNpcFor(player, npc);
            }
            ConcurrentHashMap<Integer, Integer> angles = lastHeadAngles.get(playerUuid);
            if (angles != null) {
                angles.remove(entityId);
            }
        }
    }

    private void ensureHiddenTeam(@NotNull Player player) {
        if (!initializedTeams.add(player.getUniqueId())) {
            return;
        }
        WrapperPlayServerTeams.ScoreBoardTeamInfo teamInfo = new WrapperPlayServerTeams.ScoreBoardTeamInfo(
                Component.empty(),
                Component.empty(),
                Component.empty(),
                WrapperPlayServerTeams.NameTagVisibility.NEVER,
                WrapperPlayServerTeams.CollisionRule.NEVER,
                NamedTextColor.WHITE,
                WrapperPlayServerTeams.OptionData.NONE
        );
        sendPacket(player, new WrapperPlayServerTeams(
                HIDDEN_TEAM_NAME,
                WrapperPlayServerTeams.TeamMode.CREATE,
                teamInfo
        ));
    }

    private WrapperPlayServerEntityMetadata buildPlayerMetadataPacket(LiteNpc npc) {
        NpcData data = npc.data();
        byte glowingBit = data.glowing() ? (byte) 0x40 : (byte) 0x00;
        byte flags = (byte) (glowingBit | data.pose().sharedFlagBit());
        List<EntityData<?>> metadata = List.of(
                new EntityData<>(metadataResolver.sharedFlagsIndex(), EntityDataTypes.BYTE, flags),
                new EntityData<>(metadataResolver.poseIndex(), EntityDataTypes.ENTITY_POSE, data.pose().toPacketPose()),
                new EntityData<>(metadataResolver.skinLayersIndex(), EntityDataTypes.BYTE, (byte) 0x7F)
        );
        return new WrapperPlayServerEntityMetadata(npc.entityId(), metadata);
    }

    public static double hologramY(@NotNull NpcData data) {
        double base = (PLAYER_BASE_HEIGHT * data.scale()) + HOLOGRAM_GAP;
        double poseAdjust = switch (data.pose()) {
            case STANDING -> 0.0;
            case SITTING -> data.seatYOffset();
            case CROUCHING -> -0.35 * data.scale();
            case SWIMMING, SLEEPING, GLIDING -> -1.10 * data.scale();
        };
        return data.y() + base + poseAdjust;
    }

    private WrapperPlayServerEntityMetadata buildHologramMetadataPacket(LiteNpc npc) {
        List<EntityData<?>> metadata = List.of(
                new EntityData<>(metadataResolver.displayBillboardIndex(), EntityDataTypes.BYTE, (byte) 3), // Billboard: CENTER
                new EntityData<>(metadataResolver.displayViewRangeIndex(), EntityDataTypes.FLOAT, 1.0f),    // View range
                new EntityData<>(metadataResolver.textDisplayTextIndex(), EntityDataTypes.ADV_COMPONENT, npc.hologramComponent()),
                new EntityData<>(metadataResolver.textDisplayLineWidthIndex(), EntityDataTypes.INT, 200),       // Line width
                new EntityData<>(metadataResolver.textDisplayBackgroundColorIndex(), EntityDataTypes.INT, 0x40000000), // Default translucent background
                new EntityData<>(metadataResolver.textDisplayStyleFlagsIndex(), EntityDataTypes.BYTE, (byte) 0x01) // Drop shadow
        );
        return new WrapperPlayServerEntityMetadata(npc.hologramEntityId(), metadata);
    }

    private static void sendPacket(@NotNull Player player, @NotNull PacketWrapper<?> wrapper) {
        PlayerManager pm = PacketEvents.getAPI().getPlayerManager();
        pm.sendPacket(player, wrapper);
    }

    private static int packAngles(float yaw, float pitch) {
        int y = ((int) Math.floor(yaw * 256.0F / 360.0F)) & 0xFF;
        int p = ((int) Math.floor(pitch * 256.0F / 360.0F)) & 0xFF;
        return (y << 8) | p;
    }

    private static double distanceSq(double x1, double y1, double z1, double x2, double y2, double z2) {
        double dx = x1 - x2;
        double dy = y1 - y2;
        double dz = z1 - z2;
        return dx * dx + dy * dy + dz * dz;
    }

    private static int[] toIntArray(List<Integer> list) {
        int[] arr = new int[list.size()];
        for (int i = 0; i < list.size(); i++) {
            arr[i] = list.get(i);
        }
        return arr;
    }
}
