package at.esoren.customtrees;

import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructurePos;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.bukkit.Material;

/**
 * Silhouette descriptors of a tree plan (from the world-form silhouette study): height, crown width over height,
 * bare length below the lowest leaves, visible crown wood share and the share of the largest leaf cluster.
 */
final class Silhouettes {
    private Silhouettes() {}

    /**
     * @param height        top of the plan (highest block + 1)
     * @param widthToHeight crown width (twice the 95th percentile leaf distance from the trunk axis) over height
     * @param bare          lowest leaves (3rd percentile of leaf heights) over height
     * @param visibleWood   crown wood surface above 15 % of the height with no leaf in its 3x3x3 neighbourhood, as a share
     * @param largestCluster share of all leaves in the largest 6-connected leaf cluster
     */
    record Descriptor(double height, double widthToHeight, double bare, double visibleWood, double largestCluster, int leaves) {}

    static Descriptor describe(Map<StructurePos, Material> plan) {
        Set<Long> leaf = new HashSet<>(), wood = new HashSet<>();
        List<int[]> leaves = new ArrayList<>();
        int top = 0;
        double sx = 0, sz = 0;
        int foot = 0;
        for (Map.Entry<StructurePos, Material> e : plan.entrySet()) {
            StructurePos p = e.getKey();
            if (p.y() < 0) continue;
            top = Math.max(top, p.y() + 1);
            if (WorldForm.leaves(e.getValue())) {
                leaf.add(key(p.x(), p.y(), p.z()));
                leaves.add(new int[]{p.x(), p.y(), p.z()});
            } else if (WorldForm.wood(e.getValue())) {
                wood.add(key(p.x(), p.y(), p.z()));
                if (p.y() == 1) { sx += p.x(); sz += p.z(); foot++; }
            }
        }
        double ax = foot == 0 ? 0 : sx / foot, az = foot == 0 ? 0 : sz / foot;
        double[] radii = new double[leaves.size()];
        int[] ys = new int[leaves.size()];
        for (int i = 0; i < leaves.size(); i++) {
            int[] l = leaves.get(i);
            radii[i] = Math.hypot(l[0] - ax, l[2] - az);
            ys[i] = l[1];
        }
        Arrays.sort(radii);
        Arrays.sort(ys);
        double width = 2 * percentile(radii, .95);
        double lowest = ys.length == 0 ? 0 : ys[Math.min(ys.length - 1, (int) (ys.length * .03))];
        // largest 6-connected leaf cluster
        Set<Long> seen = new HashSet<>();
        int largest = 0;
        for (int[] l : leaves) {
            if (!seen.add(key(l[0], l[1], l[2]))) continue;
            int n = 0;
            ArrayDeque<int[]> queue = new ArrayDeque<>();
            queue.add(l);
            while (!queue.isEmpty()) {
                int[] c = queue.poll();
                n++;
                for (int[] d : FACES) {
                    int x = c[0] + d[0], y = c[1] + d[1], z = c[2] + d[2];
                    long k = key(x, y, z);
                    if (leaf.contains(k) && seen.add(k)) queue.add(new int[]{x, y, z});
                }
            }
            largest = Math.max(largest, n);
        }
        // visible crown wood: wood surface above 15 % of the height without a leaf in the 3x3x3 block around it
        int crownWood = 0, visible = 0;
        for (long w : wood) {
            int x = (int) (w >> 42) - OFF, y = (int) ((w >> 21) & 0x1FFFFF) - OFF, z = (int) (w & 0x1FFFFF) - OFF;
            if (y < top * .15) continue;
            boolean surface = false;
            for (int[] d : FACES) if (!wood.contains(key(x + d[0], y + d[1], z + d[2]))) { surface = true; break; }
            if (!surface) continue;
            crownWood++;
            boolean near = false;
            for (int dx = -1; dx <= 1 && !near; dx++) for (int dy = -1; dy <= 1 && !near; dy++) for (int dz = -1; dz <= 1 && !near; dz++)
                if (leaf.contains(key(x + dx, y + dy, z + dz))) near = true;
            if (!near) visible++;
        }
        int n = Math.max(1, leaves.size());
        return new Descriptor(top, width / top, lowest / top, visible / (double) Math.max(1, crownWood), largest / (double) n, leaves.size());
    }

    private static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
    private static final int OFF = 1 << 19;

    private static long key(int x, int y, int z) {
        return ((long) (x + OFF) << 42) | ((long) (y + OFF) << 21) | (z + OFF);
    }

    private static double percentile(double[] sorted, double p) {
        return sorted.length == 0 ? 0 : sorted[Math.min(sorted.length - 1, (int) (sorted.length * p))];
    }
}
