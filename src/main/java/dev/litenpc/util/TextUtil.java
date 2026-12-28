package dev.litenpc.util;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Shared text formatting helper supporting both MiniMessage tags and legacy '&' color codes.
 */
public final class TextUtil {

    private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();
    private static final LegacyComponentSerializer LEGACY_AMPERSAND = LegacyComponentSerializer.legacyAmpersand();
    private static final LegacyComponentSerializer LEGACY_SECTION = LegacyComponentSerializer.legacySection();
    private static final PlainTextComponentSerializer PLAIN_TEXT = PlainTextComponentSerializer.plainText();
    private static final Pattern LEGACY_HEX_PATTERN = Pattern.compile("(?i)[&§]#[0-9a-f]{6}");
    private static final Pattern LEGACY_CODE_PATTERN = Pattern.compile("(?i)[&§][0-9a-fk-orx]");
    private static final Pattern MINIMESSAGE_TAG_PATTERN = Pattern.compile("<[^>]+>");

    private TextUtil() {
    }

    /**
     * Parses a string that may contain MiniMessage tags, '&' legacy codes, or both.
     */
    @NotNull
    public static Component parse(@NotNull String input) {
        if (input.isEmpty()) {
            return Component.empty();
        }
        if (input.indexOf('&') >= 0) {
            // If both '&' and MiniMessage tags are present, convert legacy '&' codes to MiniMessage-safe form
            if (input.indexOf('<') >= 0 && input.indexOf('>') > input.indexOf('<')) {
                Component legacy = LEGACY_AMPERSAND.deserialize(input);
                String serializedMm = MINI_MESSAGE.serialize(legacy);
                // Re-deserialize only if user mixed tags; fallback cleanly by replacing escaped tags?
                // Simpler & safer: convert '&' codes to section and only use legacy if no MiniMessage tags,
                // or convert common & codes to MiniMessage tags first.
                return MINI_MESSAGE.deserialize(convertAmpersandToMiniMessage(input));
            }
            return LEGACY_AMPERSAND.deserialize(input);
        }
        if (input.indexOf('§') >= 0) {
            return LEGACY_SECTION.deserialize(input);
        }
        return MINI_MESSAGE.deserialize(input);
    }

    @NotNull
    public static Component joinLines(@NotNull List<String> lines) {
        if (lines.isEmpty()) {
            return Component.empty();
        }
        if (lines.size() == 1) {
            return parse(lines.getFirst());
        }
        var builder = Component.text();
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) {
                builder.append(Component.newline());
            }
            builder.append(parse(lines.get(i)));
        }
        return builder.build();
    }

    /**
     * Strips MiniMessage tags and legacy '&' / '§' color codes, returning plain visible text.
     */
    @NotNull
    public static String stripColors(@NotNull String input) {
        if (input.isEmpty()) {
            return "";
        }
        String preStripped = LEGACY_HEX_PATTERN.matcher(input).replaceAll("");
        preStripped = LEGACY_CODE_PATTERN.matcher(preStripped).replaceAll("");
        try {
            String plain = PLAIN_TEXT.serialize(MINI_MESSAGE.deserialize(preStripped));
            return LEGACY_CODE_PATTERN.matcher(plain).replaceAll("").trim();
        } catch (Exception ignored) {
            return MINIMESSAGE_TAG_PATTERN.matcher(preStripped).replaceAll("").trim();
        }
    }

    private static String convertAmpersandToMiniMessage(String input) {
        StringBuilder out = new StringBuilder(input.length() + 16);
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (c == '&' && i + 1 < input.length()) {
                char code = Character.toLowerCase(input.charAt(i + 1));
                String tag = switch (code) {
                    case '0' -> "<black>";
                    case '1' -> "<dark_blue>";
                    case '2' -> "<dark_green>";
                    case '3' -> "<dark_aqua>";
                    case '4' -> "<dark_red>";
                    case '5' -> "<dark_purple>";
                    case '6' -> "<gold>";
                    case '7' -> "<gray>";
                    case '8' -> "<dark_gray>";
                    case '9' -> "<blue>";
                    case 'a' -> "<green>";
                    case 'b' -> "<aqua>";
                    case 'c' -> "<red>";
                    case 'd' -> "<light_purple>";
                    case 'e' -> "<yellow>";
                    case 'f' -> "<white>";
                    case 'k' -> "<obfuscated>";
                    case 'l' -> "<bold>";
                    case 'm' -> "<strikethrough>";
                    case 'n' -> "<underlined>";
                    case 'o' -> "<italic>";
                    case 'r' -> "<reset>";
                    default -> null;
                };
                if (tag != null) {
                    out.append(tag);
                    i++;
                    continue;
                }
            }
            out.append(c);
        }
        return out.toString();
    }
}
