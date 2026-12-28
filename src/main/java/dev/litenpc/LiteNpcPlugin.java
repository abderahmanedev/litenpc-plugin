package dev.litenpc;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerCommon;
import dev.litenpc.command.NpcCommand;
import dev.litenpc.listener.NpcInteractListener;
import dev.litenpc.listener.PlayerConnectionListener;
import dev.litenpc.manager.NpcManager;
import dev.litenpc.packet.AnimationIdResolver;
import dev.litenpc.packet.MetadataResolver;
import dev.litenpc.packet.PacketNpcService;
import dev.litenpc.skin.SkinCacheManager;
import dev.litenpc.storage.NpcStorage;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Main entrypoint for LiteNPC — ultra-lightweight packet-based NPC plugin.
 */
public final class LiteNpcPlugin extends JavaPlugin {

    private SkinCacheManager skinCacheManager;
    private NpcStorage npcStorage;
    private NpcManager npcManager;
    private PacketNpcService packetNpcService;
    private NpcInteractListener interactListener;
    private PacketListenerCommon registeredPacketListener;

    @Override
    public void onEnable() {
        saveDefaultConfig();

        long skinTtlHours = getConfig().getLong("skin-cache-ttl-hours", 168L);
        long saveDebounceTicks = getConfig().getLong("save-debounce-ticks", 40L);
        double renderDistance = getConfig().getDouble("render-distance", 48.0);
        double lookDistance = getConfig().getDouble("look-distance", 8.0);
        long updateIntervalTicks = getConfig().getLong("update-interval-ticks", 4L);
        long tabRemoveDelayTicks = getConfig().getLong("tab-remove-delay-ticks", 40L);
        long defaultCooldownMs = getConfig().getLong("default-click-cooldown-ms", 300L);

        this.skinCacheManager = new SkinCacheManager(this, skinTtlHours);
        this.skinCacheManager.load();

        this.npcStorage = new NpcStorage(this, saveDebounceTicks);
        this.npcManager = new NpcManager(npcStorage);
        this.npcManager.loadFromDisk();

        MetadataResolver metadataResolver = MetadataResolver.resolve(getLogger());
        getLogger().info(metadataResolver.summary());

        AnimationIdResolver animationIdResolver = AnimationIdResolver.resolve(getLogger());
        getLogger().info(animationIdResolver.summary());

        this.packetNpcService = new PacketNpcService(
                this,
                npcManager,
                metadataResolver,
                animationIdResolver,
                renderDistance,
                lookDistance,
                updateIntervalTicks,
                tabRemoveDelayTicks
        );
        this.packetNpcService.start();

        this.interactListener = new NpcInteractListener(this, npcManager, packetNpcService, defaultCooldownMs);
        this.registeredPacketListener = PacketEvents.getAPI().getEventManager().registerListener(interactListener);

        getServer().getMessenger().registerOutgoingPluginChannel(this, "BungeeCord");

        PluginCommand npcCmd = getCommand("npc");
        NpcCommand executor = null;
        if (npcCmd != null) {
            executor = new NpcCommand(this, npcManager, packetNpcService, skinCacheManager);
            npcCmd.setExecutor(executor);
            npcCmd.setTabCompleter(executor);
        }

        getServer().getPluginManager().registerEvents(
                new PlayerConnectionListener(packetNpcService, interactListener, executor),
                this
        );

        getLogger().info("LiteNPC enabled (" + npcManager.count() + " NPCs loaded, "
                + skinCacheManager.cachedCount() + " cached skins).");
    }

    @Override
    public void onDisable() {
        if (packetNpcService != null) {
            packetNpcService.stop();
            packetNpcService.despawnAllForAllPlayers();
        }
        if (registeredPacketListener != null) {
            PacketEvents.getAPI().getEventManager().unregisterListener(registeredPacketListener);
            registeredPacketListener = null;
        }
        getServer().getMessenger().unregisterOutgoingPluginChannel(this, "BungeeCord");
        if (npcManager != null) {
            npcManager.saveSync();
        }
        if (skinCacheManager != null) {
            skinCacheManager.saveSync();
        }
    }

    public void reloadPlugin() {
        reloadConfig();

        long skinTtlHours = getConfig().getLong("skin-cache-ttl-hours", 168L);
        long saveDebounceTicks = getConfig().getLong("save-debounce-ticks", 40L);
        double renderDistance = getConfig().getDouble("render-distance", 48.0);
        double lookDistance = getConfig().getDouble("look-distance", 8.0);
        long updateIntervalTicks = getConfig().getLong("update-interval-ticks", 4L);
        long tabRemoveDelayTicks = getConfig().getLong("tab-remove-delay-ticks", 40L);
        long defaultCooldownMs = getConfig().getLong("default-click-cooldown-ms", 300L);

        packetNpcService.despawnAllForAllPlayers();
        packetNpcService.configure(renderDistance, lookDistance, updateIntervalTicks, tabRemoveDelayTicks);
        packetNpcService.start();

        npcStorage.setDebounceTicks(saveDebounceTicks);
        skinCacheManager.setTtlHours(skinTtlHours);
        skinCacheManager.load();
        interactListener.setDefaultCooldownMs(defaultCooldownMs);

        npcManager.loadFromDisk();
    }
}
