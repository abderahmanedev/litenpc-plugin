package dev.litenpc.command;

import dev.litenpc.LiteNpcPlugin;
import dev.litenpc.manager.NpcManager;
import dev.litenpc.model.LiteNpc;
import dev.litenpc.model.NpcAnimation;
import dev.litenpc.model.NpcData;
import dev.litenpc.model.NpcPose;
import dev.litenpc.model.SkinData;
import dev.litenpc.packet.PacketNpcService;
import dev.litenpc.skin.SkinCacheManager;
import dev.litenpc.util.TextUtil;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Handles /npc administrative commands with Citizens-style multi-word names,
 * quoted target resolution, @s/selected support, and context-aware tab completion.
 */
public final class NpcCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUBCOMMANDS = List.of(
            "create", "select", "remove", "list", "tp", "movehere", "skin",
            "rename", "addline", "clearlines", "lookclose", "equip",
            "cmd", "pose", "seat-offset", "anim", "glowing", "scale", "info", "reload"
    );
    private static final List<String> EQUIP_SLOTS = List.of("hand", "offhand", "helmet", "chest", "legs", "boots");
    private static final List<String> CMD_SUBS = List.of("add", "clear");
    private static final List<String> CMD_TYPES = List.of("console", "player", "message", "sound", "server");
    private static final List<String> POSE_VALUES = List.of("standing", "sitting", "crouching", "swimming", "sleeping", "gliding");
    private static final List<String> ANIM_SUBS = List.of("play", "loop", "click");
    private static final List<String> ANIM_PLAY_TYPES = List.of("swing", "swing_offhand", "hurt", "crit", "magic_crit");
    private static final List<String> ANIM_LOOP_TYPES = List.of("none", "swing", "swing_offhand", "hurt", "crit", "magic_crit");
    private static final List<String> ANIM_SECONDS = List.of("1", "2", "3", "5", "10");
    private static final List<String> BOOLEANS = List.of("true", "false");

    private final LiteNpcPlugin plugin;
    private final NpcManager npcManager;
    private final PacketNpcService packetService;
    private final SkinCacheManager skinCache;
    private final Map<UUID, String> selectedNpc = new ConcurrentHashMap<>();

    public NpcCommand(
            @NotNull LiteNpcPlugin plugin,
            @NotNull NpcManager npcManager,
            @NotNull PacketNpcService packetService,
            @NotNull SkinCacheManager skinCache
    ) {
        this.plugin = plugin;
        this.npcManager = npcManager;
        this.packetService = packetService;
        this.skinCache = skinCache;
    }

    public void handlePlayerQuit(@NotNull UUID playerUuid) {
        selectedNpc.remove(playerUuid);
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (!sender.hasPermission("litenpc.admin")) {
            send(sender, "<red>You do not have permission to use LiteNPC commands.");
            return true;
        }
        if (args.length == 0) {
            sendUsage(sender);
            return true;
        }

        List<Token> tokens = tokenizeArgs(args);
        String sub = tokens.getFirst().value().toLowerCase(Locale.ROOT);
        switch (sub) {
            case "create" -> handleCreate(sender, args);
            case "select" -> handleSelect(sender, args, tokens);
            case "remove" -> handleRemove(sender, tokens);
            case "list" -> handleList(sender);
            case "tp" -> handleTp(sender, tokens);
            case "movehere" -> handleMoveHere(sender, tokens);
            case "skin" -> handleSkin(sender, tokens);
            case "rename" -> handleRename(sender, args, tokens);
            case "addline" -> handleAddLine(sender, args, tokens);
            case "clearlines" -> handleClearLines(sender, tokens);
            case "lookclose" -> handleLookClose(sender, tokens);
            case "equip" -> handleEquip(sender, tokens);
            case "cmd" -> handleCmd(sender, args, tokens);
            case "pose" -> handlePose(sender, tokens);
            case "seat-offset" -> handleSeatOffset(sender, tokens);
            case "anim" -> handleAnim(sender, tokens);
            case "glowing" -> handleGlowing(sender, tokens);
            case "scale" -> handleScale(sender, tokens);
            case "info" -> handleInfo(sender, tokens);
            case "reload" -> handleReload(sender);
            default -> sendUsage(sender);
        }
        return true;
    }

    private void handleCreate(CommandSender sender, String[] args) {
        Player player = requirePlayer(sender);
        if (player == null) return;
        if (args.length < 2) {
            send(sender, "<red>Usage: /npc create <name...>");
            return;
        }

        String displayName = joinArgs(args, 1);
        String id = npcManager.generateUniqueId(displayName);
        Location loc = player.getLocation();
        double defaultLookDist = plugin.getConfig().getDouble("look-distance", 8.0);
        long defaultCooldown = plugin.getConfig().getLong("default-click-cooldown-ms", 300L);

        NpcData data = NpcData.builder(id, loc.getWorld().getName(), loc.getX(), loc.getY(), loc.getZ())
                .name(displayName)
                .displayLines(List.of(displayName))
                .location(loc.getWorld().getName(), loc.getX(), loc.getY(), loc.getZ(), loc.getYaw(), loc.getPitch())
                .lookDistance(defaultLookDist)
                .cooldownMs(defaultCooldown)
                .build();

        npcManager.create(data);
        selectedNpc.put(player.getUniqueId(), id);

        sender.sendMessage(TextUtil.parse("<green>Created NPC \"<reset>")
                .append(TextUtil.parse(displayName))
                .append(TextUtil.parse("<green>\" (ID: <aqua>" + id + "</aqua>).")));
    }

    private void handleSelect(CommandSender sender, String[] rawArgs, List<Token> tokens) {
        Player player = requirePlayer(sender);
        if (player == null) return;
        if (rawArgs.length < 2) {
            String currentId = selectedNpc.get(player.getUniqueId());
            if (currentId == null) {
                send(sender, "<gray>No NPC selected. Use <white>/npc select <id|name></white>.");
            } else {
                LiteNpc current = npcManager.getById(currentId);
                if (current == null) {
                    send(sender, "<gray>No NPC selected.");
                } else {
                    sender.sendMessage(TextUtil.parse("<gray>Currently selected: \"<reset>")
                            .append(TextUtil.parse(current.data().name()))
                            .append(TextUtil.parse("<gray>\" (ID: <aqua>" + current.data().id() + "</aqua>).")));
                }
            }
            return;
        }

        // Allow both `/npc select "abdou dz"` and unquoted `/npc select abdou dz`
        String query = tokens.size() == 2 ? tokens.get(1).value() : joinArgs(rawArgs, 1);
        LiteNpc npc = requireNpc(sender, query);
        if (npc == null) return;

        selectedNpc.put(player.getUniqueId(), npc.data().id());
        sender.sendMessage(TextUtil.parse("<green>Selected NPC \"<reset>")
                .append(TextUtil.parse(npc.data().name()))
                .append(TextUtil.parse("<green>\" (ID: <aqua>" + npc.data().id() + "</aqua>).")));
    }

    private void handleRemove(CommandSender sender, List<Token> tokens) {
        if (tokens.size() < 2) {
            send(sender, "<red>Usage: /npc remove <id>");
            return;
        }
        LiteNpc target = requireNpc(sender, tokens.get(1).value());
        if (target == null) return;

        LiteNpc removed = npcManager.remove(target.data().id());
        if (removed == null) {
            return;
        }
        String removedId = removed.data().id();
        selectedNpc.entrySet().removeIf(e -> e.getValue().equalsIgnoreCase(removedId));
        packetService.despawnNpcEverywhere(removed);
        send(sender, "<green>Removed NPC <white>" + removedId + "</white>.");
    }

    private void handleList(CommandSender sender) {
        if (npcManager.count() == 0) {
            send(sender, "<gray>No NPCs created yet. Use <white>/npc create <name...></white>.");
            return;
        }
        send(sender, "<gold><bold>LiteNPCs</bold> <gray>(" + npcManager.count() + "):");
        for (LiteNpc npc : npcManager.getAll()) {
            NpcData d = npc.data();
            sender.sendMessage(TextUtil.parse("<gray>- <aqua>" + d.id() + "</aqua> <dark_gray>|</dark_gray> ")
                    .append(TextUtil.parse(d.name()))
                    .append(TextUtil.parse(String.format(
                            Locale.ROOT,
                            " <gray>(%s: %.1f, %.1f, %.1f)",
                            d.world(), d.x(), d.y(), d.z()
                    ))));
        }
    }

    private void handleTp(CommandSender sender, List<Token> tokens) {
        Player player = requirePlayer(sender);
        if (player == null) return;
        if (tokens.size() < 2) {
            send(sender, "<red>Usage: /npc tp <id>");
            return;
        }
        LiteNpc npc = requireNpc(sender, tokens.get(1).value());
        if (npc == null) return;

        NpcData d = npc.data();
        World world = Bukkit.getWorld(d.world());
        if (world == null) {
            send(sender, "<red>World <white>" + d.world() + "</white> is not loaded.");
            return;
        }
        player.teleport(new Location(world, d.x(), d.y(), d.z(), d.yaw(), d.pitch()));
        send(sender, "<green>Teleported to NPC <white>" + d.id() + "</white>.");
    }

    private void handleMoveHere(CommandSender sender, List<Token> tokens) {
        Player player = requirePlayer(sender);
        if (player == null) return;
        if (tokens.size() < 2) {
            send(sender, "<red>Usage: /npc movehere <id>");
            return;
        }
        LiteNpc target = requireNpc(sender, tokens.get(1).value());
        if (target == null) return;

        Location loc = player.getLocation();
        LiteNpc updated = npcManager.update(target.data().id(), d -> d.toBuilder()
                .location(loc.getWorld().getName(), loc.getX(), loc.getY(), loc.getZ(), loc.getYaw(), loc.getPitch())
                .build());
        if (updated == null) {
            return;
        }
        packetService.respawnForViewers(updated);
        send(sender, "<green>Moved NPC <white>" + updated.data().id() + "</white> to your location.");
    }

    private void handleSkin(CommandSender sender, List<Token> tokens) {
        if (tokens.size() < 3) {
            send(sender, "<red>Usage: /npc skin <id> <playerName>");
            return;
        }
        LiteNpc npc = requireNpc(sender, tokens.get(1).value());
        if (npc == null) return;

        String targetSkin = tokens.get(2).value();
        SkinData cached = skinCache.getCached(targetSkin);
        if (cached != null) {
            applySkin(npc.data().id(), targetSkin, cached);
            send(sender, "<green>Applied cached skin <white>" + targetSkin + "</white> to NPC <white>" + npc.data().id() + "</white>.");
            return;
        }

        send(sender, "<gray>Fetching skin for <white>" + targetSkin + "</white> asynchronously...");
        String npcId = npc.data().id();
        skinCache.fetchSkinAsync(targetSkin).thenAccept(opt -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (opt.isEmpty()) {
                send(sender, "<red>Failed to fetch skin for <white>" + targetSkin + "</white>.");
                return;
            }
            if (applySkin(npcId, targetSkin, opt.get())) {
                send(sender, "<green>Applied skin <white>" + targetSkin + "</white> to NPC <white>" + npcId + "</white>.");
            } else {
                send(sender, "<red>NPC <white>" + npcId + "</white> no longer exists.");
            }
        }));
    }

    private boolean applySkin(String npcId, String source, SkinData skin) {
        LiteNpc updated = npcManager.update(npcId, d -> d.toBuilder()
                .skin(skin.value(), skin.signature(), source)
                .build());
        if (updated == null) {
            return false;
        }
        packetService.respawnForViewers(updated);
        return true;
    }

    private void handleRename(CommandSender sender, String[] rawArgs, List<Token> tokens) {
        if (tokens.size() < 3) {
            send(sender, "<red>Usage: /npc rename <id> <newName...>");
            return;
        }
        LiteNpc target = requireNpc(sender, tokens.get(1).value());
        if (target == null) return;

        int tailStart = tokens.get(1).nextRawIndex();
        String text = joinArgs(rawArgs, tailStart);
        LiteNpc updated = npcManager.update(target.data().id(), d -> {
            List<String> lines = new ArrayList<>(d.displayLines());
            if (lines.isEmpty()) {
                lines.add(text);
            } else {
                lines.set(0, text);
            }
            return d.toBuilder().name(text).displayLines(lines).build();
        });
        if (updated == null) {
            return;
        }
        packetService.refreshHologramForViewers(updated);
        sender.sendMessage(TextUtil.parse("<green>Renamed NPC <aqua>" + updated.data().id() + "</aqua> to \"<reset>")
                .append(TextUtil.parse(text))
                .append(TextUtil.parse("<green>\".")));
    }

    private void handleAddLine(CommandSender sender, String[] rawArgs, List<Token> tokens) {
        if (tokens.size() < 3) {
            send(sender, "<red>Usage: /npc addline <id> <text...>");
            return;
        }
        LiteNpc target = requireNpc(sender, tokens.get(1).value());
        if (target == null) return;

        int tailStart = tokens.get(1).nextRawIndex();
        String line = joinArgs(rawArgs, tailStart);
        LiteNpc updated = npcManager.update(target.data().id(), d -> {
            List<String> lines = new ArrayList<>(d.displayLines());
            lines.add(line);
            return d.toBuilder().displayLines(lines).build();
        });
        if (updated == null) {
            return;
        }
        packetService.refreshHologramForViewers(updated);
        send(sender, "<green>Added hologram line to NPC <white>" + updated.data().id() + "</white>.");
    }

    private void handleClearLines(CommandSender sender, List<Token> tokens) {
        if (tokens.size() < 2) {
            send(sender, "<red>Usage: /npc clearlines <id>");
            return;
        }
        LiteNpc target = requireNpc(sender, tokens.get(1).value());
        if (target == null) return;

        LiteNpc updated = npcManager.update(target.data().id(), d -> d.toBuilder().displayLines(List.of()).build());
        if (updated == null) {
            return;
        }
        packetService.refreshHologramForViewers(updated);
        send(sender, "<green>Cleared hologram lines for NPC <white>" + updated.data().id() + "</white>.");
    }

    private void handleLookClose(CommandSender sender, List<Token> tokens) {
        if (tokens.size() < 3) {
            send(sender, "<red>Usage: /npc lookclose <id> <true|false>");
            return;
        }
        LiteNpc target = requireNpc(sender, tokens.get(1).value());
        if (target == null) return;

        Boolean enabled = parseBoolean(tokens.get(2).value());
        if (enabled == null) {
            send(sender, "<red>Value must be <white>true</white> or <white>false</white>.");
            return;
        }
        LiteNpc updated = npcManager.update(target.data().id(), d -> d.toBuilder().lookClose(enabled).build());
        if (updated == null) {
            return;
        }
        if (!enabled) {
            packetService.respawnForViewers(updated);
        }
        send(sender, "<green>Set lookClose=<white>" + enabled + "</white> on NPC <white>" + updated.data().id() + "</white>.");
    }

    private void handleEquip(CommandSender sender, List<Token> tokens) {
        Player player = requirePlayer(sender);
        if (player == null) return;
        if (tokens.size() < 3) {
            send(sender, "<red>Usage: /npc equip <id> <hand|offhand|helmet|chest|legs|boots>");
            return;
        }
        LiteNpc target = requireNpc(sender, tokens.get(1).value());
        if (target == null) return;

        String slotName = tokens.get(2).value();
        EquipmentSlot slot = parseEquipmentSlot(slotName);
        if (slot == null) {
            send(sender, "<red>Invalid slot. Use: hand, offhand, helmet, chest, legs, boots.");
            return;
        }
        ItemStack handItem = player.getInventory().getItemInMainHand();
        ItemStack copy = handItem.getType().isAir() ? null : handItem.clone();

        LiteNpc updated = npcManager.update(target.data().id(), d -> d.toBuilder().equipSlot(slot, copy).build());
        if (updated == null) {
            return;
        }
        packetService.refreshEquipmentForViewers(updated);
        if (copy == null) {
            send(sender, "<green>Cleared slot <white>" + slotName.toLowerCase(Locale.ROOT) + "</white> on NPC <white>" + updated.data().id() + "</white>.");
        } else {
            send(sender, "<green>Equipped <white>" + copy.getType().name() + "</white> in slot <white>" + slotName.toLowerCase(Locale.ROOT) + "</white> on NPC <white>" + updated.data().id() + "</white>.");
        }
    }

    private void handleCmd(CommandSender sender, String[] rawArgs, List<Token> tokens) {
        if (tokens.size() < 3) {
            send(sender, "<red>Usage: /npc cmd <add|clear> <id> ...");
            return;
        }
        String action = tokens.get(1).value().toLowerCase(Locale.ROOT);
        LiteNpc target = requireNpc(sender, tokens.get(2).value());
        if (target == null) return;

        if ("clear".equals(action)) {
            LiteNpc updated = npcManager.update(target.data().id(), d -> d.toBuilder().clickActions(List.of()).build());
            if (updated != null) {
                send(sender, "<green>Cleared click actions for NPC <white>" + updated.data().id() + "</white>.");
            }
            return;
        }
        if ("add".equals(action)) {
            if (tokens.size() < 5) {
                send(sender, "<red>Usage: /npc cmd add <id> <console|player|message|sound|server> <value...>");
                return;
            }
            String type = tokens.get(3).value().toLowerCase(Locale.ROOT);
            if (!CMD_TYPES.contains(type)) {
                send(sender, "<red>Action type must be one of: console, player, message, sound, server.");
                return;
            }
            int tailStart = tokens.get(3).nextRawIndex();
            String value = normalizeActionValue(type, joinArgs(rawArgs, tailStart));
            if (value.isEmpty()) {
                send(sender, "<red>Action value cannot be empty.");
                return;
            }
            String formatted = type + ":" + value;

            LiteNpc updated = npcManager.update(target.data().id(), d -> {
                List<String> list = new ArrayList<>(d.clickActions());
                list.add(formatted);
                return d.toBuilder().clickActions(list).build();
            });
            if (updated != null) {
                send(sender, "<green>Added action <white>" + formatted + "</white> to NPC <white>" + updated.data().id() + "</white>.");
            }
            return;
        }
        send(sender, "<red>Usage: /npc cmd <add|clear> <id> ...");
    }

    private void handlePose(CommandSender sender, List<Token> tokens) {
        if (tokens.size() < 3) {
            send(sender, "<red>Usage: /npc pose <id> <standing|sitting|crouching|swimming|sleeping|gliding>");
            return;
        }
        LiteNpc target = requireNpc(sender, tokens.get(1).value());
        if (target == null) return;

        NpcPose pose = NpcPose.fromString(tokens.get(2).value());
        if (pose == null) {
            send(sender, "<red>Invalid pose. Use: standing, sitting, crouching, swimming, sleeping, gliding.");
            return;
        }
        LiteNpc updated = npcManager.update(target.data().id(), d -> d.toBuilder().pose(pose).build());
        if (updated == null) {
            return;
        }
        packetService.refreshPoseForViewers(updated);
        send(sender, "<green>Set pose=<white>" + pose.name().toLowerCase(Locale.ROOT) + "</white> on NPC <white>" + updated.data().id() + "</white>.");
    }

    private void handleSeatOffset(CommandSender sender, List<Token> tokens) {
        if (tokens.size() < 3) {
            send(sender, "<red>Usage: /npc seat-offset <id> <number>");
            return;
        }
        LiteNpc target = requireNpc(sender, tokens.get(1).value());
        if (target == null) return;

        double offset;
        try {
            offset = Double.parseDouble(tokens.get(2).value());
        } catch (NumberFormatException e) {
            send(sender, "<red>Invalid seat offset number.");
            return;
        }
        if (!Double.isFinite(offset) || offset < -5.0 || offset > 5.0) {
            send(sender, "<red>Seat offset must be between -5.0 and 5.0.");
            return;
        }
        LiteNpc updated = npcManager.update(target.data().id(), d -> d.toBuilder().seatYOffset(offset).build());
        if (updated == null) {
            return;
        }
        if (updated.data().pose() == NpcPose.SITTING) {
            packetService.refreshPoseForViewers(updated);
        }
        send(sender, "<green>Set seatYOffset=<white>" + offset + "</white> on NPC <white>" + updated.data().id() + "</white>.");
    }

    private void handleAnim(CommandSender sender, List<Token> tokens) {
        if (tokens.size() < 4) {
            send(sender, "<red>Usage: /npc anim <play|loop|click> <id> <value...>");
            return;
        }
        String mode = tokens.get(1).value().toLowerCase(Locale.ROOT);
        LiteNpc target = requireNpc(sender, tokens.get(2).value());
        if (target == null) return;
        String id = target.data().id();

        switch (mode) {
            case "play" -> {
                NpcAnimation anim = NpcAnimation.fromString(tokens.get(3).value());
                if (anim == null || anim == NpcAnimation.NONE) {
                    send(sender, "<red>Invalid animation. Use: swing, swing_offhand, hurt, crit, magic_crit.");
                    return;
                }
                packetService.playAnimationForViewers(target, anim);
                send(sender, "<green>Played animation <white>" + anim.commandName() + "</white> on NPC <white>" + id + "</white>.");
            }
            case "loop" -> {
                NpcAnimation anim = NpcAnimation.fromString(tokens.get(3).value());
                if (anim == null) {
                    send(sender, "<red>Invalid animation. Use: none, swing, swing_offhand, hurt, crit, magic_crit.");
                    return;
                }
                int intervalTicks = NpcData.DEFAULT_LOOP_INTERVAL_TICKS;
                boolean hasCustomInterval = tokens.size() >= 5;
                if (hasCustomInterval) {
                    try {
                        double seconds = Double.parseDouble(tokens.get(4).value());
                        if (!Double.isFinite(seconds) || seconds <= 0) {
                            send(sender, "<red>Interval seconds must be greater than 0.");
                            return;
                        }
                        intervalTicks = Math.max(NpcData.MIN_LOOP_INTERVAL_TICKS, (int) Math.round(seconds * 20.0));
                    } catch (NumberFormatException e) {
                        send(sender, "<red>Invalid interval seconds.");
                        return;
                    }
                }
                final int finalInterval = intervalTicks;
                LiteNpc updated = npcManager.update(id, d -> d.toBuilder()
                        .loopAnimation(anim)
                        .loopIntervalTicks(hasCustomInterval ? finalInterval : d.loopIntervalTicks())
                        .build());
                if (updated == null) {
                    return;
                }
                updated.setNextLoopAnimTick(0L);
                if (anim == NpcAnimation.NONE) {
                    send(sender, "<green>Disabled looping animation on NPC <white>" + id + "</white>.");
                } else {
                    send(sender, "<green>Set loop animation <white>" + anim.commandName() + "</white> (every <white>"
                            + (updated.data().loopIntervalTicks() / 20.0) + "s</white>) on NPC <white>" + id + "</white>.");
                }
            }
            case "click" -> {
                Boolean enabled = parseBoolean(tokens.get(3).value());
                if (enabled == null) {
                    send(sender, "<red>Value must be <white>true</white> or <white>false</white>.");
                    return;
                }
                npcManager.update(id, d -> d.toBuilder().animateOnClick(enabled).build());
                send(sender, "<green>Set animateOnClick=<white>" + enabled + "</white> on NPC <white>" + id + "</white>.");
            }
            default -> send(sender, "<red>Usage: /npc anim <play|loop|click> <id> <value...>");
        }
    }

    private void handleGlowing(CommandSender sender, List<Token> tokens) {
        if (tokens.size() < 3) {
            send(sender, "<red>Usage: /npc glowing <id> <true|false>");
            return;
        }
        LiteNpc target = requireNpc(sender, tokens.get(1).value());
        if (target == null) return;

        Boolean enabled = parseBoolean(tokens.get(2).value());
        if (enabled == null) {
            send(sender, "<red>Value must be <white>true</white> or <white>false</white>.");
            return;
        }
        LiteNpc updated = npcManager.update(target.data().id(), d -> d.toBuilder().glowing(enabled).build());
        if (updated == null) {
            return;
        }
        packetService.refreshMetadataForViewers(updated);
        send(sender, "<green>Set glowing=<white>" + enabled + "</white> on NPC <white>" + updated.data().id() + "</white>.");
    }

    private void handleScale(CommandSender sender, List<Token> tokens) {
        if (tokens.size() < 3) {
            send(sender, "<red>Usage: /npc scale <id> <scale>");
            return;
        }
        LiteNpc target = requireNpc(sender, tokens.get(1).value());
        if (target == null) return;

        double scale;
        try {
            scale = Double.parseDouble(tokens.get(2).value());
        } catch (NumberFormatException e) {
            send(sender, "<red>Invalid scale number.");
            return;
        }
        if (scale < 0.0625 || scale > 16.0) {
            send(sender, "<red>Scale must be between 0.0625 and 16.0.");
            return;
        }
        LiteNpc updated = npcManager.update(target.data().id(), d -> d.toBuilder().scale(scale).build());
        if (updated == null) {
            return;
        }
        packetService.respawnForViewers(updated);
        send(sender, "<green>Set scale=<white>" + scale + "</white> on NPC <white>" + updated.data().id() + "</white>.");
    }

    private void handleInfo(CommandSender sender, List<Token> tokens) {
        if (tokens.size() < 2) {
            send(sender, "<red>Usage: /npc info <id>");
            return;
        }
        LiteNpc npc = requireNpc(sender, tokens.get(1).value());
        if (npc == null) return;
        NpcData d = npc.data();
        send(sender, "<gold><bold>NPC Info:</bold> <aqua>" + d.id());
        sender.sendMessage(TextUtil.parse("<gray>Name: <reset>").append(TextUtil.parse(d.name())));
        send(sender, String.format(Locale.ROOT, "<gray>Location: <white>%s (%.2f, %.2f, %.2f | yaw=%.1f, pitch=%.1f)",
                d.world(), d.x(), d.y(), d.z(), d.yaw(), d.pitch()));
        send(sender, "<gray>Skin: <white>" + (d.skinSource() != null ? d.skinSource() : "default"));
        send(sender, "<gray>LookClose: <white>" + d.lookClose() + " <gray>(dist=" + d.lookDistance() + ")");
        send(sender, "<gray>Pose: <white>" + d.pose().name().toLowerCase(Locale.ROOT)
                + " <gray>| SeatOffset: <white>" + d.seatYOffset());
        send(sender, "<gray>LoopAnim: <white>" + d.loopAnimation().commandName()
                + " <gray>(" + (d.loopIntervalTicks() / 20.0) + "s) | AnimateOnClick: <white>" + d.animateOnClick());
        send(sender, "<gray>Scale: <white>" + d.scale() + " <gray>| Glowing: <white>" + d.glowing());
        send(sender, "<gray>Lines: <white>" + d.displayLines().size() + " <gray>| Actions: <white>" + d.clickActions().size());
    }

    private void handleReload(CommandSender sender) {
        plugin.reloadPlugin();
        send(sender, "<green>LiteNPC reloaded (<white>" + npcManager.count() + "</white> NPCs, <white>"
                + skinCache.cachedCount() + "</white> cached skins).");
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, @NotNull String[] args) {
        if (!sender.hasPermission("litenpc.admin")) {
            return Collections.emptyList();
        }
        if (args.length == 1) {
            return filterPrefix(SUBCOMMANDS, args[0]);
        }

        // Tokenize all completed arguments before the currently typed trailing argument
        String[] completed = Arrays.copyOf(args, args.length - 1);
        List<Token> completedTokens = tokenizeArgs(completed);
        String currentArg = args[args.length - 1];

        String sub = completedTokens.getFirst().value().toLowerCase(Locale.ROOT);
        int argPosition = completedTokens.size() + 1; // 1-based token position being completed

        if (argPosition == 2) {
            if ("cmd".equals(sub)) {
                return filterPrefix(CMD_SUBS, currentArg);
            }
            if ("anim".equals(sub)) {
                return filterPrefix(ANIM_SUBS, currentArg);
            }
            if (requiresExistingNpcAtArg2(sub)) {
                return filterPrefix(npcTargetCompletions(currentArg), currentArg);
            }
            return Collections.emptyList();
        }

        if (argPosition == 3) {
            return switch (sub) {
                case "lookclose", "glowing" -> filterPrefix(BOOLEANS, currentArg);
                case "equip" -> filterPrefix(EQUIP_SLOTS, currentArg);
                case "pose" -> filterPrefix(POSE_VALUES, currentArg);
                case "cmd", "anim" -> filterPrefix(npcTargetCompletions(currentArg), currentArg);
                case "skin" -> filterPrefix(onlinePlayerNames(), currentArg);
                default -> Collections.emptyList();
            };
        }

        if (argPosition == 4) {
            if ("cmd".equals(sub) && "add".equalsIgnoreCase(completedTokens.get(1).value())) {
                return filterPrefix(CMD_TYPES, currentArg);
            }
            if ("anim".equals(sub)) {
                return switch (completedTokens.get(1).value().toLowerCase(Locale.ROOT)) {
                    case "play" -> filterPrefix(ANIM_PLAY_TYPES, currentArg);
                    case "loop" -> filterPrefix(ANIM_LOOP_TYPES, currentArg);
                    case "click" -> filterPrefix(BOOLEANS, currentArg);
                    default -> Collections.emptyList();
                };
            }
        }

        if (argPosition == 5 && "anim".equals(sub) && "loop".equalsIgnoreCase(completedTokens.get(1).value())) {
            return filterPrefix(ANIM_SECONDS, currentArg);
        }

        return Collections.emptyList();
    }

    private List<String> npcTargetCompletions(String currentArg) {
        List<String> targets = new ArrayList<>(npcManager.count() + 4);
        targets.add("@s");
        targets.add("selected");
        targets.addAll(npcManager.getIds());
        if (currentArg.startsWith("\"")) {
            for (LiteNpc npc : npcManager.getAll()) {
                String plain = TextUtil.stripColors(npc.data().name());
                if (plain.indexOf(' ') >= 0) {
                    targets.add("\"" + plain + "\"");
                }
            }
        }
        return targets;
    }

    private static boolean requiresExistingNpcAtArg2(String sub) {
        return switch (sub) {
            case "select", "remove", "tp", "movehere", "skin", "rename", "addline",
                 "clearlines", "lookclose", "equip", "pose", "seat-offset",
                 "glowing", "scale", "info" -> true;
            default -> false;
        };
    }

    private @Nullable Player requirePlayer(CommandSender sender) {
        if (sender instanceof Player player) {
            return player;
        }
        send(sender, "<red>Only players can run this command.");
        return null;
    }

    private @Nullable LiteNpc requireNpc(CommandSender sender, String query) {
        if ("@s".equalsIgnoreCase(query) || "selected".equalsIgnoreCase(query)) {
            if (!(sender instanceof Player player)) {
                send(sender, "<red>Only players can use <white>" + query + "</white>.");
                return null;
            }
            String selectedId = selectedNpc.get(player.getUniqueId());
            if (selectedId == null) {
                send(sender, "<red>You have no NPC selected. Create one or run <white>/npc select <id|name></white>.");
                return null;
            }
            LiteNpc selected = npcManager.getById(selectedId);
            if (selected == null) {
                selectedNpc.remove(player.getUniqueId());
                send(sender, "<red>Your previously selected NPC no longer exists.");
            }
            return selected;
        }

        LiteNpc npc = npcManager.resolveByIdOrName(query);
        if (npc == null) {
            send(sender, "<red>No NPC found matching <white>" + query + "</white>.");
        }
        return npc;
    }

    /**
     * Tokenizes raw Bukkit command args, merging double- or single-quoted multi-word tokens
     * while tracking the next raw arg index for space-joined trailing text arguments.
     */
    public static List<Token> tokenizeArgs(@NotNull String[] args) {
        List<Token> tokens = new ArrayList<>(args.length);
        int i = 0;
        while (i < args.length) {
            String raw = args[i];
            if (raw.length() >= 2 && ((raw.startsWith("\"") && raw.endsWith("\""))
                    || (raw.startsWith("'") && raw.endsWith("'")))) {
                tokens.add(new Token(raw.substring(1, raw.length() - 1), i + 1));
                i++;
                continue;
            }
            if (raw.startsWith("\"") || raw.startsWith("'")) {
                char quote = raw.charAt(0);
                StringBuilder sb = new StringBuilder(raw.substring(1));
                int j = i + 1;
                boolean closed = false;
                while (j < args.length) {
                    String part = args[j];
                    sb.append(' ');
                    if (part.endsWith(String.valueOf(quote))) {
                        sb.append(part, 0, part.length() - 1);
                        j++;
                        closed = true;
                        break;
                    }
                    sb.append(part);
                    j++;
                }
                if (closed) {
                    tokens.add(new Token(sb.toString(), j));
                    i = j;
                    continue;
                }
            }
            tokens.add(new Token(raw, i + 1));
            i++;
        }
        return tokens;
    }

    public record Token(String value, int nextRawIndex) {
    }

    private static @Nullable EquipmentSlot parseEquipmentSlot(String raw) {
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "hand", "mainhand" -> EquipmentSlot.HAND;
            case "offhand" -> EquipmentSlot.OFF_HAND;
            case "helmet", "head" -> EquipmentSlot.HEAD;
            case "chest", "chestplate" -> EquipmentSlot.CHEST;
            case "legs", "leggings" -> EquipmentSlot.LEGS;
            case "boots", "feet" -> EquipmentSlot.FEET;
            default -> null;
        };
    }

    private static @Nullable Boolean parseBoolean(String raw) {
        if ("true".equalsIgnoreCase(raw)) return Boolean.TRUE;
        if ("false".equalsIgnoreCase(raw)) return Boolean.FALSE;
        return null;
    }

    @NotNull
    public static String normalizeActionValue(@NotNull String type, @NotNull String rawValue) {
        String value = rawValue.trim();
        if ("message".equals(type)) {
            return value;
        }
        if (value.length() >= 2 && ((value.startsWith("\"") && value.endsWith("\""))
                || (value.startsWith("'") && value.endsWith("'")))) {
            value = value.substring(1, value.length() - 1).trim();
        }
        if ("console".equals(type) || "player".equals(type)) {
            while (value.startsWith("/")) {
                value = value.substring(1).trim();
            }
        }
        return value;
    }

    private static String joinArgs(String[] args, int start) {
        if (start >= args.length) {
            return "";
        }
        return String.join(" ", Arrays.copyOfRange(args, start, args.length));
    }

    private static List<String> onlinePlayerNames() {
        List<String> names = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            names.add(p.getName());
        }
        return names;
    }

    private static List<String> filterPrefix(Iterable<String> options, String prefix) {
        String lower = prefix.toLowerCase(Locale.ROOT);
        List<String> matches = new ArrayList<>();
        for (String opt : options) {
            if (opt.toLowerCase(Locale.ROOT).startsWith(lower)) {
                matches.add(opt);
            }
        }
        return matches;
    }

    private static void send(CommandSender sender, String miniMessage) {
        sender.sendMessage(TextUtil.parse(miniMessage));
    }

    private static void sendUsage(CommandSender sender) {
        send(sender, "<gold><bold>LiteNPC Commands:</bold>");
        send(sender, "<gray>/npc create <name...> | select <id|name>");
        send(sender, "<gray>/npc remove <id> | list | info <id> | reload");
        send(sender, "<gray>/npc tp <id> | movehere <id>");
        send(sender, "<gray>/npc skin <id> <playerName>");
        send(sender, "<gray>/npc rename <id> <newName...> | addline <id> <text...> | clearlines <id>");
        send(sender, "<gray>/npc lookclose <id> <true|false> | glowing <id> <true|false> | scale <id> <val>");
        send(sender, "<gray>/npc pose <id> <standing|sitting|crouching|swimming|sleeping|gliding>");
        send(sender, "<gray>/npc seat-offset <id> <number>");
        send(sender, "<gray>/npc anim <play|loop|click> <id> <value...>");
        send(sender, "<gray>/npc equip <id> <hand|offhand|helmet|chest|legs|boots>");
        send(sender, "<gray>/npc cmd add <id> <console|player|message|sound|server> <value...> | cmd clear <id>");
        send(sender, "<dark_gray>Tip: Use @s or \"quoted name\" for <id> in any command.");
    }
}
