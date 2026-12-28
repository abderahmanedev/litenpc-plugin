package dev.litenpc.manager;

import dev.litenpc.model.LiteNpc;
import dev.litenpc.model.NpcData;
import dev.litenpc.spatial.SpatialChunkIndex;
import dev.litenpc.storage.NpcStorage;
import dev.litenpc.util.TextUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

/**
 * Central registry for all LiteNPC instances, backed by O(1) ID lookup,
 * O(1) entityId lookup, and O(1) spatial chunk indexing.
 */
public final class NpcManager {

    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final Pattern NON_SLUG_CHARS = Pattern.compile("[^a-z0-9_]");
    private static final Pattern MULTI_UNDERSCORE = Pattern.compile("_+");
    private static final int MAX_ID_LENGTH = 32;

    private final Map<String, LiteNpc> npcsById = new ConcurrentHashMap<>();
    private final Map<Integer, LiteNpc> npcsByEntityId = new ConcurrentHashMap<>();
    private final SpatialChunkIndex spatialIndex = new SpatialChunkIndex();
    private final NpcStorage storage;

    public NpcManager(@NotNull NpcStorage storage) {
        this.storage = storage;
    }

    public void loadFromDisk() {
        clearMemory();
        List<NpcData> loaded = storage.loadAll();
        for (NpcData data : loaded) {
            LiteNpc npc = new LiteNpc(data);
            String key = normalizeId(data.id());
            npcsById.put(key, npc);
            npcsByEntityId.put(npc.entityId(), npc);
            spatialIndex.add(npc);
        }
    }

    public void saveAsync() {
        storage.markDirtyAndScheduleSave(this::snapshotData);
    }

    public void saveSync() {
        storage.saveSync(snapshotData());
    }

    @NotNull
    public LiteNpc create(@NotNull NpcData data) {
        String key = normalizeId(data.id());
        if (npcsById.containsKey(key)) {
            throw new IllegalArgumentException("NPC with id '" + data.id() + "' already exists.");
        }
        LiteNpc npc = new LiteNpc(data);
        npcsById.put(key, npc);
        npcsByEntityId.put(npc.entityId(), npc);
        spatialIndex.add(npc);
        saveAsync();
        return npc;
    }

    @Nullable
    public LiteNpc remove(@NotNull String id) {
        LiteNpc removed = npcsById.remove(normalizeId(id));
        if (removed == null) {
            return null;
        }
        npcsByEntityId.remove(removed.entityId());
        spatialIndex.remove(removed, removed.chunkKey());
        saveAsync();
        return removed;
    }

    @Nullable
    public LiteNpc update(@NotNull String id, @NotNull UnaryOperator<NpcData> updater) {
        LiteNpc npc = getById(id);
        if (npc == null) {
            return null;
        }
        long oldChunkKey = npc.chunkKey();
        NpcData updatedData = updater.apply(npc.data());
        npc.updateData(updatedData);
        spatialIndex.relocate(npc, oldChunkKey, npc.chunkKey());
        saveAsync();
        return npc;
    }

    @Nullable
    public LiteNpc getById(@NotNull String id) {
        return npcsById.get(normalizeId(id));
    }

    /**
     * Resolves an NPC by exact ID (case-insensitive) or by stripped display name (case-insensitive).
     */
    @Nullable
    public LiteNpc resolveByIdOrName(@NotNull String query) {
        LiteNpc exact = getById(query);
        if (exact != null) {
            return exact;
        }
        String strippedQuery = TextUtil.stripColors(query);
        if (strippedQuery.isEmpty()) {
            return null;
        }
        for (LiteNpc npc : npcsById.values()) {
            String strippedName = TextUtil.stripColors(npc.data().name());
            if (strippedName.equalsIgnoreCase(strippedQuery)) {
                return npc;
            }
            if (!npc.data().displayLines().isEmpty()) {
                String firstLine = TextUtil.stripColors(npc.data().displayLines().getFirst());
                if (firstLine.equalsIgnoreCase(strippedQuery)) {
                    return npc;
                }
            }
        }
        return null;
    }

    /**
     * Generates a clean, unique slug ID from a possibly colored/spaced/Unicode display name.
     * Examples: "abdou dz" -> "abdou_dz" (or "abdou_dz_2"), pure Arabic/symbols -> "npc_1", "npc_2", ...
     */
    @NotNull
    public String generateUniqueId(@NotNull String displayName) {
        return generateUniqueId(displayName, npcsById::containsKey);
    }

    @NotNull
    public static String generateUniqueId(
            @NotNull String displayName,
            @NotNull java.util.function.Predicate<String> idExists
    ) {
        String plain = TextUtil.stripColors(displayName).toLowerCase(Locale.ROOT);
        String underscored = WHITESPACE.matcher(plain).replaceAll("_");
        String cleaned = NON_SLUG_CHARS.matcher(underscored).replaceAll("");
        cleaned = MULTI_UNDERSCORE.matcher(cleaned).replaceAll("_");
        cleaned = cleaned.replaceAll("^_+|_+$", "");

        if (cleaned.isEmpty()) {
            int counter = 1;
            while (true) {
                String candidate = "npc_" + counter;
                if (!idExists.test(candidate)) {
                    return candidate;
                }
                counter++;
            }
        }

        String base = cleaned.length() > MAX_ID_LENGTH ? cleaned.substring(0, MAX_ID_LENGTH) : cleaned;
        base = base.replaceAll("_+$", "");
        if (base.isEmpty()) {
            base = "npc";
        }

        if (!idExists.test(base)) {
            return base;
        }

        int suffix = 2;
        while (true) {
            String suffixStr = "_" + suffix;
            int maxBaseLen = Math.max(1, MAX_ID_LENGTH - suffixStr.length());
            String trimmedBase = base.length() > maxBaseLen ? base.substring(0, maxBaseLen) : base;
            String candidate = trimmedBase + suffixStr;
            if (!idExists.test(candidate)) {
                return candidate;
            }
            suffix++;
        }
    }

    @Nullable
    public LiteNpc getByEntityId(int entityId) {
        return npcsByEntityId.get(entityId);
    }

    @NotNull
    public Collection<LiteNpc> getAll() {
        return Collections.unmodifiableCollection(npcsById.values());
    }

    @NotNull
    public Set<String> getIds() {
        return Collections.unmodifiableSet(npcsById.keySet());
    }

    @NotNull
    public SpatialChunkIndex spatialIndex() {
        return spatialIndex;
    }

    public int count() {
        return npcsById.size();
    }

    public void clearMemory() {
        npcsById.clear();
        npcsByEntityId.clear();
        spatialIndex.clear();
    }

    private List<NpcData> snapshotData() {
        List<NpcData> list = new ArrayList<>(npcsById.size());
        for (LiteNpc npc : npcsById.values()) {
            list.add(npc.data());
        }
        return list;
    }

    public static String normalizeId(@NotNull String id) {
        return id.toLowerCase(Locale.ROOT);
    }
}
