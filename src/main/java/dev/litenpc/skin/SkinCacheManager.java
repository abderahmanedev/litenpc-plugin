package dev.litenpc.skin;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.litenpc.model.SkinData;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Asynchronous skin fetcher with persistent local YAML caching (skins-cache.yml).
 * Zero main-thread blocking; deduplicates concurrent fetches for the same skin source.
 */
public final class SkinCacheManager {

    private static final Duration HTTP_TIMEOUT = Duration.ofSeconds(8);

    private final Plugin plugin;
    private final File cacheFile;
    private final HttpClient httpClient;
    private final Map<String, SkinData> cache = new ConcurrentHashMap<>();
    private final Map<String, CompletableFuture<Optional<SkinData>>> inFlight = new ConcurrentHashMap<>();
    private final AtomicBoolean dirty = new AtomicBoolean(false);
    private final AtomicBoolean saveScheduled = new AtomicBoolean(false);
    private volatile long ttlMillis;

    public SkinCacheManager(@NotNull Plugin plugin, long ttlHours) {
        this.plugin = plugin;
        this.cacheFile = new File(plugin.getDataFolder(), "skins-cache.yml");
        this.ttlMillis = ttlHours <= 0 ? 0L : ttlHours * 3_600_000L;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(HTTP_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    public void setTtlHours(long ttlHours) {
        this.ttlMillis = ttlHours <= 0 ? 0L : ttlHours * 3_600_000L;
    }

    public void load() {
        cache.clear();
        if (!cacheFile.exists()) {
            return;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(cacheFile);
        ConfigurationSection skinsSection = yaml.getConfigurationSection("skins");
        if (skinsSection == null) {
            return;
        }
        for (String key : skinsSection.getKeys(false)) {
            ConfigurationSection entry = skinsSection.getConfigurationSection(key);
            if (entry == null) {
                continue;
            }
            String value = entry.getString("value", "");
            String signature = entry.getString("signature", "");
            long fetchedAt = entry.getLong("fetchedAt", 0L);
            SkinData data = new SkinData(value, signature, fetchedAt);
            if (data.isValid()) {
                cache.put(normalizeKey(key), data);
            }
        }
    }

    @Nullable
    public SkinData getCached(@NotNull String source) {
        String key = normalizeKey(source);
        SkinData data = cache.get(key);
        if (data == null || !data.isValid()) {
            return null;
        }
        if (ttlMillis > 0 && (System.currentTimeMillis() - data.fetchedAt()) > ttlMillis) {
            return null;
        }
        return data;
    }

    /**
     * Fetches a skin asynchronously, returning cached data immediately when present.
     */
    @NotNull
    public CompletableFuture<Optional<SkinData>> fetchSkinAsync(@NotNull String source) {
        String normalized = normalizeKey(source);
        SkinData cached = getCached(normalized);
        if (cached != null) {
            return CompletableFuture.completedFuture(Optional.of(cached));
        }

        return inFlight.computeIfAbsent(normalized, key ->
                fetchFromProviders(source.trim())
                        .thenApply(opt -> {
                            opt.ifPresent(skin -> {
                                cache.put(key, skin);
                                markDirtyAndScheduleSave();
                            });
                            return opt;
                        })
                        .whenComplete((res, err) -> inFlight.remove(key))
        );
    }

    private CompletableFuture<Optional<SkinData>> fetchFromProviders(String source) {
        if (source.regionMatches(true, 0, "mineskin:", 0, 9)) {
            String id = source.substring(9).trim();
            return fetchFromMineSkin(id);
        }
        return fetchFromMojang(source).thenCompose(opt -> {
            if (opt.isPresent()) {
                return CompletableFuture.completedFuture(opt);
            }
            return fetchFromAshcon(source);
        });
    }

    private CompletableFuture<Optional<SkinData>> fetchFromMojang(String playerName) {
        String encoded = URLEncoder.encode(playerName, StandardCharsets.UTF_8);
        HttpRequest uuidReq = HttpRequest.newBuilder()
                .uri(URI.create("https://api.mojang.com/users/profiles/minecraft/" + encoded))
                .timeout(HTTP_TIMEOUT)
                .header("Accept", "application/json")
                .GET()
                .build();

        return httpClient.sendAsync(uuidReq, HttpResponse.BodyHandlers.ofString())
                .thenCompose(resp -> {
                    if (resp.statusCode() != 200 || resp.body() == null || resp.body().isEmpty()) {
                        return CompletableFuture.completedFuture(Optional.<SkinData>empty());
                    }
                    try {
                        JsonObject obj = JsonParser.parseString(resp.body()).getAsJsonObject();
                        if (!obj.has("id")) {
                            return CompletableFuture.completedFuture(Optional.<SkinData>empty());
                        }
                        String uuid = obj.get("id").getAsString();
                        return fetchMojangSessionProfile(uuid);
                    } catch (Exception ignored) {
                        return CompletableFuture.completedFuture(Optional.<SkinData>empty());
                    }
                })
                .exceptionally(ex -> Optional.empty());
    }

    private CompletableFuture<Optional<SkinData>> fetchMojangSessionProfile(String uuid) {
        return fetchJsonSkin(
                "https://sessionserver.mojang.com/session/minecraft/profile/" + uuid + "?unsigned=false",
                obj -> {
                    JsonArray props = obj.getAsJsonArray("properties");
                    if (props == null) {
                        return Optional.empty();
                    }
                    for (JsonElement elem : props) {
                        JsonObject prop = elem.getAsJsonObject();
                        if ("textures".equals(prop.get("name").getAsString())) {
                            String value = prop.get("value").getAsString();
                            String signature = prop.has("signature") ? prop.get("signature").getAsString() : "";
                            SkinData data = new SkinData(value, signature, System.currentTimeMillis());
                            return data.isValid() ? Optional.of(data) : Optional.empty();
                        }
                    }
                    return Optional.empty();
                }
        );
    }

    private CompletableFuture<Optional<SkinData>> fetchFromAshcon(String playerName) {
        String encoded = URLEncoder.encode(playerName, StandardCharsets.UTF_8);
        return fetchJsonSkin("https://api.ashcon.app/mojang/v2/user/" + encoded, obj -> {
            JsonObject textures = obj.getAsJsonObject("textures");
            JsonObject raw = textures != null ? textures.getAsJsonObject("raw") : null;
            if (raw == null) {
                return Optional.empty();
            }
            SkinData data = new SkinData(
                    raw.get("value").getAsString(),
                    raw.get("signature").getAsString(),
                    System.currentTimeMillis()
            );
            return data.isValid() ? Optional.of(data) : Optional.empty();
        });
    }

    private CompletableFuture<Optional<SkinData>> fetchFromMineSkin(String idOrUuid) {
        String encoded = URLEncoder.encode(idOrUuid, StandardCharsets.UTF_8);
        return fetchJsonSkin("https://api.mineskin.org/get/uuid/" + encoded, obj -> {
            JsonObject dataObj = obj.getAsJsonObject("data");
            JsonObject texture = dataObj != null ? dataObj.getAsJsonObject("texture") : null;
            if (texture == null) {
                return Optional.empty();
            }
            SkinData data = new SkinData(
                    texture.get("value").getAsString(),
                    texture.get("signature").getAsString(),
                    System.currentTimeMillis()
            );
            return data.isValid() ? Optional.of(data) : Optional.empty();
        });
    }

    private CompletableFuture<Optional<SkinData>> fetchJsonSkin(
            String url,
            java.util.function.Function<JsonObject, Optional<SkinData>> extractor
    ) {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(HTTP_TIMEOUT)
                .header("Accept", "application/json")
                .header("User-Agent", "LiteNPC/1.0")
                .GET()
                .build();

        return httpClient.sendAsync(req, HttpResponse.BodyHandlers.ofString())
                .<Optional<SkinData>>thenApply(resp -> {
                    if (resp.statusCode() != 200 || resp.body() == null || resp.body().isEmpty()) {
                        return Optional.empty();
                    }
                    try {
                        JsonObject obj = JsonParser.parseString(resp.body()).getAsJsonObject();
                        return extractor.apply(obj);
                    } catch (Exception ignored) {
                        return Optional.empty();
                    }
                })
                .exceptionally(ex -> Optional.empty());
    }

    private void markDirtyAndScheduleSave() {
        dirty.set(true);
        if (saveScheduled.compareAndSet(false, true)) {
            plugin.getServer().getScheduler().runTaskLaterAsynchronously(plugin, () -> {
                saveScheduled.set(false);
                if (dirty.compareAndSet(true, false)) {
                    writeToDisk();
                }
            }, 40L);
        }
    }

    public void saveSync() {
        if (dirty.compareAndSet(true, false)) {
            writeToDisk();
        }
    }

    private synchronized void writeToDisk() {
        if (!plugin.getDataFolder().exists() && !plugin.getDataFolder().mkdirs()) {
            return;
        }
        YamlConfiguration yaml = new YamlConfiguration();
        ConfigurationSection skinsSection = yaml.createSection("skins");
        for (Map.Entry<String, SkinData> entry : cache.entrySet()) {
            SkinData skin = entry.getValue();
            if (!skin.isValid()) {
                continue;
            }
            ConfigurationSection sec = skinsSection.createSection(entry.getKey());
            sec.set("value", skin.value());
            sec.set("signature", skin.signature());
            sec.set("fetchedAt", skin.fetchedAt());
        }
        try {
            yaml.save(cacheFile);
        } catch (IOException e) {
            plugin.getLogger().warning("Failed to save skins-cache.yml: " + e.getMessage());
        }
    }

    public int cachedCount() {
        return cache.size();
    }

    private static String normalizeKey(String source) {
        return source.trim().toLowerCase(Locale.ROOT);
    }
}
