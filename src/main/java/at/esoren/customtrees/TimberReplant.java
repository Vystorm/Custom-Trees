package at.esoren.customtrees;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import org.bukkit.Material;

/**
 * Replanting after a fell ({@code timber.replant}): which sapling belongs to a log and where it goes. Only small trees
 * are replanted, on the spots of their lowest logs: one sapling for a single trunk, four for a 2x2 trunk.
 */
final class TimberReplant {
    private TimberReplant() {}

    /** The sapling, propagule or fungus that grows this log or stem, or null (mushroom stems, unknown wood). */
    static Material sapling(Material log) {
        if (log == null) return null;
        String name = log.name();
        if (name.startsWith("STRIPPED_")) name = name.substring("STRIPPED_".length());
        String base;
        if (name.endsWith("_LOG")) base = name.substring(0, name.length() - 4);
        else if (name.endsWith("_WOOD")) base = name.substring(0, name.length() - 5);
        else if (name.endsWith("_STEM")) base = name.substring(0, name.length() - 5);
        else if (name.endsWith("_HYPHAE")) base = name.substring(0, name.length() - 7);
        else return null;
        return switch (base) {
            case "MANGROVE" -> Material.MANGROVE_PROPAGULE;
            case "CRIMSON" -> Material.CRIMSON_FUNGUS;
            case "WARPED" -> Material.WARPED_FUNGUS;
            default -> {
                Material sapling = Material.getMaterial(base + "_SAPLING");
                yield sapling;
            }
        };
    }

    /** Share of flowering azalea leaves from which a felled azalea tree gets a flowering bush back. */
    static final double FLOWERING_SHARE = 0.4;

    /** Leaves among the counted crown blocks. */
    static int leafCount(java.util.Map<Material, Integer> crown) {
        int n = 0;
        for (var e : crown.entrySet()) if (e.getKey().name().endsWith("_LEAVES")) n += e.getValue();
        return n;
    }

    /**
     * What an oak-wood tree is replanted with (second 1.52.0 run): an azalea tree has oak wood under azalea leaves, so the
     * crown decides. More azalea than oak leaves: an azalea bush, a flowering one when at least {@link #FLOWERING_SHARE}
     * of the azalea leaves flower; otherwise the oak sapling.
     */
    static Material oakOrAzalea(java.util.Map<Material, Integer> crown) {
        int oak = crown.getOrDefault(Material.OAK_LEAVES, 0), plain = crown.getOrDefault(Material.AZALEA_LEAVES, 0),
                flowering = crown.getOrDefault(Material.FLOWERING_AZALEA_LEAVES, 0);
        if (plain + flowering <= oak) return Material.OAK_SAPLING;
        return flowering >= FLOWERING_SHARE * (plain + flowering) ? Material.FLOWERING_AZALEA : Material.AZALEA;
    }

    /** Saplings that may sink below the lowest log to the ground (a mangrove's trunk starts high on its roots). */
    static boolean sinks(Material sapling) { return sapling == Material.MANGROVE_PROPAGULE; }

    /**
     * Height for a sapling whose spot is {@code y}: the first height from {@code y} down (at most {@code depth} below)
     * where the cell is {@code open} and {@code supported}; {@link Integer#MIN_VALUE} when a closed cell or the limit
     * comes first.
     */
    static int plantY(int y, int depth, int minY, java.util.function.IntPredicate open, java.util.function.IntPredicate supported) {
        for (int k = 0; k <= depth && y - k > minY; k++) {
            int at = y - k;
            if (!open.test(at)) return Integer.MIN_VALUE;
            if (supported.test(at)) return at;
        }
        return Integer.MIN_VALUE;
    }

    /**
     * The packed positions ({@link TimberScanner#pack}) where saplings go: the trunk logs of the lowest layer when
     * they are a single block or a 2x2 square; otherwise none (shrubs, hedges, odd trunks).
     */
    static List<Long> spots(Collection<Long> logs) {
        if (logs.isEmpty()) return List.of();
        int minY = Integer.MAX_VALUE;
        for (long pos : logs) minY = Math.min(minY, TimberScanner.y(pos));
        List<Long> bottom = new ArrayList<>();
        for (long pos : logs) if (TimberScanner.y(pos) == minY && !bottom.contains(pos)) bottom.add(pos);
        if (bottom.size() == 1) return bottom;
        if (bottom.size() != 4) return List.of();
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (long pos : bottom) {
            minX = Math.min(minX, TimberScanner.x(pos)); maxX = Math.max(maxX, TimberScanner.x(pos));
            minZ = Math.min(minZ, TimberScanner.z(pos)); maxZ = Math.max(maxZ, TimberScanner.z(pos));
        }
        return maxX - minX == 1 && maxZ - minZ == 1 ? bottom : List.of();
    }
}
