package dev.litenpc.storage;

import dev.litenpc.model.NpcAnimation;
import dev.litenpc.model.NpcData;
import dev.litenpc.model.NpcPose;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Handles YAML persistence for plugins/LiteNPC/npcs.yml with dirty-flag debounced async writes
 * and synchronous flush on server shutdown.
 */
public final class NpcStorage {

    private final Plugin plugin;
    private final File file;
    private final AtomicBoolean dirty = new AtomicBoolean(false);
    private final AtomicBoolean saveScheduled = new AtomicBoolean(false);
    private volatile long debounceTicks;

    public NpcStorage(@NotNull Plugin plugin, long debounceTicks) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "npcs.yml");
        this.debounceTicks = Math.max(1L, debounceTicks);
    }

    public void setDebounceTicks(long debounceTicks) {
        this.debounceTicks = Math.max(1L, debounceTicks);
    }

    @NotNull
    public List<NpcData> loadAll() {
        List<NpcData> result = new ArrayList<>();
        if (!file.exists()) {
            return result;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection npcsSection = yaml.getConfigurationSection("npcs");
        if (npcsSection == null) {
            return result;
        }

        for (String id : npcsSection.getKeys(false)) {
            ConfigurationSection sec = npcsSection.getConfigurationSection(id);
            if (sec == null) {
                continue;
            }
            String world = sec.getString("world");
            if (world == null || world.isEmpty()) {
                plugin.getLogger().warning("Skipping NPC '" + id + "' with missing world.");
                continue;
            }

            NpcData.Builder builder = NpcData.builder(
                    id,
                    world,
                    sec.getDouble("x"),
                    sec.getDouble("y"),
                    sec.getDouble("z")
            );
            builder.name(sec.getString("name", id));
            builder.displayLines(sec.getStringList("displayLines"));
            builder.location(
                    world,
                    sec.getDouble("x"),
                    sec.getDouble("y"),
                    sec.getDouble("z"),
                    (float) sec.getDouble("yaw", 0.0),
                    (float) sec.getDouble("pitch", 0.0)
            );

            String skinValue = sec.getString("skin.value");
            String skinSignature = sec.getString("skin.signature");
            String skinSource = sec.getString("skin.source");
            builder.skin(skinValue, skinSignature, skinSource);

            builder.lookClose(sec.getBoolean("lookClose", false));
            builder.lookDistance(sec.getDouble("lookDistance", 8.0));
            builder.scale(sec.getDouble("scale", 1.0));
            builder.glowing(sec.getBoolean("glowing", false));
            builder.clickActions(sec.getStringList("clickActions"));
            builder.cooldownMs(sec.getLong("cooldownMs", 300L));

            NpcPose pose = NpcPose.fromString(sec.getString("pose", "STANDING"));
            builder.pose(pose != null ? pose : NpcPose.STANDING);
            builder.seatYOffset(sec.getDouble("seatYOffset", NpcData.DEFAULT_SEAT_Y_OFFSET));

            NpcAnimation loopAnim = NpcAnimation.fromString(sec.getString("loopAnimation", "NONE"));
            builder.loopAnimation(loopAnim != null ? loopAnim : NpcAnimation.NONE);
            builder.loopIntervalTicks(sec.getInt("loopIntervalTicks", NpcData.DEFAULT_LOOP_INTERVAL_TICKS));
            builder.animateOnClick(sec.getBoolean("animateOnClick", true));

            ConfigurationSection equipSec = sec.getConfigurationSection("equipment");
            if (equipSec != null) {
                Map<EquipmentSlot, ItemStack> equipMap = new EnumMap<>(EquipmentSlot.class);
                for (String slotKey : equipSec.getKeys(false)) {
                    try {
                        EquipmentSlot slot = EquipmentSlot.valueOf(slotKey);
                        ItemStack item = equipSec.getItemStack(slotKey);
                        if (item != null && !item.getType().isAir()) {
                            equipMap.put(slot, item);
                        }
                    } catch (IllegalArgumentException ignored) {
                        plugin.getLogger().warning("Unknown equipment slot '" + slotKey + "' on NPC '" + id + "'");
                    }
                }
                builder.equipment(equipMap);
            }

            result.add(builder.build());
        }
        return result;
    }

    public void markDirtyAndScheduleSave(@NotNull java.util.function.Supplier<Collection<NpcData>> snapshotSupplier) {
        dirty.set(true);
        if (saveScheduled.compareAndSet(false, true)) {
            plugin.getServer().getScheduler().runTaskLaterAsynchronously(plugin, () -> {
                saveScheduled.set(false);
                if (dirty.compareAndSet(true, false)) {
                    writeToDisk(snapshotSupplier.get());
                }
            }, debounceTicks);
        }
    }

    public void saveSync(@NotNull Collection<NpcData> npcs) {
        dirty.set(false);
        writeToDisk(npcs);
    }

    private synchronized void writeToDisk(Collection<NpcData> npcs) {
        if (!plugin.getDataFolder().exists() && !plugin.getDataFolder().mkdirs()) {
            plugin.getLogger().warning("Could not create plugin data folder.");
            return;
        }

        YamlConfiguration yaml = new YamlConfiguration();
        ConfigurationSection npcsSection = yaml.createSection("npcs");

        for (NpcData npc : npcs) {
            ConfigurationSection sec = npcsSection.createSection(npc.id());
            sec.set("name", npc.name());
            sec.set("displayLines", npc.displayLines());
            sec.set("world", npc.world());
            sec.set("x", npc.x());
            sec.set("y", npc.y());
            sec.set("z", npc.z());
            sec.set("yaw", npc.yaw());
            sec.set("pitch", npc.pitch());

            if (npc.hasSkin() || npc.skinSource() != null) {
                sec.set("skin.source", npc.skinSource());
                sec.set("skin.value", npc.skinValue());
                sec.set("skin.signature", npc.skinSignature());
            }

            sec.set("lookClose", npc.lookClose());
            sec.set("lookDistance", npc.lookDistance());
            sec.set("scale", npc.scale());
            sec.set("glowing", npc.glowing());

            if (!npc.equipment().isEmpty()) {
                ConfigurationSection equipSec = sec.createSection("equipment");
                for (Map.Entry<EquipmentSlot, ItemStack> entry : npc.equipment().entrySet()) {
                    equipSec.set(entry.getKey().name(), entry.getValue());
                }
            }

            sec.set("clickActions", npc.clickActions());
            sec.set("cooldownMs", npc.cooldownMs());
            sec.set("pose", npc.pose().name());
            sec.set("seatYOffset", npc.seatYOffset());
            sec.set("loopAnimation", npc.loopAnimation().name());
            sec.set("loopIntervalTicks", npc.loopIntervalTicks());
            sec.set("animateOnClick", npc.animateOnClick());
        }

        try {
            yaml.save(file);
        } catch (IOException e) {
            plugin.getLogger().severe("Failed to save npcs.yml: " + e.getMessage());
        }
    }
}
