package dev.litenpc.packet;

import dev.litenpc.model.NpcAnimation;
import org.bukkit.Bukkit;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.logging.Logger;

/**
 * Dynamically resolves integer animation action IDs from Paper's Mojang-mapped
 * ClientboundAnimatePacket at startup, with safe version-aware protocol fallbacks.
 */
public record AnimationIdResolver(
        int swingMainHandId,
        int swingOffHandId,
        int criticalHitId,
        int magicCriticalHitId,
        int wakeUpId,
        boolean swingUsesDedicatedPacket,
        boolean resolvedViaReflection
) {

    private static final String ANIMATE_PACKET_CLASS = "net.minecraft.network.protocol.game.ClientboundAnimatePacket";
    private static final String SWING_PACKET_CLASS = "net.minecraft.network.protocol.game.ClientboundSwingPacket";

    @NotNull
    public static AnimationIdResolver resolve(@Nullable Logger logger) {
        return resolve(logger, safeMinecraftVersion());
    }

    @NotNull
    public static AnimationIdResolver resolve(@Nullable Logger logger, @NotNull String mcVersion) {
        boolean v26_3OrNewer = is26_3OrNewer(mcVersion);
        int[] reflectionHits = {0};

        int defaultMain = v26_3OrNewer ? -1 : 0;
        int defaultOff = v26_3OrNewer ? -1 : 3;
        int defaultCrit = v26_3OrNewer ? 1 : 4;
        int defaultMagic = v26_3OrNewer ? 2 : 5;
        int defaultWakeUp = v26_3OrNewer ? 0 : 2;

        int swingMain = resolveIntField(ANIMATE_PACKET_CLASS, "SWING_MAIN_HAND", defaultMain, reflectionHits, logger);
        int swingOff = resolveIntField(ANIMATE_PACKET_CLASS, "SWING_OFF_HAND", defaultOff, reflectionHits, logger);
        int crit = resolveIntField(ANIMATE_PACKET_CLASS, "CRITICAL_HIT", defaultCrit, reflectionHits, logger);
        int magicCrit = resolveIntField(ANIMATE_PACKET_CLASS, "MAGIC_CRITICAL_HIT", defaultMagic, reflectionHits, logger);
        int wakeUp = resolveIntField(ANIMATE_PACKET_CLASS, "WAKE_UP", defaultWakeUp, reflectionHits, logger);

        boolean hasDedicatedSwing = v26_3OrNewer || classExists(SWING_PACKET_CLASS);

        return new AnimationIdResolver(
                swingMain,
                swingOff,
                crit,
                magicCrit,
                wakeUp,
                hasDedicatedSwing,
                reflectionHits[0] > 0
        );
    }

    public int actionIdFor(@NotNull NpcAnimation anim) {
        return switch (anim) {
            case SWING_MAIN_HAND -> swingMainHandId;
            case SWING_OFF_HAND -> swingOffHandId;
            case CRIT -> criticalHitId;
            case MAGIC_CRIT -> magicCriticalHitId;
            case NONE, HURT -> -1;
        };
    }

    public static boolean is26_3OrNewer(@Nullable String mcVersion) {
        if (mcVersion == null || mcVersion.isBlank()) {
            return false;
        }
        String[] parts = mcVersion.trim().split("\\.");
        if (parts.length == 0) {
            return false;
        }
        int major = parseLeadingInt(parts[0]);
        if (major > 26) {
            return true;
        }
        if (major == 26) {
            int minor = parts.length >= 2 ? parseLeadingInt(parts[1]) : 0;
            return minor >= 3;
        }
        return false;
    }

    @NotNull
    public String summary() {
        return String.format(
                "Animation IDs (%s, swingPacket=%s): mainHand=%d, offHand=%d, crit=%d, magicCrit=%d, wakeUp=%d",
                resolvedViaReflection ? "runtime reflection" : "version fallback",
                swingUsesDedicatedPacket,
                swingMainHandId,
                swingOffHandId,
                criticalHitId,
                magicCriticalHitId,
                wakeUpId
        );
    }

    private static int resolveIntField(
            String className,
            String fieldName,
            int fallback,
            int[] reflectionHits,
            @Nullable Logger logger
    ) {
        try {
            Class<?> clazz = Class.forName(className);
            Field field = clazz.getDeclaredField(fieldName);
            if (!Modifier.isStatic(field.getModifiers())) {
                return fallback;
            }
            field.setAccessible(true);
            Object value = field.get(null);
            if (value instanceof Number n) {
                reflectionHits[0]++;
                return n.intValue();
            }
        } catch (ClassNotFoundException | NoSuchFieldException ignored) {
            // Expected on versions where the field/class was removed or not present in tests
        } catch (Throwable t) {
            if (logger != null) {
                logger.fine("Failed reflecting " + className + "#" + fieldName + ": " + t.getMessage());
            }
        }
        return fallback;
    }

    private static boolean classExists(String className) {
        try {
            Class.forName(className);
            return true;
        } catch (ClassNotFoundException ignored) {
            return false;
        }
    }

    private static int parseLeadingInt(String token) {
        int end = 0;
        while (end < token.length() && Character.isDigit(token.charAt(end))) {
            end++;
        }
        if (end == 0) {
            return 0;
        }
        try {
            return Integer.parseInt(token.substring(0, end));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String safeMinecraftVersion() {
        try {
            if (Bukkit.getServer() != null) {
                return Bukkit.getMinecraftVersion();
            }
        } catch (Throwable ignored) {
        }
        return "";
    }
}
