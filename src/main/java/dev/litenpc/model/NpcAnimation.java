package dev.litenpc.model;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/**
 * Supported packet-based NPC animations (one-shot, click reaction, and looping).
 */
public enum NpcAnimation {
    NONE("none"),
    SWING_MAIN_HAND("swing"),
    SWING_OFF_HAND("swing_offhand"),
    HURT("hurt"),
    CRIT("crit"),
    MAGIC_CRIT("magic_crit");

    private final String commandName;

    NpcAnimation(String commandName) {
        this.commandName = commandName;
    }

    @NotNull
    public String commandName() {
        return commandName;
    }

    @Nullable
    public static NpcAnimation fromString(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "none" -> NONE;
            case "swing", "swing_main_hand", "main_hand" -> SWING_MAIN_HAND;
            case "swing_offhand", "swing_off_hand", "offhand" -> SWING_OFF_HAND;
            case "hurt" -> HURT;
            case "crit", "critical" -> CRIT;
            case "magic_crit", "magic_critical" -> MAGIC_CRIT;
            default -> null;
        };
    }
}
