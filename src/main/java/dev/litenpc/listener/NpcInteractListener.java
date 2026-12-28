package dev.litenpc.listener;

import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.InteractionHand;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientInteractEntity;
import dev.litenpc.manager.NpcManager;
import dev.litenpc.model.LiteNpc;
import dev.litenpc.model.NpcAnimation;
import dev.litenpc.model.NpcData;
import dev.litenpc.packet.PacketNpcService;
import dev.litenpc.util.TextUtil;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.server.ServerCommandEvent;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Listens for PacketEvents INTERACT_ENTITY packets on synthetic NPCs,
 * enforces per-player debounce cooldowns, and dispatches configured actions safely on the main thread.
 */
public final class NpcInteractListener extends PacketListenerAbstract {

    private final Plugin plugin;
    private final NpcManager npcManager;
    private final PacketNpcService packetNpcService;
    private final ConcurrentHashMap<UUID, Long> lastInteractMs = new ConcurrentHashMap<>();
    private final java.util.concurrent.atomic.AtomicBoolean warnedClickAnimation = new java.util.concurrent.atomic.AtomicBoolean(false);
    private volatile long defaultCooldownMs;
    private volatile boolean papiChecked;
    private volatile Method papiSetPlaceholdersMethod;

    public NpcInteractListener(
            @NotNull Plugin plugin,
            @NotNull NpcManager npcManager,
            @NotNull PacketNpcService packetNpcService,
            long defaultCooldownMs
    ) {
        super(PacketListenerPriority.NORMAL);
        this.plugin = plugin;
        this.npcManager = npcManager;
        this.packetNpcService = packetNpcService;
        this.defaultCooldownMs = Math.max(0L, defaultCooldownMs);
    }

    public void setDefaultCooldownMs(long defaultCooldownMs) {
        this.defaultCooldownMs = Math.max(0L, defaultCooldownMs);
    }

    public void handlePlayerQuit(@NotNull UUID playerUuid) {
        lastInteractMs.remove(playerUuid);
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (event.getPacketType() != PacketType.Play.Client.INTERACT_ENTITY) {
            return;
        }

        WrapperPlayClientInteractEntity packet = new WrapperPlayClientInteractEntity(event);
        LiteNpc npc = npcManager.getByEntityId(packet.getEntityId());
        if (npc == null) {
            return;
        }

        // Prevent Paper from treating synthetic entity interactions as invalid entity packets
        event.setCancelled(true);

        WrapperPlayClientInteractEntity.InteractAction action = packet.getAction();
        if (action == WrapperPlayClientInteractEntity.InteractAction.INTERACT
                || action == WrapperPlayClientInteractEntity.InteractAction.INTERACT_AT) {
            if (packet.getHand() != InteractionHand.MAIN_HAND) {
                return;
            }
        } else if (action != WrapperPlayClientInteractEntity.InteractAction.ATTACK) {
            return;
        }

        Object rawPlayer = event.getPlayer();
        if (!(rawPlayer instanceof Player player) || !player.isOnline()) {
            return;
        }

        NpcData data = npc.data();
        long cooldown = Math.max(defaultCooldownMs, data.cooldownMs());
        long now = System.currentTimeMillis();
        UUID playerUuid = player.getUniqueId();

        final boolean[] allowed = {false};
        lastInteractMs.compute(playerUuid, (uuid, last) -> {
            if (last == null || (now - last) >= cooldown) {
                allowed[0] = true;
                return now;
            }
            return last;
        });

        if (!allowed[0]) {
            return;
        }

        if (data.animateOnClick()) {
            try {
                packetNpcService.playAnimation(npc, NpcAnimation.SWING_MAIN_HAND, player);
            } catch (Throwable t) {
                if (warnedClickAnimation.compareAndSet(false, true)) {
                    plugin.getLogger().warning("Click animation suppressed due to packet error: "
                            + t.getClass().getSimpleName() + " - " + t.getMessage());
                }
            }
        }

        List<String> actions = data.clickActions();
        if (actions.isEmpty()) {
            return;
        }

        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline()) {
                return;
            }
            executeActions(player, actions);
        });
    }

    private void executeActions(@NotNull Player player, @NotNull List<String> actions) {
        for (String rawAction : actions) {
            int colon = rawAction.indexOf(':');
            if (colon <= 0 || colon >= rawAction.length() - 1) {
                continue;
            }
            String type = rawAction.substring(0, colon).trim().toLowerCase(Locale.ROOT);
            String rawValue = rawAction.substring(colon + 1).trim();
            String value = resolvePlaceholders(player, rawValue);

            switch (type) {
                case "console" -> executeConsoleCommand(value);
                case "player" -> executePlayerCommand(player, value);
                case "message" -> player.sendMessage(TextUtil.parse(value));
                case "sound" -> playSound(player, value);
                case "server" -> sendToProxyServer(player, value);
                default -> plugin.getLogger().warning("Unknown LiteNPC action type: " + type);
            }
        }
    }

    private void executePlayerCommand(@NotNull Player player, @NotNull String command) {
        try {
            String cleanCmd = normalizeCommand(command);
            if (cleanCmd.isEmpty()) {
                return;
            }
            PlayerCommandPreprocessEvent preprocess = new PlayerCommandPreprocessEvent(player, "/" + cleanCmd);
            Bukkit.getPluginManager().callEvent(preprocess);
            if (preprocess.isCancelled()) {
                return;
            }
            String finalCmd = normalizeCommand(preprocess.getMessage());
            if (!finalCmd.isEmpty()) {
                Bukkit.dispatchCommand(player, finalCmd);
            }
        } catch (Throwable t) {
            plugin.getLogger().warning("Failed executing player NPC command '" + command + "' for "
                    + player.getName() + ": " + t.getMessage());
        }
    }

    private void executeConsoleCommand(@NotNull String command) {
        try {
            String cleanCmd = normalizeCommand(command);
            if (cleanCmd.isEmpty()) {
                return;
            }
            var console = Bukkit.getConsoleSender();
            ServerCommandEvent event = new ServerCommandEvent(console, cleanCmd);
            Bukkit.getPluginManager().callEvent(event);
            if (event.isCancelled()) {
                return;
            }
            String finalCmd = normalizeCommand(event.getCommand());
            if (!finalCmd.isEmpty()) {
                Bukkit.dispatchCommand(console, finalCmd);
            }
        } catch (Throwable t) {
            plugin.getLogger().warning("Failed executing console NPC command '" + command + "': " + t.getMessage());
        }
    }

    private void sendToProxyServer(@NotNull Player player, @NotNull String serverName) {
        String target = serverName.trim();
        if (target.isEmpty()) {
            return;
        }
        try (ByteArrayOutputStream baos = new ByteArrayOutputStream();
             DataOutputStream out = new DataOutputStream(baos)) {
            out.writeUTF("Connect");
            out.writeUTF(target);
            player.sendPluginMessage(plugin, "BungeeCord", baos.toByteArray());
        } catch (Throwable t) {
            plugin.getLogger().warning("Failed sending " + player.getName() + " to server '" + target + "': " + t.getMessage());
        }
    }

    @NotNull
    private String resolvePlaceholders(@NotNull Player player, @NotNull String input) {
        String resolved = applyPlayerPlaceholders(player.getName(), input);
        Method papi = resolvePapiMethod();
        if (papi != null) {
            try {
                Object out = papi.invoke(null, player, resolved);
                if (out instanceof String s) {
                    return s;
                }
            } catch (Throwable ignored) {
            }
        }
        return resolved;
    }

    private Method resolvePapiMethod() {
        if (!papiChecked) {
            synchronized (this) {
                if (!papiChecked) {
                    try {
                        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
                            Class<?> papiClass = Class.forName("me.clip.placeholderapi.PlaceholderAPI");
                            papiSetPlaceholdersMethod = papiClass.getMethod("setPlaceholders", Player.class, String.class);
                        }
                    } catch (Throwable ignored) {
                        papiSetPlaceholdersMethod = null;
                    } finally {
                        papiChecked = true;
                    }
                }
            }
        }
        return papiSetPlaceholdersMethod;
    }

    @NotNull
    public static String applyPlayerPlaceholders(@NotNull String playerName, @NotNull String input) {
        return input
                .replace("%player%", playerName)
                .replace("{player}", playerName)
                .replace("%player_name%", playerName);
    }

    @NotNull
    public static String normalizeCommand(@NotNull String raw) {
        String trimmed = raw.trim();
        int idx = 0;
        while (idx < trimmed.length() && trimmed.charAt(idx) == '/') {
            idx++;
        }
        return idx == 0 ? trimmed : trimmed.substring(idx).trim();
    }

    private void playSound(@NotNull Player player, @NotNull String spec) {
        String[] parts = spec.split(":");
        String soundKey;
        float volume = 1.0f;
        float pitch = 1.0f;

        // Support both "minecraft:entity.orb.pickup" and "entity.orb.pickup:1.0:1.0"
        if (parts.length >= 3 && isFloat(parts[parts.length - 1]) && isFloat(parts[parts.length - 2])) {
            pitch = Float.parseFloat(parts[parts.length - 1]);
            volume = Float.parseFloat(parts[parts.length - 2]);
            soundKey = String.join(":", java.util.Arrays.copyOf(parts, parts.length - 2));
        } else {
            soundKey = spec;
        }

        Sound resolved = resolveSound(soundKey);
        if (resolved != null) {
            player.playSound(player.getLocation(), resolved, volume, pitch);
        } else {
            player.playSound(player.getLocation(), soundKey.toLowerCase(Locale.ROOT), volume, pitch);
        }
    }

    private static Sound resolveSound(String raw) {
        String lower = raw.trim().toLowerCase(Locale.ROOT).replace('_', '.');
        NamespacedKey key = NamespacedKey.fromString(lower);
        if (key != null) {
            Sound sound = Registry.SOUNDS.get(key);
            if (sound != null) {
                return sound;
            }
        }
        String keyOnly = raw.trim().toLowerCase(Locale.ROOT);
        if (!keyOnly.contains(":")) {
            NamespacedKey mcKey = NamespacedKey.minecraft(keyOnly.replace('_', '.'));
            return Registry.SOUNDS.get(mcKey);
        }
        return null;
    }

    private static boolean isFloat(String s) {
        try {
            Float.parseFloat(s);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }
}
