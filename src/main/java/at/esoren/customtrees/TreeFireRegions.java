package at.esoren.customtrees;

import Vystorm.vystorm_core.region.Region;
import Vystorm.vystorm_core.region.RegionPriority;
import Vystorm.vystorm_core.region.RegionShape;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockSpreadEvent;

/**
 * Fire does not spread into big trees (1.53.0): 5x5 colossal trees, 10x10 world trees and the 25x25 master trees.
 * Lighting a fire there by hand stays possible; it just spreads nowhere and burns nothing of the tree.
 *
 * <p>Every such tree gets one Core region (kind {@code tree}, chunk shape over its real footprint, y from its lowest
 * root to its top) with the flag {@code fire} denied, the key Vystorm Protect publishes for fire, at the lowest region
 * priority: any other plugin asking Core gets the same answer, and an area of a protection plugin that explicitly
 * allows fire there decides instead. CustomTrees enforces it itself (Protect is not needed): spread, burning and
 * ignition by spread, lava or lightning are cancelled inside these trees. The hot path is a per-world set of chunk keys;
 * Core is only asked inside a tree's chunks. A tree's region goes when the tree is gone (none of its base blocks is wood
 * any more, checked after a timber fell or when a base block breaks) or, for master trees, with
 * {@code /customtrees master remove}. Records of 5x5 and 10x10 trees are kept in {@code fire-trees.yml}.
 */
final class TreeFireRegions {
    static final String KIND = "tree", FLAG = "fire";

    /** One protected tree: chunks of its footprint, its y range and the positions of its base (packed, see {@link MasterRegistry#pos}). */
    record Guard(String id, UUID world, String type, String species, Set<Long> chunks, int minY, int maxY, List<Long> base) {
        boolean covers(int y) { return y >= minY && y <= maxY; }
    }

    /** Whether a tree of this kind gets a region; the one place where a per-tree condition would go. */
    static boolean wanted(String type, String species) {
        return species == null || !(species.endsWith("mushroom") || species.endsWith("fungus"));
    }

    private final Map<String, Guard> guards = new LinkedHashMap<>();
    private final Map<UUID, Map<Long, List<Guard>>> index = new HashMap<>();
    private final File file;
    private final Consumer<String> log;
    /** Core's region service, or null (old Core, tests): enforcement then works on our own index alone. */
    private final org.bukkit.plugin.Plugin owner;
    private Vystorm.vystorm_core.region.RegionService regions;
    private volatile boolean enabled = true;

    TreeFireRegions(File dataFolder, Consumer<String> log, org.bukkit.plugin.Plugin owner) {
        this.file = dataFolder == null ? null : new File(dataFolder, "fire-trees.yml");
        this.log = log;
        this.owner = owner;
    }

    void regions(Vystorm.vystorm_core.region.RegionService service) { this.regions = service; }
    private volatile Vystorm.vystorm_core._parsersDebuggerEtc.debugger.DebugMessagesInterface debug = Vystorm.vystorm_core._parsersDebuggerEtc.debugger.DebugMessagesInterface.DEFAULT;
    /** Core's debug messages part (the plugin's hub); the delegating default until set. */
    void debug(Vystorm.vystorm_core._parsersDebuggerEtc.debugger.DebugMessagesInterface part) { this.debug = part; }
    private volatile Vystorm.vystorm_core.schedule.TaskGroup tasks;
    /** The plugin's task group: the tick-later check of a broken base runs on the block's region thread. */
    void tasks(Vystorm.vystorm_core.schedule.TaskGroup group) { this.tasks = group; }
    boolean enabled() { return enabled; }
    synchronized Collection<Guard> all() { return List.copyOf(guards.values()); }
    synchronized Guard get(String id) { return guards.get(id); }

    /** Switch {@code settings.fire-protect-big-trees}: off unpublishes every region and stops the enforcement. */
    synchronized void enabled(boolean on) {
        if (on == enabled) return;
        enabled = on;
        for (Guard g : guards.values()) { if (on) publish(g); else unpublish(g); }
    }

    // ------------------------------------------------------------------ hot path
    /** Whether the block lies in a protected tree (chunk set first, then the y range). */
    synchronized Guard at(UUID world, int x, int y, int z) {
        if (!enabled) return null;
        Map<Long, List<Guard>> chunks = index.get(world);
        if (chunks == null || chunks.isEmpty()) return null;
        List<Guard> list = chunks.get(MasterPlan.chunkKey(x, z));
        if (list == null) return null;
        for (Guard g : list) if (g.covers(y)) return g;
        return null;
    }

    /** Fire is denied here: inside a tree, unless a higher Core region explicitly allows fire. */
    boolean denied(Block b) {
        Guard g = at(b.getWorld().getUID(), b.getX(), b.getY(), b.getZ());
        if (g == null) return false;
        var service = regions;
        if (service == null) return true;
        try { return !service.flag(new Location(b.getWorld(), b.getX(), b.getY(), b.getZ()), FLAG, false); }
        catch (RuntimeException | LinkageError failure) { return true; }
    }

    /** Stage PROTECT: the tree's blocks do not burn away. */
    void onBurn(BlockBurnEvent e) { if (denied(e.getBlock())) e.setCancelled(true); }

    /** Stage PROTECT: fire does not spread into the tree. */
    void onSpread(BlockSpreadEvent e) {
        Material source = e.getSource().getType();
        if ((source == Material.FIRE || source == Material.SOUL_FIRE) && denied(e.getBlock())) e.setCancelled(true);
    }

    /** Stage PROTECT: no ignition by spreading fire, lava or lightning; flint and steel and fire charges still work. */
    void onIgnite(BlockIgniteEvent e) {
        var cause = e.getCause();
        if ((cause == BlockIgniteEvent.IgniteCause.SPREAD || cause == BlockIgniteEvent.IgniteCause.LAVA
                || cause == BlockIgniteEvent.IgniteCause.LIGHTNING) && denied(e.getBlock())) e.setCancelled(true);
    }

    void handleEvents(org.bukkit.plugin.Plugin plugin, Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages stages) {
        var protect = Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage.PROTECT;
        stages.handle(plugin, BlockBurnEvent.class, protect, this::onBurn);
        stages.handle(plugin, BlockSpreadEvent.class, protect, this::onSpread);
        stages.handle(plugin, BlockIgniteEvent.class, protect, this::onIgnite);
        stages.handle(plugin, org.bukkit.event.block.BlockBreakEvent.class, Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage.OBSERVE,
                e -> onBreak(plugin, e));
    }

    // ------------------------------------------------------------------ life cycle
    /** A big tree was placed: its region from the real blocks (chunks and y range); {@code base} = the sapling square. */
    Guard grown(String type, World world, String species, Collection<Block> blocks, Collection<Long> base) {
        if (!wanted(type, species) || blocks.isEmpty()) return null;
        Set<Long> chunks = new HashSet<>();
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        for (Block b : blocks) { chunks.add(MasterPlan.chunkKey(b.getX(), b.getZ())); minY = Math.min(minY, b.getY()); maxY = Math.max(maxY, b.getY()); }
        String id = type + "-" + Long.toString(System.nanoTime(), 36);
        Guard g = new Guard(id, world.getUID(), type, species, Set.copyOf(chunks), minY, maxY, List.copyOf(base));
        add(g, true);
        return g;
    }

    /** The same with the footprint already known (a 10x10 world tree collects it while it is placed). */
    Guard grown(String type, World world, String species, Set<Long> chunks, int minY, int maxY, Collection<Long> base) {
        if (!wanted(type, species) || chunks.isEmpty()) return null;
        Guard g = new Guard(type + "-" + Long.toString(System.nanoTime(), 36), world.getUID(), type, species, Set.copyOf(chunks), minY, maxY, List.copyOf(base));
        add(g, true);
        return g;
    }

    /** Whether a packed position holds wood; an unloaded chunk counts as wood (the tree is kept until it is seen gone). */
    static boolean wood(World world, long p) {
        int[] c = unpack(p);
        if (!world.isChunkLoaded(c[0] >> 4, c[2] >> 4)) return true;
        return WorldTreeGrowth.woodLike(world.getBlockAt(c[0], c[1], c[2]).getType());
    }

    /** Stage OBSERVE: a broken base block of a big tree checks, a tick later, whether the tree is gone. */
    void onBreak(org.bukkit.plugin.Plugin plugin, org.bukkit.event.block.BlockBreakEvent e) {
        Block b = e.getBlock();
        if (guards.isEmpty() || baseAt(b.getWorld().getUID(), b.getX(), b.getY(), b.getZ()) == null) return;
        World w = b.getWorld();
        Runnable later = () -> check(w.getUID(), b.getX(), b.getZ(), p -> wood(w, p));
        var group = tasks;
        if (group != null) group.region(b.getLocation(), later);
        else later.run();
    }

    /** A master tree (its record decides; not saved here). */
    Guard master(MasterRegistry.Entry e) {
        if (!wanted("master", e.species)) return null;
        Set<Long> chunks = new HashSet<>();
        for (int x = e.minX >> 4; x <= e.maxX >> 4; x++) for (int z = e.minZ >> 4; z <= e.maxZ >> 4; z++) chunks.add(((long) x << 32) | (z & 0xFFFFFFFFL));
        Guard g = new Guard("master-" + e.id, e.world, "master", e.species, Set.copyOf(chunks), e.minY, e.maxY, List.of());
        add(g, false);
        return g;
    }

    synchronized void add(Guard g, boolean save) {
        Guard old = guards.put(g.id(), g);
        if (old != null) unindex(old);
        Map<Long, List<Guard>> chunks = index.computeIfAbsent(g.world(), w -> new HashMap<>());
        for (long c : g.chunks()) chunks.computeIfAbsent(c, k -> new ArrayList<>(1)).add(g);
        if (enabled) publish(g);
        if (save) save();
    }

    synchronized void remove(String id) {
        Guard g = guards.remove(id);
        if (g == null) return;
        unindex(g);
        unpublish(g);
        if (!g.type().equals("master")) save();
    }

    private void unindex(Guard g) {
        Map<Long, List<Guard>> chunks = index.get(g.world());
        if (chunks == null) return;
        for (long c : g.chunks()) {
            List<Guard> list = chunks.get(c);
            if (list == null) continue;
            list.removeIf(x -> x.id().equals(g.id()));
            if (list.isEmpty()) chunks.remove(c);
        }
    }

    /**
     * After a timber fell or a broken base block: trees in that chunk whose base holds no wood any more lose their
     * region. {@code wood} answers whether a packed position is still wood (loaded chunks only).
     */
    synchronized void check(UUID world, int x, int z, java.util.function.LongPredicate wood) {
        Map<Long, List<Guard>> chunks = index.get(world);
        if (chunks == null) return;
        List<Guard> list = chunks.get(MasterPlan.chunkKey(x, z));
        if (list == null) return;
        for (Guard g : List.copyOf(list)) {
            if (g.type().equals("master") || g.base().isEmpty()) continue;
            boolean standing = false;
            for (long p : g.base()) if (wood.test(p)) { standing = true; break; }
            if (!standing) { remove(g.id()); debug.low("Fire protection of the " + g.type() + " tree " + g.id() + " ended: the tree is gone."); }
        }
    }

    /** The guard whose base contains this position, or null. */
    synchronized Guard baseAt(UUID world, int x, int y, int z) {
        Guard g = at(world, x, y, z);
        if (g == null) return null;
        long p = MasterRegistry.pos(x, y, z);
        for (Guard c : index.get(world).get(MasterPlan.chunkKey(x, z))) if (c.base().contains(p)) return c;
        return null;
    }

    // ------------------------------------------------------------------ Core regions
    private void publish(Guard g) {
        var service = regions;
        if (service == null) return;
        try {
            RegionShape shape = new RegionShape.Chunks(g.world(), g.chunks(), g.minY(), g.maxY());
            Region r = Region.of(KIND, "customtrees." + g.id(), shape).withPriority(RegionPriority.DEFAULT)
                    .withFlags(Map.of(FLAG, false)).withAttributes(Map.of("plugin", "CustomTrees", "tree", g.type(), "species", String.valueOf(g.species())));
            service.register(owner, r);
        } catch (RuntimeException | LinkageError failure) {
            log.accept("The fire region of tree " + g.id() + " could not be published in Core (" + failure + "); CustomTrees still keeps fire out itself.");
        }
    }

    private void unpublish(Guard g) {
        var service = regions;
        if (service == null) return;
        try { service.unregister(KIND, "customtrees." + g.id()); } catch (RuntimeException | LinkageError ignored) { }
    }

    // ------------------------------------------------------------------ file (5x5 and 10x10 trees)
    synchronized void load() {
        if (file == null || !file.isFile()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        var trees = y.getConfigurationSection("trees");
        if (trees == null) return;
        for (String id : trees.getKeys(false)) {
            try {
                var s = trees.getConfigurationSection(id);
                Set<Long> chunks = new HashSet<>();
                for (String c : s.getString("chunks", "").split(";")) if (!c.isBlank()) chunks.add(Long.parseLong(c, 36));
                List<Long> base = new ArrayList<>();
                for (String c : s.getString("base", "").split(";")) if (!c.isBlank()) base.add(Long.parseLong(c, 36));
                add(new Guard(id, UUID.fromString(s.getString("world")), s.getString("type", "tree"), s.getString("species"), Set.copyOf(chunks),
                        s.getInt("min-y"), s.getInt("max-y"), List.copyOf(base)), false);
            } catch (RuntimeException broken) {
                log.accept("fire-trees.yml: tree " + id + " is unreadable (" + broken.getMessage() + "); it stays without fire protection.");
            }
        }
    }

    synchronized void save() {
        if (file == null) return;
        YamlConfiguration y = new YamlConfiguration();
        y.options().setHeader(List.of("Big trees (5x5 and 10x10) that fire does not spread into (CustomTrees 1.53.0). Written by the plugin."));
        for (Guard g : guards.values()) {
            if (g.type().equals("master")) continue;
            String p = "trees." + g.id() + ".";
            y.set(p + "world", g.world().toString()); y.set(p + "type", g.type()); y.set(p + "species", g.species());
            y.set(p + "min-y", g.minY()); y.set(p + "max-y", g.maxY());
            y.set(p + "chunks", String.join(";", g.chunks().stream().map(c -> Long.toString(c, 36)).toList()));
            y.set(p + "base", String.join(";", g.base().stream().map(c -> Long.toString(c, 36)).toList()));
        }
        try {
            file.getParentFile().mkdirs();
            File tmp = new File(file.getParentFile(), file.getName() + ".tmp");
            Files.writeString(tmp.toPath(), y.saveToString(), StandardCharsets.UTF_8);
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException failure) {
            log.accept("fire-trees.yml could not be written: " + failure.getMessage());
        }
    }

    /** Unpacks a position of {@link MasterRegistry#pos}: x, y, z. */
    static int[] unpack(long p) {
        int x = (int) (p >> 38), z = (int) ((p << 26) >> 38), y = (int) ((p << 52) >> 52);
        return new int[]{x, y, z};
    }
}
