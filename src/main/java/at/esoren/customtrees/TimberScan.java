package at.esoren.customtrees;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.ChunkSnapshot;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** Chunk snapshots and CustomTrees markers around one chop, captured over a few ticks, then scanned off-thread. */
final class TimberScan {
    final Player player;
    final UUID playerId;
    final World world;
    final int ox, oy, oz;
    final TimberScanner.Cell origin;
    final ItemStack tool;
    final TimberOptions.Trigger trigger;
    int radius;
    final Map<Long, ChunkSnapshot> snapshots = new HashMap<>();
    final Map<Long, Set<Integer>> marks = new HashMap<>();
    final List<long[]> pending = new ArrayList<>();
    boolean async;
    /** Server-thread time this scan took (chunk snapshots and markers). */
    long mainNanos, mainPeakNanos;
    int mainTicks;

    TimberScan(Player player, World world, Block block, ItemStack tool, TimberOptions.Trigger trigger, int radius) {
        this.player = player;
        this.playerId = player.getUniqueId();
        this.world = world;
        this.ox = block.getX(); this.oy = block.getY(); this.oz = block.getZ();
        this.origin = TimberFeature.cell(block.getBlockData(), false);
        this.tool = tool;
        this.trigger = trigger;
        plan(radius);
    }

    void plan(int newRadius) {
        radius = newRadius;
        int reach = radius + TimberFeature.CROWN_MARGIN;
        for (int cx = (ox - reach) >> 4; cx <= (ox + reach) >> 4; cx++)
            for (int cz = (oz - reach) >> 4; cz <= (oz + reach) >> 4; cz++)
                if (!snapshots.containsKey(TimberFeature.chunkKey(cx, cz))) pending.add(new long[] {cx, cz});
    }
}
