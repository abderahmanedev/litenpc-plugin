package dev.litenpc.model;

import org.jetbrains.annotations.Nullable;

/**
 * Immutable cached skin texture payload.
 *
 * @param value     Base64-encoded Mojang texture payload
 * @param signature Mojang Yggdrasil signature
 * @param fetchedAt Epoch millis when the skin was fetched
 */
public record SkinData(String value, String signature, long fetchedAt) {

    public boolean isValid() {
        return value != null && !value.isEmpty() && signature != null && !signature.isEmpty();
    }
}
