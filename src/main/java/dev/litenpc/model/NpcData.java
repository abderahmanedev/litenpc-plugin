package dev.litenpc.model;

import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Compact immutable-friendly configuration model for a packet-based NPC.
 */
public record NpcData(
        @NotNull String id,
        @NotNull String name,
        @NotNull List<String> displayLines,
        @NotNull String world,
        double x,
        double y,
        double z,
        float yaw,
        float pitch,
        @Nullable String skinValue,
        @Nullable String skinSignature,
        @Nullable String skinSource,
        boolean lookClose,
        double lookDistance,
        double scale,
        boolean glowing,
        @NotNull Map<EquipmentSlot, ItemStack> equipment,
        @NotNull List<String> clickActions,
        long cooldownMs,
        @NotNull NpcPose pose,
        double seatYOffset,
        @NotNull NpcAnimation loopAnimation,
        int loopIntervalTicks,
        boolean animateOnClick
) {
    public static final double DEFAULT_SEAT_Y_OFFSET = -0.55;
    public static final int DEFAULT_LOOP_INTERVAL_TICKS = 60;
    public static final int MIN_LOOP_INTERVAL_TICKS = 10;

    public NpcData {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(world, "world");

        displayLines = displayLines == null ? List.of() : List.copyOf(displayLines);
        clickActions = clickActions == null ? List.of() : List.copyOf(clickActions);

        if (equipment == null || equipment.isEmpty()) {
            equipment = Collections.emptyMap();
        } else {
            EnumMap<EquipmentSlot, ItemStack> copy = new EnumMap<>(EquipmentSlot.class);
            for (Map.Entry<EquipmentSlot, ItemStack> entry : equipment.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null && !entry.getValue().getType().isAir()) {
                    copy.put(entry.getKey(), entry.getValue().clone());
                }
            }
            equipment = Collections.unmodifiableMap(copy);
        }

        if (lookDistance <= 0) {
            lookDistance = 8.0;
        }
        if (scale <= 0) {
            scale = 1.0;
        }
        if (cooldownMs < 0) {
            cooldownMs = 0;
        }
        if (pose == null) {
            pose = NpcPose.STANDING;
        }
        if (!Double.isFinite(seatYOffset)) {
            seatYOffset = DEFAULT_SEAT_Y_OFFSET;
        }
        if (loopAnimation == null) {
            loopAnimation = NpcAnimation.NONE;
        }
        if (loopIntervalTicks < MIN_LOOP_INTERVAL_TICKS) {
            loopIntervalTicks = MIN_LOOP_INTERVAL_TICKS;
        }
    }

    public boolean hasSkin() {
        return skinValue != null && !skinValue.isEmpty() && skinSignature != null && !skinSignature.isEmpty();
    }

    public int chunkX() {
        return ((int) Math.floor(x)) >> 4;
    }

    public int chunkZ() {
        return ((int) Math.floor(z)) >> 4;
    }

    public Builder toBuilder() {
        return new Builder(this);
    }

    public static Builder builder(String id, String world, double x, double y, double z) {
        return new Builder(id, world, x, y, z);
    }

    public static final class Builder {
        private String id;
        private String name;
        private List<String> displayLines = List.of();
        private String world;
        private double x;
        private double y;
        private double z;
        private float yaw;
        private float pitch;
        private String skinValue;
        private String skinSignature;
        private String skinSource;
        private boolean lookClose;
        private double lookDistance = 8.0;
        private double scale = 1.0;
        private boolean glowing;
        private Map<EquipmentSlot, ItemStack> equipment = new EnumMap<>(EquipmentSlot.class);
        private List<String> clickActions = List.of();
        private long cooldownMs = 300L;
        private NpcPose pose = NpcPose.STANDING;
        private double seatYOffset = DEFAULT_SEAT_Y_OFFSET;
        private NpcAnimation loopAnimation = NpcAnimation.NONE;
        private int loopIntervalTicks = DEFAULT_LOOP_INTERVAL_TICKS;
        private boolean animateOnClick = true;

        private Builder(String id, String world, double x, double y, double z) {
            this.id = id;
            this.name = id;
            this.world = world;
            this.x = x;
            this.y = y;
            this.z = z;
        }

        private Builder(NpcData source) {
            this.id = source.id;
            this.name = source.name;
            this.displayLines = source.displayLines;
            this.world = source.world;
            this.x = source.x;
            this.y = source.y;
            this.z = source.z;
            this.yaw = source.yaw;
            this.pitch = source.pitch;
            this.skinValue = source.skinValue;
            this.skinSignature = source.skinSignature;
            this.skinSource = source.skinSource;
            this.lookClose = source.lookClose;
            this.lookDistance = source.lookDistance;
            this.scale = source.scale;
            this.glowing = source.glowing;
            this.equipment = new EnumMap<>(EquipmentSlot.class);
            for (Map.Entry<EquipmentSlot, ItemStack> e : source.equipment.entrySet()) {
                this.equipment.put(e.getKey(), e.getValue().clone());
            }
            this.clickActions = source.clickActions;
            this.cooldownMs = source.cooldownMs;
            this.pose = source.pose;
            this.seatYOffset = source.seatYOffset;
            this.loopAnimation = source.loopAnimation;
            this.loopIntervalTicks = source.loopIntervalTicks;
            this.animateOnClick = source.animateOnClick;
        }

        public Builder id(String id) {
            this.id = id;
            return this;
        }

        public Builder name(String name) {
            this.name = name;
            return this;
        }

        public Builder displayLines(List<String> displayLines) {
            this.displayLines = displayLines;
            return this;
        }

        public Builder location(String world, double x, double y, double z, float yaw, float pitch) {
            this.world = world;
            this.x = x;
            this.y = y;
            this.z = z;
            this.yaw = yaw;
            this.pitch = pitch;
            return this;
        }

        public Builder skin(@Nullable String value, @Nullable String signature, @Nullable String source) {
            this.skinValue = value;
            this.skinSignature = signature;
            this.skinSource = source;
            return this;
        }

        public Builder lookClose(boolean lookClose) {
            this.lookClose = lookClose;
            return this;
        }

        public Builder lookDistance(double lookDistance) {
            this.lookDistance = lookDistance;
            return this;
        }

        public Builder scale(double scale) {
            this.scale = scale;
            return this;
        }

        public Builder glowing(boolean glowing) {
            this.glowing = glowing;
            return this;
        }

        public Builder equipment(Map<EquipmentSlot, ItemStack> equipment) {
            this.equipment = new EnumMap<>(EquipmentSlot.class);
            if (equipment != null) {
                for (Map.Entry<EquipmentSlot, ItemStack> e : equipment.entrySet()) {
                    if (e.getKey() != null && e.getValue() != null && !e.getValue().getType().isAir()) {
                        this.equipment.put(e.getKey(), e.getValue().clone());
                    }
                }
            }
            return this;
        }

        public Builder equipSlot(EquipmentSlot slot, @Nullable ItemStack item) {
            if (item == null || item.getType().isAir()) {
                this.equipment.remove(slot);
            } else {
                this.equipment.put(slot, item.clone());
            }
            return this;
        }

        public Builder clickActions(List<String> clickActions) {
            this.clickActions = clickActions;
            return this;
        }

        public Builder cooldownMs(long cooldownMs) {
            this.cooldownMs = cooldownMs;
            return this;
        }

        public Builder pose(NpcPose pose) {
            this.pose = pose;
            return this;
        }

        public Builder seatYOffset(double seatYOffset) {
            this.seatYOffset = seatYOffset;
            return this;
        }

        public Builder loopAnimation(NpcAnimation loopAnimation) {
            this.loopAnimation = loopAnimation;
            return this;
        }

        public Builder loopIntervalTicks(int loopIntervalTicks) {
            this.loopIntervalTicks = loopIntervalTicks;
            return this;
        }

        public Builder animateOnClick(boolean animateOnClick) {
            this.animateOnClick = animateOnClick;
            return this;
        }

        public NpcData build() {
            return new NpcData(
                    id, name, displayLines, world, x, y, z, yaw, pitch,
                    skinValue, skinSignature, skinSource, lookClose, lookDistance,
                    scale, glowing, equipment, clickActions, cooldownMs,
                    pose, seatYOffset, loopAnimation, loopIntervalTicks, animateOnClick
            );
        }
    }
}
