package at.esoren.customtrees;

import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.Location;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Forest regrowth ({@code regrowth.*}): a felled wild tree that was not replanted by the player gets new saplings on
 * its old trunk spots after a delay – one or 2x2 for small trees, a 3x3 or 5x5 square for giants and colossi, so they
 * can grow back to their size. Pending plantings are kept in {@code regrowth.yml} and survive restarts; a spot that is
 * no longer free (someone built there) is dropped. Server thread.
 */
final class ForestRegrowth {
    /** One pending planting: world, packed trunk spots ({@link TimberScanner#pack}), sapling and when it is due. */
    record Pending(UUID world, List<Long> spots, Material sapling, long due) {}

    /** Settings from {@code regrowth} in config.yml. */
    record Options(boolean enabled, long delayMillis, double chance, List<String> worlds, boolean smallTrees) {
        static Options read(FileConfiguration config) {
            ConfigurationSection s = config.getConfigurationSection("regrowth");
            if (s == null) return new Options(true, 20 * 60_000L, 1.0, WorldScope.worlds(config, "regrowth"), true);
            int minutes = Math.clamp(s.getInt("delay-minutes", 20), 1, 7 * 24 * 60);
            List<String> worlds = WorldScope.worlds(config, "regrowth");
            return new Options(s.getBoolean("enabled", true), minutes * 60_000L, Math.clamp(s.getDouble("chance", 1.0), 0.0, 1.0),
                    worlds, s.getBoolean("small-trees", true));
        }
        boolean allows(World world) { return enabled && (worlds.isEmpty() || worlds.contains(world.getName().toLowerCase(Locale.ROOT))); }
    }

    static final int MAX_PENDING = 5000;

    private final CustomTreesPlugin plugin;
    private final Path file;
    /** Written by timber fells (region threads), the cancel button (player thread) and the timer (global thread). */
    private final List<Pending> pending = new java.util.concurrent.CopyOnWriteArrayList<>();
    /** Plantings handed to their region's thread and not answered yet (Folia; on Paper they run at once). */
    private final Set<Pending> inFlight = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private Options options;
    private BukkitTask task;
    private final java.util.concurrent.atomic.AtomicLong planted = new java.util.concurrent.atomic.AtomicLong();
    private final boolean healthy;

    ForestRegrowth(CustomTreesPlugin plugin) {
        this.plugin = plugin;
        this.file = plugin.getDataFolder().toPath().resolve("regrowth.yml");
        this.options = Options.read(plugin.getConfig());
        var yaml = CustomTreesPlugin.loadData(plugin.core().data().yaml(), file, plugin.getLogger());
        healthy = yaml != null;
        if (healthy) pending.addAll(parse(yaml, plugin.debug()));
    }

    void start() { task = CustomTreesPlugin.tasks(plugin).timer(200L, 200L, this::tick); }

    void stop() {
        if (task != null) task.cancel();
        task = null;
        save();
    }

    void offerCancel(org.bukkit.entity.Player player) {
        if (pending.isEmpty()) return;
        Pending stump;
        try { stump = pending.getLast(); } catch (java.util.NoSuchElementException gone) { return; }
        var lang = plugin.lang();
        plugin.core().compat().platform().sendMessage(player, lang.component(player, "regrowth.queued")
                .append(net.kyori.adventure.text.Component.space()).append(plugin.core().message().chat().button(
                        lang.ref("regrowth.cancel"), lang.ref("regrowth.cancel"), "customtrees.timber", p -> {
                            if (!p.getUniqueId().equals(player.getUniqueId()) || !p.getWorld().getUID().equals(stump.world())
                                    || !pending.contains(stump)) return;
                            for (long spot : stump.spots()) {
                                var at = new org.bukkit.Location(p.getWorld(), TimberScanner.x(spot), TimberScanner.y(spot), TimberScanner.z(spot));
                                if (!at.getWorld().isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4)
                                        || plugin.gardens() != null && !plugin.gardens().may(p, at.getBlock(), "BUILD")
                                        || !CustomTreesPlugin.flags(plugin).allowedOrTell(TreeFlags.Key.TREE_REGROWTH, p, at)
                                        || !CustomTreesPlugin.flags(plugin).allowedOrTell(TreeFlags.Key.TIMBER, p, at)) return;
                            }
                            if (pending.remove(stump)) { saveLater(); lang.send(p, "regrowth.cancelled"); }
                        })));
    }

    void apply(FileConfiguration config) { options = Options.read(config); }

    boolean healthy() { return healthy; }

    String status() { return "regrowth: enabled=" + options.enabled() + ", pending=" + pending.size() + ", planted=" + planted.get(); }

    /**
     * Remembers a felled tree. {@code size} is the size class, {@code logs} the packed log positions of the tree,
     * {@code log} its wood. Returns true when a planting was queued.
     */
    boolean felled(World world, TimberOptions.SizeClass size, Collection<Long> logs, Material log, boolean replantedByPlayer) {
        if (!healthy || replantedByPlayer || world == null || !options.allows(world)) return false;
        if (size == TimberOptions.SizeClass.SMALL && !options.smallTrees()) return false;
        Material sapling = TimberReplant.sapling(log);
        List<Long> spots = spots(logs);
        if (sapling == null || spots.isEmpty() || pending.size() >= MAX_PENDING) return false;
        for (long spot : spots) if (!regrowthAllowed(world, spot)) return false;
        if (options.chance() < 1.0 && ThreadLocalRandom.current().nextDouble() >= options.chance()) return false;
        pending.add(new Pending(world.getUID(), spots, sapling, System.currentTimeMillis() + options.delayMillis()));
        saveLater();
        return true;
    }

    /**
     * Where saplings go: the lowest log layer when it is a filled square of side 1, 2, 3 or 5 (single, 2x2, giant,
     * colossus); otherwise the single log nearest to the layer's centre for side up to 2, else nothing.
     */
    static List<Long> spots(Collection<Long> logs) {
        if (logs == null || logs.isEmpty()) return List.of();
        int minY = Integer.MAX_VALUE;
        for (long pos : logs) minY = Math.min(minY, TimberScanner.y(pos));
        List<Long> bottom = new ArrayList<>();
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (long pos : logs) {
            if (TimberScanner.y(pos) != minY || bottom.contains(pos)) continue;
            bottom.add(pos);
            minX = Math.min(minX, TimberScanner.x(pos)); maxX = Math.max(maxX, TimberScanner.x(pos));
            minZ = Math.min(minZ, TimberScanner.z(pos)); maxZ = Math.max(maxZ, TimberScanner.z(pos));
        }
        int side = maxX - minX + 1;
        boolean square = side == maxZ - minZ + 1 && bottom.size() == side * side;
        if (square && (side == 1 || side == 2 || side == 3 || side == 5)) return List.copyOf(bottom);
        List<Long> core = trunkCore(logs, minY);
        if (!core.isEmpty()) return core;
        if (side > 5 || maxZ - minZ + 1 > 5) return List.of();
        double cx = (minX + maxX) / 2.0, cz = (minZ + maxZ) / 2.0;
        long best = bottom.getFirst();
        double bestDist = Double.MAX_VALUE;
        for (long pos : bottom) {
            double d = Math.pow(TimberScanner.x(pos) - cx, 2) + Math.pow(TimberScanner.z(pos) - cz, 2);
            if (d < bestDist) { bestDist = d; best = pos; }
        }
        return List.of(best);
    }

    /** Lowest log layers that must hold the whole square for {@link #trunkCore}. */
    static final int CORE_LAYERS = 6;
    /** How far up {@link #trunkCore} measures the columns of a square. */
    private static final int CORE_SEARCH = 12;

    /**
     * Roots or a flare spread on the lowest layer (world-form giants and colossi, giants with a root flare): the trunk
     * is a square that is wood in each of the lowest {@link #CORE_LAYERS} layers. A full 5x5 wins, then a round 5x5
     * (corners may be missing, as on a colossus' round trunk), then a 3x3; among several squares of one size the one
     * whose columns reach highest wins, then the one nearest the middle of the lowest layer. Empty when there is none.
     */
    private static List<Long> trunkCore(Collection<Long> logs, int minY) {
        List<Set<Long>> layers = new ArrayList<>(CORE_SEARCH);
        for (int i = 0; i < CORE_SEARCH; i++) layers.add(new HashSet<>());
        for (long pos : logs) {
            int dy = TimberScanner.y(pos) - minY;
            if (dy >= 0 && dy < CORE_SEARCH) layers.get(dy).add(TimberScanner.pack(TimberScanner.x(pos), 0, TimberScanner.z(pos)));
        }
        Set<Long> bottom = layers.getFirst();
        double cx = 0, cz = 0;
        for (long column : bottom) { cx += TimberScanner.x(column) + .5; cz += TimberScanner.z(column) + .5; }
        cx /= bottom.size(); cz /= bottom.size();
        for (int shape = 0; shape < 3; shape++) {
            int k = shape < 2 ? 5 : 3;
            boolean round = shape == 1;
            long best = Long.MIN_VALUE;
            int bestHeight = -1;
            double bestDist = Double.MAX_VALUE;
            for (long corner : bottom) {
                int x0 = TimberScanner.x(corner) - (round ? 1 : 0), z0 = TimberScanner.z(corner);
                int height = 0;
                boolean trunk = true;
                for (int dx = 0; dx < k && trunk; dx++) for (int dz = 0; dz < k; dz++) {
                    if (round && (dx == 0 || dx == k - 1) && (dz == 0 || dz == k - 1)) continue;
                    int run = run(layers, x0 + dx, z0 + dz, 1);
                    if (run < CORE_LAYERS) { trunk = false; break; }
                    height += run;
                }
                if (!trunk) continue;
                double d = Math.pow(x0 + k / 2.0 - cx, 2) + Math.pow(z0 + k / 2.0 - cz, 2);
                if (height > bestHeight || height == bestHeight && d < bestDist) { bestHeight = height; bestDist = d; best = pack(x0, z0); }
            }
            if (best == Long.MIN_VALUE) continue;
            List<Long> spots = new ArrayList<>(k * k);
            for (int dx = 0; dx < k; dx++) for (int dz = 0; dz < k; dz++)
                spots.add(TimberScanner.pack(TimberScanner.x(best) + dx, minY, TimberScanner.z(best) + dz));
            return List.copyOf(spots);
        }
        return List.of();
    }

    private static long pack(int x, int z) { return TimberScanner.pack(x, 0, z); }

    /** Number of layers from the bottom in which the k x k square at (x0, z0) is all wood. */
    private static int run(List<Set<Long>> layers, int x0, int z0, int k) {
        int run = 0;
        for (Set<Long> layer : layers) {
            for (int dx = 0; dx < k; dx++) for (int dz = 0; dz < k; dz++)
                if (!layer.contains(TimberScanner.pack(x0 + dx, 0, z0 + dz))) return run;
            run++;
        }
        return run;
    }

    private void tick() {
        if (pending.isEmpty() || !options.enabled()) return; // regrowth.enabled off: pending plantings wait
        long now = System.currentTimeMillis();
        for (Pending p : pending) {
            if (p.due() > now || p.spots().isEmpty() || inFlight.contains(p)) continue;
            World world = Bukkit.getWorld(p.world());
            if (world == null || !options.allows(world)) continue; // world not loaded right now: keep it
            long first = p.spots().getFirst();
            Location place = new Location(world, TimberScanner.x(first), TimberScanner.y(first), TimberScanner.z(first));
            // The blocks belong to the region of the stump: plant there (Paper: at once on the main thread).
            inFlight.add(p);
            try {
                CustomTreesPlugin.at(plugin, place, () -> {
                    try {
                        Result result = plant(world, p);
                        if (result == Result.WAIT || !pending.remove(p)) return;
                        if (result == Result.PLANTED) planted.incrementAndGet();
                        saveLater();
                    } finally { inFlight.remove(p); }
                });
            } catch (RuntimeException closed) { inFlight.remove(p); throw closed; }
        }
    }

    enum Result { PLANTED, BLOCKED, WAIT }

    private boolean regrowthAllowed(World world, long pos) {
        return CustomTreesPlugin.flags(plugin).allowed(TreeFlags.Key.TREE_REGROWTH,
                new org.bukkit.Location(world, TimberScanner.x(pos), TimberScanner.y(pos), TimberScanner.z(pos)));
    }

    private Result plant(World world, Pending p) {
        BlockData data = p.sapling().createBlockData();
        List<Block> blocks = new ArrayList<>(p.spots().size());
        for (long pos : p.spots()) {
            int x = TimberScanner.x(pos), y = TimberScanner.y(pos), z = TimberScanner.z(pos);
            if (!world.isChunkLoaded(x >> 4, z >> 4)) return Result.WAIT;
            if (!regrowthAllowed(world, pos)) return Result.WAIT;
            Block block = world.getBlockAt(x, y, z);
            if (!block.getType().isAir() || !data.isSupported(block)) return Result.BLOCKED;
            blocks.add(block);
        }
        for (Block block : blocks) block.setBlockData(data, true);
        world.playSound(blocks.getFirst().getLocation().add(0.5, 0.5, 0.5), Sound.BLOCK_GRASS_PLACE, 0.6f, 0.9f);
        plugin.debug().low("[CustomTrees/Regrowth] Planted " + blocks.size() + "x " + p.sapling() + " at " + blocks.getFirst().getLocation().toVector());
        return Result.PLANTED;
    }

    // ------------------------------------------------------------------ storage

    static List<Pending> load(Vystorm.vystorm_core.config.YamlFilesInterface yamlFiles, Path file, Vystorm.vystorm_core._parsersDebuggerEtc.debugger.DebugMessagesInterface debug) {
        YamlConfiguration yaml = CustomTreesPlugin.loadData(yamlFiles, file, java.util.logging.Logger.getLogger("CustomTrees"));
        return yaml == null ? List.of() : parse(yaml, debug);
    }

    private static List<Pending> parse(YamlConfiguration yaml, Vystorm.vystorm_core._parsersDebuggerEtc.debugger.DebugMessagesInterface debug) {
        List<Pending> out = new ArrayList<>();
        for (Object raw : yaml.getList("pending", List.of())) {
            if (!(raw instanceof java.util.Map<?, ?> map)) continue;
            try {
                UUID world = UUID.fromString(String.valueOf(map.get("world")));
                Material sapling = Material.matchMaterial(String.valueOf(map.get("sapling")));
                long due = Long.parseLong(String.valueOf(map.get("due")));
                List<Long> spots = new ArrayList<>();
                if (map.get("spots") instanceof List<?> list) for (Object s : list) spots.add(Long.parseLong(String.valueOf(s)));
                if (sapling != null && !spots.isEmpty() && spots.size() <= 25) out.add(new Pending(world, List.copyOf(spots), sapling, due));
            } catch (RuntimeException skipped) {
                debug.mid("[CustomTrees/Regrowth] Skipped a broken entry in regrowth.yml: " + skipped);
            }
        }
        return out;
    }

    static void write(AtomicFilesInterface files, Path file, List<Pending> pending) throws IOException {
        if (pending.isEmpty()) { Files.deleteIfExists(file); return; }
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.options().setHeader(List.of("Felled trees that grow back (regrowth in config.yml). Written by CustomTrees."));
        List<java.util.Map<String, Object>> list = new ArrayList<>();
        for (Pending p : pending) {
            java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("world", p.world().toString());
            m.put("sapling", p.sapling().name());
            m.put("due", p.due());
            m.put("spots", p.spots().stream().map(String::valueOf).toList());
            list.add(m);
        }
        yaml.set("pending", list);
        Files.createDirectories(file.getParent());
        files.write(file, yaml);
    }

    /** Number of the newest list handed to the writer, and of the newest one written (under {@link #writeLock}). */
    private final java.util.concurrent.atomic.AtomicLong queued = new java.util.concurrent.atomic.AtomicLong();
    private long written;
    private final Object writeLock = new Object();

    /**
     * Writes a copy of the list on a worker thread: an atomic file write costs tens of milliseconds on some disks
     * (measured about 45 ms per felled tree on the server thread), which a fell must not pay. Writes keep their order;
     * an older copy that arrives after a newer one was written is skipped. {@link #stop()} writes synchronously.
     */
    private void saveLater() {
        List<Pending> copy = List.copyOf(pending);
        long number = queued.incrementAndGet();
        Runnable job = () -> writeCopy(copy, number);
        try { CustomTreesPlugin.tasks(plugin).async(job); }
        catch (RuntimeException | LinkageError noScheduler) { job.run(); }
    }

    private void writeCopy(List<Pending> copy, long number) {
        synchronized (writeLock) {
            if (!healthy || number <= written) return;
            try { write(plugin.core().data().files(), file, copy); written = number; }
            catch (IOException | RuntimeException failure) { plugin.debug().high("[CustomTrees/Regrowth] regrowth.yml not saved: " + failure); }
        }
    }

    private void save() {
        writeCopy(List.copyOf(pending), queued.incrementAndGet());
    }
}
