package dev.litenpc.listener;

import dev.litenpc.command.NpcCommand;
import dev.litenpc.packet.PacketNpcService;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Ensures strict zero-leak cleanup on player disconnect and fast despawn on world transitions.
 */
public final class PlayerConnectionListener implements Listener {

    private final PacketNpcService packetNpcService;
    private final NpcInteractListener interactListener;
    private final @Nullable NpcCommand npcCommand;

    public PlayerConnectionListener(
            @NotNull PacketNpcService packetNpcService,
            @NotNull NpcInteractListener interactListener,
            @Nullable NpcCommand npcCommand
    ) {
        this.packetNpcService = packetNpcService;
        this.interactListener = interactListener;
        this.npcCommand = npcCommand;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        var uuid = event.getPlayer().getUniqueId();
        packetNpcService.handlePlayerQuit(uuid);
        interactListener.handlePlayerQuit(uuid);
        if (npcCommand != null) {
            npcCommand.handlePlayerQuit(uuid);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerChangedWorld(PlayerChangedWorldEvent event) {
        packetNpcService.despawnAllForPlayer(event.getPlayer());
    }
}
