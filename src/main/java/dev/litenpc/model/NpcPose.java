package dev.litenpc.model;

import com.github.retrooper.packetevents.protocol.entity.pose.EntityPose;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/**
 * Supported NPC poses, including virtual-seat sitting and native Minecraft poses.
 */
public enum NpcPose {
    STANDING(EntityPose.STANDING, (byte) 0x00),
    SITTING(EntityPose.STANDING, (byte) 0x00),
    CROUCHING(EntityPose.CROUCHING, (byte) 0x02),
    SWIMMING(EntityPose.SWIMMING, (byte) 0x10),
    SLEEPING(EntityPose.SLEEPING, (byte) 0x00),
    GLIDING(EntityPose.FALL_FLYING, (byte) 0x80);

    private final EntityPose packetPose;
    private final byte sharedFlagBit;

    NpcPose(EntityPose packetPose, byte sharedFlagBit) {
        this.packetPose = packetPose;
        this.sharedFlagBit = sharedFlagBit;
    }

    @NotNull
    public EntityPose toPacketPose() {
        return packetPose;
    }

    public byte sharedFlagBit() {
        return sharedFlagBit;
    }

    @Nullable
    public static NpcPose fromString(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
