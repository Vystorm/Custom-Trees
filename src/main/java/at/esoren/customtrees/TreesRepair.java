package at.esoren.customtrees;

import Vystorm.vystorm_core._parsersDebuggerEtc.debugger.DebugMessages;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.ChunkSnapshot;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Orientable;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

/**
 * {@code /customtrees repair [radius|loaded] [apply]}: finds and (with {@code apply}) repairs what tree replacement and
 * timber of earlier versions left in the world, in loaded chunks only (nothing is loaded or generated for it):
 * <ul>
 *   <li>snow layers floating in the air (air right below; the rings where a replaced tree's crown was, or snow left on
 *   felled leaves) - removed, stacked layers too;</li>
 *   <li>snow layers inside a tree trunk (the same upright log right below and above; the replacement tree could not
 *   place its log there) - filled with that log;</li>
 *   <li>timber fall displays no running fall owns - removed.</li>
 * </ul>
 * Lost leaves are not regrown: no record says where they were. Snapshots are taken a few per tick, the search runs off
 * the server thread, the changes go in batches with every cell checked again right before it is changed.
 */
final class TreesRepair {
    static final int DEFAULT_RADIUS = 64, MAX_RADIUS = 1024, SNAPSHOTS_PER_TICK = 8, CHANGES_PER_TICK = 2048,
            SCAN_DEPTH = 160;

    /** Read-only blocks of one chunk, in world coordinates (a chunk snapshot on the server). */
    interface Column {
        Material type(int x, int y, int z);
        /** Whether the block is an upright (axis Y) log; false for anything else. */
        boolean upright(int x, int y, int z);
        int highestY(int x, int z);
    }

    /** Cells found in one search; positions packed with {@link TimberScanner#pack}. */
    record Found(List<Long> floating, List<Long> gaps, int stackedFloating) {}

    /**
     * Searches the columns of one chunk inside the area: floating snow (counted per layer, listed by the lowest layer of
     * each stack) and snow between two equal upright logs. Pure, off the server thread.
     */
    static Found scan(Column view, int startX, int startZ, int minY, int maxY, java.util.function.IntBinaryOperator inArea) {
        List<Long> floating = new ArrayList<>(), gaps = new ArrayList<>();
        int layers = 0;
        for (int x = startX; x < startX + 16; x++) for (int z = startZ; z < startZ + 16; z++) {
            if (inArea.applyAsInt(x, z) == 0) continue;
            int top = Math.min(maxY - 1, view.highestY(x, z) + 1);
            int bottom = Math.max(minY + 1, top - SCAN_DEPTH);
            for (int y = bottom; y <= top; y++) {
                if (view.type(x, y, z) != Material.SNOW) continue;
                Material below = view.type(x, y - 1, z);
                if (TimberBlocks.air(below)) {
                    floating.add(TimberScanner.pack(x, y, z));
                    int stack = 0;
                    while (y + stack <= top && view.type(x, y + stack, z) == Material.SNOW) stack++;
                    layers += stack;
                    y += stack - 1;
                } else if (TimberBlocks.family(below) != null && view.type(x, y + 1, z) == below
                        && view.upright(x, y - 1, z) && view.upright(x, y + 1, z)) {
                    gaps.add(TimberScanner.pack(x, y, z));
                }
            }
        }
        return new Found(floating, gaps, layers);
    }

    private final CustomTreesPlugin plugin;
    private BukkitTask task;

    TreesRepair(CustomTreesPlugin plugin) { this.plugin = plugin; }

    boolean running() { return task != null; }

    void stop() { if (task != null) { task.cancel(); task = null; } }

    /** Server thread. {@code scope}: null (radius 64 around the player), a radius, or "loaded" (all loaded chunks). */
    void command(CommandSender sender, String scope, boolean apply) {
        var lang = plugin.lang();
        if (task != null) { lang.send(sender, "repair.busy"); return; }
        boolean loaded = scope != null && scope.equalsIgnoreCase("loaded");
        int radius = DEFAULT_RADIUS;
        if (scope != null && !loaded) {
            try { radius = Integer.parseInt(scope); }
            catch (NumberFormatException bad) { lang.send(sender, "repair.usage"); return; }
            if (radius < 1 || radius > MAX_RADIUS) { lang.send(sender, "repair.usage"); return; }
        }
        if (!loaded && !(sender instanceof Player)) { lang.send(sender, "repair.console"); return; }
        List<Area> areas = new ArrayList<>();
        if (loaded) {
            for (World world : Bukkit.getWorlds()) areas.add(new Area(world, 0, 0, -1));
        } else {
            Location at = ((Player) sender).getLocation();
            areas.add(new Area(at.getWorld(), at.getBlockX(), at.getBlockZ(), radius));
        }
        ArrayDeque<Chunk> chunks = new ArrayDeque<>();
        List<Area> chunkAreas = new ArrayList<>();
        for (Area area : areas) {
            if (area.radius < 0) {
                for (Chunk chunk : area.world.getLoadedChunks()) { chunks.add(chunk); chunkAreas.add(area); }
            } else {
                for (int cx = (area.x - area.radius) >> 4; cx <= (area.x + area.radius) >> 4; cx++)
                    for (int cz = (area.z - area.radius) >> 4; cz <= (area.z + area.radius) >> 4; cz++)
                        if (area.world.isChunkLoaded(cx, cz)) { chunks.add(area.world.getChunkAt(cx, cz)); chunkAreas.add(area); }
            }
        }
        int displays = 0;
        TimberFeature timber = plugin.timber();
        if (timber != null) for (Area area : areas) displays += timber.leftovers(area.world, apply, area::contains);
        int total = chunks.size(), leftoverDisplays = displays;
        lang.send(sender, "repair.started", "chunks", total);
        List<Snapshot> snapshots = new ArrayList<>(total);
        int[] index = {0};
        task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            for (int n = 0; n < SNAPSHOTS_PER_TICK && !chunks.isEmpty(); n++) {
                Chunk chunk = chunks.poll();
                Area area = chunkAreas.get(index[0]++);
                if (!chunk.isLoaded()) continue;
                snapshots.add(new Snapshot(area, chunk.getX(), chunk.getZ(), chunk.getChunkSnapshot(true, false, false)));
            }
            if (!chunks.isEmpty()) return;
            task.cancel();
            task = Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                List<Result> results = new ArrayList<>();
                for (Snapshot s : snapshots) {
                    World world = s.area.world;
                    Found found = scan(new SnapshotColumn(s.snapshot), s.cx << 4, s.cz << 4, world.getMinHeight(), world.getMaxHeight(),
                            (x, z) -> s.area.contains(x, z) ? 1 : 0);
                    if (!found.floating().isEmpty() || !found.gaps().isEmpty()) results.add(new Result(world, found));
                }
                if (!plugin.isEnabled()) return;
                Bukkit.getScheduler().runTask(plugin, () -> {
                    task = null;
                    finish(sender, results, total, leftoverDisplays, apply);
                });
            });
        }, 1, 1);
    }

    private void finish(CommandSender sender, List<Result> results, int chunks, int displays, boolean apply) {
        var lang = plugin.lang();
        int floating = 0, gaps = 0;
        for (Result r : results) { floating += r.found.stackedFloating(); gaps += r.found.gaps().size(); }
        report(sender, "repair.result", "floating", floating, "gaps", gaps, "displays", displays, "chunks", chunks);
        if (!apply) {
            if (floating + gaps + displays > 0) report(sender, "repair.dry");
            return;
        }
        ArrayDeque<Runnable> work = new ArrayDeque<>();
        int[] done = {0, 0};
        for (Result r : results) {
            for (long p : r.found.floating()) work.add(() -> done[0] += removeFloating(r.world, p));
            for (long p : r.found.gaps()) work.add(() -> done[1] += fillGap(r.world, p));
        }
        task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            for (int n = 0; n < CHANGES_PER_TICK && !work.isEmpty(); n++) {
                try { work.poll().run(); }
                catch (RuntimeException failure) { DebugMessages.mid("[CustomTrees/Repair] Cell skipped: " + failure); }
            }
            if (!work.isEmpty()) return;
            task.cancel();
            task = null;
            plugin.getLogger().info(String.format(Locale.ROOT, "Repair: %d floating snow layers removed, %d trunk gaps filled, %d leftover displays removed",
                    done[0], done[1], displays));
            report(sender, "repair.done", "floating", done[0], "gaps", done[1], "displays", displays);
        }, 1, 1);
    }

    /**
     * The result goes to the sender; a remote console (RCON, a host's web console) gets its answer only while the
     * command runs, so the later lines are written to the server log too.
     */
    private void report(CommandSender sender, String key, Object... args) {
        plugin.lang().send(sender, key, args);
        if (!(sender instanceof Player) && !(sender instanceof org.bukkit.command.ConsoleCommandSender))
            plugin.getLogger().info(plugin.lang().plain(sender, key, args));
    }

    /** The floating stack starting at {@code p}, checked again: removed when it still has air below. */
    static int removeFloating(World world, long p) {
        int x = TimberScanner.x(p), y = TimberScanner.y(p), z = TimberScanner.z(p);
        if (!world.isChunkLoaded(x >> 4, z >> 4)) return 0;
        Block below = world.getBlockAt(x, y - 1, z);
        if (!TimberBlocks.air(below.getType())) return 0;
        return TimberFeature.clearSnowAbove(below);
    }

    /** Snow between two equal upright logs, checked again: becomes that log. */
    static int fillGap(World world, long p) {
        int x = TimberScanner.x(p), y = TimberScanner.y(p), z = TimberScanner.z(p);
        if (!world.isChunkLoaded(x >> 4, z >> 4)) return 0;
        Block cell = world.getBlockAt(x, y, z), below = cell.getRelative(0, -1, 0), above = cell.getRelative(0, 1, 0);
        if (cell.getType() != Material.SNOW || TimberBlocks.family(below.getType()) == null || above.getType() != below.getType()) return 0;
        BlockData log = below.getBlockData();
        if (!(log instanceof Orientable o) || o.getAxis() != org.bukkit.Axis.Y
                || !(above.getBlockData() instanceof Orientable a) || a.getAxis() != org.bukkit.Axis.Y) return 0;
        cell.setBlockData(log, false);
        return 1;
    }

    /** A square around (x, z) with this radius, or the whole loaded world ({@code radius < 0}). */
    record Area(World world, int x, int z, int radius) {
        boolean contains(int bx, int bz) { return radius < 0 || (Math.abs(bx - x) <= radius && Math.abs(bz - z) <= radius); }
        boolean contains(Location at) { return at.getWorld() == world && contains(at.getBlockX(), at.getBlockZ()); }
    }

    private record Snapshot(Area area, int cx, int cz, ChunkSnapshot snapshot) {}

    private record Result(World world, Found found) {}

    private record SnapshotColumn(ChunkSnapshot snapshot) implements Column {
        @Override public Material type(int x, int y, int z) { return snapshot.getBlockType(x & 15, y, z & 15); }

        @Override public boolean upright(int x, int y, int z) {
            return snapshot.getBlockData(x & 15, y, z & 15) instanceof Orientable o && o.getAxis() == org.bukkit.Axis.Y;
        }

        @Override public int highestY(int x, int z) { return snapshot.getHighestBlockYAt(x & 15, z & 15); }
    }
}
