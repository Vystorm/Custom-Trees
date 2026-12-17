package at.esoren.customtrees;

import java.util.Map;
import java.util.Set;
import org.bukkit.ChunkSnapshot;
import org.bukkit.Material;

/** Snapshot-backed view; the chopped log itself is overlaid (it may be gone from the world already). */
final class TimberSnapshotView implements TimberScanner.View {
    private final Map<Long, ChunkSnapshot> chunks;
    private final Map<Long, Set<Integer>> marks;
    private final long origin;
    private final TimberScanner.Cell originCell;
    private final int minY, maxY;

    TimberSnapshotView(Map<Long, ChunkSnapshot> chunks, Map<Long, Set<Integer>> marks, long origin, TimberScanner.Cell originCell, int minY, int maxY) {
        this.chunks = chunks; this.marks = marks; this.origin = origin; this.originCell = originCell; this.minY = minY; this.maxY = maxY;
    }

    @Override
    public TimberScanner.Cell at(int x, int y, int z) {
        if (y < minY || y >= maxY) return TimberScanner.Cell.of(Material.VOID_AIR);
        if (TimberScanner.pack(x, y, z) == origin) return originCell;
        long key = TimberFeature.chunkKey(x >> 4, z >> 4);
        ChunkSnapshot snapshot = chunks.get(key);
        if (snapshot == null) return null;
        Set<Integer> marked = marks.get(key);
        return TimberFeature.cell(snapshot.getBlockData(x & 15, y, z & 15),
                marked != null && marked.contains(TreeFireGuard.pack(x, y, z)));
    }
}
