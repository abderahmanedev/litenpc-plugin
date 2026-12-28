package dev.litenpc.model;

import com.github.retrooper.packetevents.protocol.player.Equipment;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import com.github.retrooper.packetevents.protocol.player.TextureProperty;
import com.github.retrooper.packetevents.protocol.player.UserProfile;
import dev.litenpc.spatial.SpatialChunkIndex;
import dev.litenpc.util.TextUtil;
import io.github.retrooper.packetevents.util.SpigotConversionUtil;
import net.kyori.adventure.text.Component;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Runtime representation of a packet-based NPC.
 * Holds synthetic entity IDs and precomputed immutable PacketEvents render artifacts
 * so visibility ticks allocate virtually nothing.
 */
public final class LiteNpc {

    private static final AtomicInteger ENTITY_ID_GENERATOR = new AtomicInteger(1_000_000_000);

    private final int entityId;
    private final int hologramEntityId;
    private final int seatEntityId;
    private final UUID uuid;
    private final UUID hologramUuid;
    private final UUID seatUuid;
    private final String profileName;

    private volatile NpcData data;
    private volatile long chunkKey;
    private volatile Component hologramComponent;
    private volatile boolean hasHologram;
    private volatile UserProfile cachedProfile;
    private volatile List<Equipment> cachedEquipment;
    private volatile long nextLoopAnimTick;

    public LiteNpc(@NotNull NpcData data) {
        this.entityId = ENTITY_ID_GENERATOR.incrementAndGet();
        this.hologramEntityId = ENTITY_ID_GENERATOR.incrementAndGet();
        this.seatEntityId = ENTITY_ID_GENERATOR.incrementAndGet();
        this.uuid = UUID.nameUUIDFromBytes(("litenpc:npc:" + data.id()).getBytes(StandardCharsets.UTF_8));
        this.hologramUuid = UUID.nameUUIDFromBytes(("litenpc:holo:" + data.id()).getBytes(StandardCharsets.UTF_8));
        this.seatUuid = UUID.nameUUIDFromBytes(("litenpc:seat:" + data.id()).getBytes(StandardCharsets.UTF_8));
        // Always <= 16 valid characters so Minecraft clients never reject the GameProfile
        String hex = Long.toHexString(this.uuid.getMostSignificantBits());
        this.profileName = ("LNPC_" + hex).substring(0, Math.min(16, 5 + hex.length()));
        updateData(data);
    }

    public int entityId() {
        return entityId;
    }

    public int hologramEntityId() {
        return hologramEntityId;
    }

    public int seatEntityId() {
        return seatEntityId;
    }

    @NotNull
    public UUID uuid() {
        return uuid;
    }

    @NotNull
    public UUID hologramUuid() {
        return hologramUuid;
    }

    @NotNull
    public UUID seatUuid() {
        return seatUuid;
    }

    public long nextLoopAnimTick() {
        return nextLoopAnimTick;
    }

    public void setNextLoopAnimTick(long nextLoopAnimTick) {
        this.nextLoopAnimTick = nextLoopAnimTick;
    }

    @NotNull
    public String profileName() {
        return profileName;
    }

    @NotNull
    public NpcData data() {
        return data;
    }

    public long chunkKey() {
        return chunkKey;
    }

    @NotNull
    public Component hologramComponent() {
        return hologramComponent;
    }

    public boolean hasHologram() {
        return hasHologram;
    }

    @NotNull
    public UserProfile cachedProfile() {
        return cachedProfile;
    }

    @NotNull
    public List<Equipment> cachedEquipment() {
        return cachedEquipment;
    }

    public void updateData(@NotNull NpcData newData) {
        this.data = newData;
        this.chunkKey = SpatialChunkIndex.key(newData.world(), newData.chunkX(), newData.chunkZ());

        if (newData.displayLines().isEmpty()) {
            this.hologramComponent = Component.empty();
            this.hasHologram = false;
        } else {
            this.hologramComponent = TextUtil.joinLines(newData.displayLines());
            this.hasHologram = true;
        }

        List<TextureProperty> textures = newData.hasSkin()
                ? List.of(new TextureProperty("textures", newData.skinValue(), newData.skinSignature()))
                : List.of();
        this.cachedProfile = new UserProfile(this.uuid, this.profileName, textures);

        if (newData.equipment().isEmpty()) {
            this.cachedEquipment = List.of();
        } else {
            List<Equipment> equipList = new ArrayList<>(newData.equipment().size());
            for (Map.Entry<org.bukkit.inventory.EquipmentSlot, ItemStack> entry : newData.equipment().entrySet()) {
                EquipmentSlot peSlot = toPacketEquipmentSlot(entry.getKey());
                if (peSlot != null && entry.getValue() != null && !entry.getValue().getType().isAir()) {
                    equipList.add(new Equipment(peSlot, SpigotConversionUtil.fromBukkitItemStack(entry.getValue())));
                }
            }
            this.cachedEquipment = List.copyOf(equipList);
        }
    }

    private static EquipmentSlot toPacketEquipmentSlot(org.bukkit.inventory.EquipmentSlot slot) {
        return switch (slot) {
            case HAND -> EquipmentSlot.MAIN_HAND;
            case OFF_HAND -> EquipmentSlot.OFF_HAND;
            case HEAD -> EquipmentSlot.HELMET;
            case CHEST -> EquipmentSlot.CHEST_PLATE;
            case LEGS -> EquipmentSlot.LEGGINGS;
            case FEET -> EquipmentSlot.BOOTS;
            default -> null;
        };
    }
}
