package dev.litenpc.spatial;

import dev.litenpc.model.LiteNpc;
import org.jetbrains.annotations.NotNull;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Spatial chunk index mapping (worldHash + chunkX/chunkZ) -> NPCs in that chunk.
 * Enables O(1) per-chunk lookups during async player visibility updates.
 */
public final class SpatialChunkIndex {

    private static final long CHUNK_MASK = 0x3FFFFFL; // 22-bit signed range (+/- 2,097,151 chunks)
    private static final long WORLD_MASK = 0xFFFFFL;  // 20-bit mixed world hash

    private final Map<Long, List<LiteNpc>> chunkMap = new ConcurrentHashMap<>();

    /**
     * Computes a compact 64-bit spatial key from world name and chunk coordinates.
     * Bits [63..44]: mixed 20-bit world hash
     * Bits [43..22]: 22-bit chunkX
     * Bits [21..0]:  22-bit chunkZ
     */
    public static long key(@NotNull String worldName, int chunkX, int chunkZ) {
        int h = worldName.hashCode();
        long worldHash = ((h ^ (h >>> 16)) & WORLD_MASK);
        return (worldHash << 44)
                | (((long) chunkX & CHUNK_MASK) << 22)
                | ((long) chunkZ & CHUNK_MASK);
    }

    public void add(@NotNull LiteNpc npc) {
        long k = npc.chunkKey();
        chunkMap.computeIfAbsent(k, ignored -> new CopyOnWriteArrayList<>()).add(npc);
    }

    public void remove(@NotNull LiteNpc npc, long chunkKey) {
        List<LiteNpc> bucket = chunkMap.get(chunkKey);
        if (bucket == null) {
            return;
        }
        bucket.remove(npc);
        if (bucket.isEmpty()) {
            chunkMap.remove(chunkKey, bucket);
        }
    }

    public void relocate(@NotNull LiteNpc npc, long oldChunkKey, long newChunkKey) {
        if (oldChunkKey == newChunkKey) {
            return;
        }
        remove(npc, oldChunkKey);
        add(npc);
    }

    @NotNull
    public List<LiteNpc> getChunkNpcs(@NotNull String worldName, int chunkX, int chunkZ) {
        List<LiteNpc> bucket = chunkMap.get(key(worldName, chunkX, chunkZ));
        return bucket != null ? bucket : Collections.emptyList();
    }

    public void clear() {
        chunkMap.clear();
    }

    public int bucketCount() {
        return chunkMap.size();
    }
}
