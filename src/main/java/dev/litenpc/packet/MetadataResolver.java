package dev.litenpc.packet;

import org.bukkit.Bukkit;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.logging.Logger;

/**
 * Dynamically resolves Minecraft SynchedEntityData (EntityDataAccessor) integer IDs at startup
 * via reflection on Paper's Mojang-mapped runtime classes, with version-aware fallbacks.
 * Zero compile-time NMS dependency.
 */
public record MetadataResolver(
        int sharedFlagsIndex,
        int poseIndex,
        int skinLayersIndex,
        int displayTranslationIndex,
        int displayScaleIndex,
        int displayBillboardIndex,
        int displayViewRangeIndex,
        int textDisplayTextIndex,
        int textDisplayLineWidthIndex,
        int textDisplayBackgroundColorIndex,
        int textDisplayStyleFlagsIndex,
        boolean resolvedViaReflection
) {

    private static final String ENTITY_CLASS = "net.minecraft.world.entity.Entity";
    private static final String AVATAR_CLASS = "net.minecraft.world.entity.Avatar";
    private static final String PLAYER_CLASS = "net.minecraft.world.entity.player.Player";
    private static final String DISPLAY_CLASS = "net.minecraft.world.entity.Display";
    private static final String TEXT_DISPLAY_CLASS = "net.minecraft.world.entity.Display$TextDisplay";

    @NotNull
    public static MetadataResolver resolve(@Nullable Logger logger) {
        String mcVersion = safeMinecraftVersion();
        return resolve(logger, mcVersion);
    }

    @NotNull
    public static MetadataResolver resolve(@Nullable Logger logger, @NotNull String mcVersion) {
        boolean modernAvatarLayout = isAvatarLayoutVersion(mcVersion);
        int skinFallback = modernAvatarLayout ? 16 : 17;

        int[] reflectionHits = {0};

        int sharedFlags = resolveId(List.of(ENTITY_CLASS), "DATA_SHARED_FLAGS_ID", 0, reflectionHits, logger);
        int pose = resolveId(List.of(ENTITY_CLASS), "DATA_POSE", 6, reflectionHits, logger);
        int skinLayers = resolveId(
                List.of(AVATAR_CLASS, PLAYER_CLASS),
                "DATA_PLAYER_MODE_CUSTOMISATION",
                skinFallback,
                reflectionHits,
                logger
        );

        int translation = resolveId(List.of(DISPLAY_CLASS), "DATA_TRANSLATION_ID", 11, reflectionHits, logger);
        int scale = resolveId(List.of(DISPLAY_CLASS), "DATA_SCALE_ID", 12, reflectionHits, logger);
        int billboard = resolveId(List.of(DISPLAY_CLASS), "DATA_BILLBOARD_RENDER_CONSTRAINTS_ID", 15, reflectionHits, logger);
        int viewRange = resolveId(List.of(DISPLAY_CLASS), "DATA_VIEW_RANGE_ID", 17, reflectionHits, logger);

        int text = resolveId(List.of(TEXT_DISPLAY_CLASS), "DATA_TEXT_ID", 23, reflectionHits, logger);
        int lineWidth = resolveId(List.of(TEXT_DISPLAY_CLASS), "DATA_LINE_WIDTH_ID", 24, reflectionHits, logger);
        int backgroundColor = resolveId(List.of(TEXT_DISPLAY_CLASS), "DATA_BACKGROUND_COLOR_ID", 25, reflectionHits, logger);
        int styleFlags = resolveId(List.of(TEXT_DISPLAY_CLASS), "DATA_STYLE_FLAGS_ID", 27, reflectionHits, logger);

        return new MetadataResolver(
                sharedFlags,
                pose,
                skinLayers,
                translation,
                scale,
                billboard,
                viewRange,
                text,
                lineWidth,
                backgroundColor,
                styleFlags,
                reflectionHits[0] > 0
        );
    }

    /**
     * Returns true on Minecraft 1.21.9+ and 26.x+ where net.minecraft.world.entity.Avatar
     * moved DATA_PLAYER_MODE_CUSTOMISATION to index 16.
     */
    public static boolean isAvatarLayoutVersion(@Nullable String mcVersion) {
        if (mcVersion == null || mcVersion.isBlank()) {
            return false;
        }
        String[] parts = mcVersion.trim().split("\\.");
        if (parts.length == 0) {
            return false;
        }
        int major = parseLeadingInt(parts[0]);
        if (major >= 26) {
            return true;
        }
        if (major > 1) {
            return true;
        }
        if (major == 1 && parts.length >= 2) {
            int minor = parseLeadingInt(parts[1]);
            if (minor > 21) {
                return true;
            }
            if (minor == 21 && parts.length >= 3) {
                int patch = parseLeadingInt(parts[2]);
                return patch >= 9;
            }
        }
        return false;
    }

    @NotNull
    public String summary() {
        return String.format(
                "Metadata indices (%s): Entity[flags=%d, pose=%d], Avatar/Player[skinLayers=%d], "
                        + "Display[translation=%d, scale=%d, billboard=%d, viewRange=%d], "
                        + "TextDisplay[text=%d, lineWidth=%d, backgroundColor=%d, styleFlags=%d]",
                resolvedViaReflection ? "runtime reflection" : "version fallback",
                sharedFlagsIndex,
                poseIndex,
                skinLayersIndex,
                displayTranslationIndex,
                displayScaleIndex,
                displayBillboardIndex,
                displayViewRangeIndex,
                textDisplayTextIndex,
                textDisplayLineWidthIndex,
                textDisplayBackgroundColorIndex,
                textDisplayStyleFlagsIndex
        );
    }

    private static int resolveId(
            List<String> candidateClasses,
            String fieldName,
            int fallback,
            int[] reflectionHits,
            @Nullable Logger logger
    ) {
        for (String className : candidateClasses) {
            try {
                Class<?> clazz = Class.forName(className);
                Field field = findFieldHierarchy(clazz, fieldName);
                if (field == null) {
                    continue;
                }
                field.setAccessible(true);
                Object accessor = field.get(null);
                if (accessor == null) {
                    continue;
                }
                Integer id = extractAccessorId(accessor);
                if (id != null && id >= 0) {
                    reflectionHits[0]++;
                    return id;
                }
            } catch (ClassNotFoundException ignored) {
                // Try next candidate class or fallback
            } catch (Throwable t) {
                if (logger != null) {
                    logger.fine("Failed reflecting " + className + "#" + fieldName + ": " + t.getMessage());
                }
            }
        }
        return fallback;
    }

    @Nullable
    private static Field findFieldHierarchy(Class<?> startClass, String fieldName) {
        Class<?> current = startClass;
        while (current != null && current != Object.class) {
            try {
                return current.getDeclaredField(fieldName);
            } catch (NoSuchFieldException ignored) {
                current = current.getSuperclass();
            }
        }
        return null;
    }

    @Nullable
    private static Integer extractAccessorId(Object accessor) {
        Class<?> accessorClass = accessor.getClass();
        for (String methodName : new String[]{"id", "getId"}) {
            try {
                Method m = accessorClass.getMethod(methodName);
                Object val = m.invoke(accessor);
                if (val instanceof Number n) {
                    return n.intValue();
                }
            } catch (ReflectiveOperationException ignored) {
            }
        }
        try {
            Field idField = accessorClass.getDeclaredField("id");
            idField.setAccessible(true);
            Object val = idField.get(accessor);
            if (val instanceof Number n) {
                return n.intValue();
            }
        } catch (ReflectiveOperationException ignored) {
        }
        return null;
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
