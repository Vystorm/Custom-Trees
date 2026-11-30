package at.esoren.customtrees;

import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructureAccess;
import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructurePos;
import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.TreeSpecies;
import Vystorm.vystorm_core._parsersDebuggerEtc.debugger.DebugMessages;
import Vystorm.vystorm_core.region.RegionShape;

import at.esoren.customtrees.GeneratedTreeScanner.TreeBase;
import at.esoren.customtrees.GeneratedTreeScanner.TreeRemoval;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Supplier;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.ChunkSnapshot;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Ageable;
import org.bukkit.block.data.MultipleFacing;
import org.bukkit.block.data.Orientable;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * Replaces trees after a newly generated chunk is fully visible to Bukkit, and (1.51.0) keeps part of them vanilla
 * (forest mix) and lays a little ground cover. Iris places object trees too late for an ordinary BlockPopulator on some
 * generation paths, so this pass intentionally runs a few ticks afterwards.
 *
 * <p>Safety rules: the pass only changes blocks inside chunks that were generated during this run and are still
 * untouched ({@link FreshChunks}), never inside protected Core regions, and never blocks another pass already built.
 * The base search, the mix decision and the ground cover choice run on a chunk snapshot off the main thread; the jobs
 * run on the main thread with a per-tick time budget.
 */
final class GeneratedTreeListener implements Listener {
    /** Main-thread time the replacement queue may use per tick. */
    static final long TICK_BUDGET_NANOS = 3_000_000L;
    /** Upper bound of queued replacement jobs; older jobs are dropped first. */
    static final int MAX_QUEUED_TREES = 4096;
    /** Horizontal reach of one replacement (removal plus the new crown). */
    private static final int PROTECTION_MARGIN = GeneratedTreeScanner.MAX_REMOVAL_RADIUS + 8;
    /** Chunks whose replaced trees are remembered for the spacing of neighbour chunks. */
    static final int SPACING_MEMORY_CHUNKS = 4096;

    private final CustomTreesPlugin plugin;
    private final Supplier<ActiveTreeSettings> activeSupplier;
    private final Set<ChunkKey> pending = new HashSet<>();
    private final FreshChunks fresh = new FreshChunks();
    private final ArrayDeque<Job> queue = new ArrayDeque<>();
    private final LongAdder inspectedChunks = new LongAdder();
    private final LongAdder replacedTrees = new LongAdder();
    private final LongAdder keptVanilla = new LongAdder();
    private final LongAdder keptBySpacing = new LongAdder();
    private final LongAdder naturalForms = new LongAdder();
    private final LongAdder naturalRefused = new LongAdder();
    /** CPU time of the worker part (the worker pool shares the CPU with chunk generation, so wall time says little). */
    private final LongAdder asyncNanos = new LongAdder();
    private static final java.lang.management.ThreadMXBean THREADS = java.lang.management.ManagementFactory.getThreadMXBean();

    private static long workerTime() {
        try { if (THREADS.isCurrentThreadCpuTimeSupported()) return THREADS.getCurrentThreadCpuTime(); } catch (RuntimeException | Error ignored) { }
        return System.nanoTime();
    }
    private long mainNanos, coverNanos;
    private final Map<String, Long> coverPlaced = new TreeMap<>();
    private final Map<ChunkKey, List<int[]>> replacedSpots = new LinkedHashMap<>(256, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<ChunkKey, List<int[]>> eldest) {
            return size() > SPACING_MEMORY_CHUNKS;
        }
    };
    private BukkitTask drainTask;

    GeneratedTreeListener(CustomTreesPlugin plugin, Supplier<TreeSettings> settingsSupplier) {
        this(plugin, () -> new ActiveTreeSettings(settingsSupplier.get(), BiomeGrowthProfiles.EMPTY), true);
    }

    private GeneratedTreeListener(CustomTreesPlugin plugin, Supplier<ActiveTreeSettings> activeSupplier,
            boolean activeSnapshot) {
        this.plugin = plugin;
        this.activeSupplier = activeSupplier;
    }

    static GeneratedTreeListener withActiveSettings(CustomTreesPlugin plugin,
            Supplier<ActiveTreeSettings> activeSupplier) {
        return new GeneratedTreeListener(plugin, activeSupplier, true);
    }

    /** Whether the pass has anything to do in this world: tree replacement or ground cover. */
    private static boolean passWanted(ActiveTreeSettings active, World world) {
        TreeSettings settings = active == null ? null : active.settings();
        if (settings == null || !settings.postProcessNewChunks()) return false;
        if (netherPass(active, world)) return true;
        return (settings.replaceGeneratedTrees() || active.groundCover().enabled())
                && settings.enables(world.getName(), world.getEnvironment());
    }

    /**
     * Second 1.52.0 run: in a Nether world of the enabled worlds the pass replaces huge crimson and warped fungi with
     * wild forms (nothing else: no ground cover, no trees).
     */
    static boolean netherPass(ActiveTreeSettings active, World world) {
        TreeSettings settings = active.settings();
        return world.getEnvironment() == World.Environment.NETHER && settings.replaceGeneratedTrees()
                && settings.enablesWorld(world.getName()) && active.forestMix().naturalForms()
                && (active.forms().has(GeneratedTreeScanner.WildKind.CRIMSON_FUNGUS.key) || active.forms().has(GeneratedTreeScanner.WildKind.WARPED_FUNGUS.key));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onNewChunk(ChunkLoadEvent event) {
        ActiveTreeSettings active = activeSupplier.get();
        World world = event.getWorld();
        if (!event.isNewChunk() || !passWanted(active, world)
                || placesOwnTrees(world, plugin.getConfig().getStringList("settings.skip-generator-plugins"))) {
            return;
        }

        int chunkX = event.getChunk().getX();
        int chunkZ = event.getChunk().getZ();
        ChunkKey key = new ChunkKey(world.getUID(), chunkX, chunkZ);
        fresh.generated(key, plugin.core().compat().platform().getCurrentTick());
        if (!pending.add(key)) {
            return;
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> process(key), active.settings().postProcessDelayTicks());
    }

    /**
     * Worlds whose chunk generator comes from one of {@code generatorPlugins} place their own trees (Vystorm
     * Strata builds world trees and 5×5 giants across many chunks); the pass would cut them apart.
     */
    static boolean placesOwnTrees(World world, Collection<String> generatorPlugins) {
        ChunkGenerator generator = world.getGenerator();
        if (generator == null || generatorPlugins.isEmpty()) {
            return false;
        }
        String owner;
        try {
            owner = JavaPlugin.getProvidingPlugin(generator.getClass()).getName();
        } catch (IllegalArgumentException | IllegalStateException notFromAPlugin) {
            return false;
        }
        return skipsGenerator(owner, generatorPlugins);
    }

    static boolean skipsGenerator(String owner, Collection<String> generatorPlugins) {
        for (String name : generatorPlugins) {
            if (name.equalsIgnoreCase(owner)) {
                return true;
            }
        }
        return false;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChunkUnload(ChunkUnloadEvent event) {
        fresh.forget(new ChunkKey(event.getWorld().getUID(), event.getChunk().getX(), event.getChunk().getZ()));
    }

    /**
     * Block break and place go through Core's stages, so Core decides when they run among all Vystorm plugins.
     * Both only mark the chunk as touched by a player: OBSERVE, the final outcome, never a cancelled event.
     */
    void handleBlockEvents(org.bukkit.plugin.Plugin owner, Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages stages) {
        stages.handle(owner, BlockPlaceEvent.class, Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage.OBSERVE, this::onBlockPlace);
        stages.handle(owner, BlockBreakEvent.class, Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage.OBSERVE, this::onBlockBreak);
    }

    /** Stage OBSERVE, registered in {@link #handleBlockEvents}. */
    public void onBlockPlace(BlockPlaceEvent event) {
        touched(event.getBlock());
    }

    /** Stage OBSERVE, registered in {@link #handleBlockEvents}. */
    public void onBlockBreak(BlockBreakEvent event) {
        touched(event.getBlock());
    }

    private void touched(Block block) {
        fresh.forget(ChunkKey.ofBlock(block.getWorld().getUID(), block.getX(), block.getZ()));
    }

    long inspectedChunks() {
        return inspectedChunks.sum();
    }

    long replacedTrees() {
        return replacedTrees.sum();
    }

    int queuedTrees() {
        return queue.size();
    }

    /** The forest-mix line of {@code /customtrees status}: what the pass did since the start and what it cost. */
    String status() {
        long chunks = Math.max(1, inspectedChunks.sum());
        StringBuilder cover = new StringBuilder();
        coverPlaced.forEach((kind, n) -> cover.append(cover.isEmpty() ? "" : ",").append(kind).append(':').append(n));
        return String.format(Locale.ROOT,
                "CustomTrees forest: replaced=%d, kept-vanilla=%d, kept-by-spacing=%d, natural-forms=%d (no room: %d), forms=%s, ground-cover=%s, "
                        + "main-ms-per-chunk=%.3f (trees and snapshot), cover-ms-per-chunk=%.3f, worker-cpu-ms-per-chunk=%.3f, chunks=%d",
                replacedTrees.sum(), keptVanilla.sum(), keptBySpacing.sum(), naturalForms.sum(), naturalRefused.sum(), formsLine(),
                cover.isEmpty() ? "none" : cover, mainNanos / 1e6 / chunks, coverNanos / 1e6 / chunks,
                asyncNanos.sum() / 1e6 / chunks, inspectedChunks.sum());
    }

    private void process(ChunkKey key) {
        long started = System.nanoTime();
        pending.remove(key);
        long tick = plugin.core().compat().platform().getCurrentTick();
        fresh.expire(tick);
        ActiveTreeSettings active = activeSupplier.get();
        World world = Bukkit.getWorld(key.worldId());
        if (world == null || !world.isChunkLoaded(key.chunkX(), key.chunkZ()) || !passWanted(active, world)) {
            return;
        }
        TreeSettings settings = active.settings();
        Chunk chunk = world.getChunkAt(key.chunkX(), key.chunkZ());
        if (!fresh.isFresh(key, tick, chunk.getInhabitedTime())) {
            return;
        }

        inspectedChunks.increment();
        ChunkSnapshot snapshot = chunk.getChunkSnapshot(true, true, false);
        long seed = world.getSeed();
        int minHeight = world.getMinHeight();
        int maxHeight = world.getMaxHeight();
        int startX = key.chunkX() << 4;
        int startZ = key.chunkZ() << 4;
        mainNanos += System.nanoTime() - started;
        boolean nether = netherPass(active, world);
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            long workStart = workerTime();
            SnapshotReader reader = new SnapshotReader(snapshot);
            List<Decision> trees = settings.replaceGeneratedTrees()
                    ? decide(GeneratedTreeScanner.findBases(reader, seed, startX, startZ, minHeight, maxHeight,
                            settings.scanDepth(), 1.0, nether), reader, seed, settings.replacementChance(), active.biomeProfiles(), active.forestMix())
                    : List.of();
            List<GroundCover.Placement> cover = nether ? List.of() : active.groundCover().choose(reader,
                    seed ^ ((long) key.chunkX() * 0x5DEECE66DL) ^ ((long) key.chunkZ() * 0x2545F4914F6CDD1DL) ^ 0x6C6F7765L,
                    startX, startZ, minHeight);
            asyncNanos.add(workerTime() - workStart);
            if ((trees.isEmpty() && cover.isEmpty()) || !plugin.isEnabled()) {
                return;
            }
            Bukkit.getScheduler().runTask(plugin, () -> enqueue(key, seed, trees, cover));
        });
    }

    /** One generator tree with the mix decision: replace it or leave it vanilla; {@code roll} orders the spacing. */
    record Decision(TreeBase base, String biome, boolean replace, double roll, int spacing) {
    }

    /**
     * The mix decision for every tree base of a chunk (pure; worker thread): the same per-position roll as before 1.51.0,
     * compared with the replaced share of the tree's biome. Spacing among the replaced trees follows on the main thread.
     */
    static List<Decision> decide(List<TreeBase> bases, BiomeReader biomes, long worldSeed, double replacementChance,
            BiomeGrowthProfiles profiles, ForestMix mix) {
        List<Decision> decisions = new ArrayList<>(bases.size());
        for (TreeBase base : bases) {
            StructurePos p = base.position();
            String biome = biomes.biome(p.x(), p.y(), p.z());
            BiomeGrowthProfiles.Profile profile = profiles.isEmpty() ? null : profiles.forBiome(biome);
            double chance = profile != null && profile.replacementChance() != null ? profile.replacementChance() : replacementChance;
            double roll = GeneratedTreeScanner.replacementRoll(worldSeed, p.x(), p.y(), p.z());
            decisions.add(new Decision(base, biome, roll < mix.replacedShare(biome, chance), roll, mix.spacing(biome)));
        }
        return decisions;
    }

    interface BiomeReader {
        String biome(int x, int y, int z);
    }

    List<Decision> replacementCandidates(World world, List<Decision> decisions) {
        List<Decision> chosen = new ArrayList<>();
        for (Decision decision : decisions) {
            if (decision.replace() && generationAllowed(world, decision.base().position())) chosen.add(decision);
            else keptVanilla.increment();
        }
        return chosen;
    }

    private boolean generationAllowed(World world, StructurePos pos) {
        return CustomTreesPlugin.flags(plugin).allowed(TreeFlags.Key.TREE_GENERATION,
                new org.bukkit.Location(world, pos.x(), pos.y(), pos.z()));
    }

    private void enqueue(ChunkKey key, long worldSeed, List<Decision> decisions, List<GroundCover.Placement> cover) {
        long started = System.nanoTime();
        long chunkSeed = worldSeed
                ^ ((long) key.chunkX() * 341873128712L)
                ^ ((long) key.chunkZ() * 132897987541L);
        World world = Bukkit.getWorld(key.worldId());
        if (world == null) return;
        List<Decision> chosen = replacementCandidates(world, decisions);
        if (!chosen.isEmpty()) {
            List<int[]> taken = new ArrayList<>();
            for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) {
                if (dx == 0 && dz == 0) continue;
                List<int[]> near = replacedSpots.get(new ChunkKey(key.worldId(), key.chunkX() + dx, key.chunkZ() + dz));
                if (near != null) taken.addAll(near);
            }
            int before = taken.size();
            List<ForestMix.Candidate> candidates = new ArrayList<>(chosen.size());
            for (Decision d : chosen) candidates.add(new ForestMix.Candidate(d.base().position().x(), d.base().position().z(), d.roll(), d.spacing()));
            List<Integer> kept = ForestMix.spread(candidates, taken);
            replacedSpots.put(key, new ArrayList<>(taken.subList(before, taken.size())));
            keptBySpacing.add(chosen.size() - kept.size());
            for (int index : kept) {
                Decision decision = chosen.get(index);
                StructurePos position = decision.base().position();
                long seed = chunkSeed ^ FreshChunks.pack(position.x(), position.y(), position.z());
                queue.addLast(new TreeJob(key, decision.base(), seed, decision.biome()));
            }
        }
        for (GroundCover.Placement placement : cover) queue.addLast(new CoverJob(key, placement));
        while (queue.size() > MAX_QUEUED_TREES) {
            queue.removeFirst();
        }
        if (drainTask == null) {
            drainTask = Bukkit.getScheduler().runTaskTimer(plugin, this::drain, 1L, 1L);
        }
        mainNanos += System.nanoTime() - started;
    }

    private void drain() {
        long start = System.nanoTime();
        do {
            Job job = queue.pollFirst();
            if (job == null) {
                break;
            }
            long jobStart = System.nanoTime();
            try {
                if (job instanceof TreeJob tree) replace(tree);
                else if (job instanceof CoverJob coverJob) cover(coverJob);
            } catch (RuntimeException failure) {
                DebugMessages.mid("[CustomTrees/GeneratedTreeListener] " + job + " failed: " + failure);
            }
            long spent = System.nanoTime() - jobStart;
            if (job instanceof CoverJob) coverNanos += spent; else mainNanos += spent;
        } while (System.nanoTime() - start < TICK_BUDGET_NANOS);
        if (queue.isEmpty() && drainTask != null) {
            drainTask.cancel();
            drainTask = null;
        }
    }

    private void replace(TreeJob job) {
        ActiveTreeSettings active = activeSupplier.get();
        TreeSettings settings = active == null ? null : active.settings();
        World world = Bukkit.getWorld(job.chunk().worldId());
        if (settings == null || world == null || !settings.replaceGeneratedTrees()
                || !settings.postProcessNewChunks()
                || !(settings.enables(world.getName(), world.getEnvironment()) || netherPass(active, world))) {
            return;
        }
        StructurePos base = job.base().position();
        if (!world.isChunkLoaded(base.x() >> 4, base.z() >> 4)) return;
        if (!generationAllowed(world, base)) return;
        if (job.base().wild() != null) {
            replaceWild(job, active, world);
            return;
        }
        BiomeGrowthProfiles.Profile profile = active.biomeProfiles().isEmpty() ? null : active.biomeProfiles().forBiome(job.biome());
        List<RegionShape> regions = ProtectedRegions.within(plugin.core().area().regions(), world.getUID(),
                base.x() - PROTECTION_MARGIN, base.z() - PROTECTION_MARGIN,
                base.x() + PROTECTION_MARGIN, base.z() + PROTECTION_MARGIN);
        PassAccess access = new PassAccess(world, plugin.core().compat().platform().getCurrentTick(), regions);
        TreeSpecies species = job.base().species();
        if (!access.contains(base.x(), base.y(), base.z())
                || access.isPassBlock(base.x(), base.y(), base.z())
                || TreeSpecies.fromLog(access.getType(base.x(), base.y(), base.z())) != species
                || !GeneratedTreeScanner.SOILS.contains(access.getType(base.x(), base.y() - 1, base.z()))) {
            return;
        }
        int width = trunkWidth(access, base, species);
        TreeRemoval removal = GeneratedTreeScanner.measure(access, job.base(), access::isPassBlock);
        access.removing = true;
        GeneratedTreeScanner.Removed cleared = GeneratedTreeScanner.removeCounting(access, removal, access::isPassBlock, access::wet);
        access.removing = false;
        int vanillaHearts = cleared.hearts();
        access.placed.clear();
        String key = species.name().toLowerCase(Locale.ROOT);
        TreeForms forms = active.forms();
        boolean wantsNatural = active.forestMix().naturalForms() && forms.has(key);
        boolean natural = false;
        // A mangrove's trunk stood high on its (now removed) roots: the new one starts from the swamp floor.
        StructurePos foot = species == TreeSpecies.MANGROVE ? floor(access, base) : base;
        // a few variants before the sapling form: a smaller or differently branched tree usually finds room
        for (int attempt = 0; wantsNatural && !natural && attempt < 4; attempt++) {
            Random random = new Random(job.seed() + attempt * 0x9E3779B97F4A7C15L);
            TreeForm form = forms.pick(key, job.biome(), random);
            if (form == null) break;
            natural = buildForm(access, random, form, foot, width);
            if (natural) formsBuilt.merge(key + "/" + form.id(), 1L, Long::sum);
        }
        if (wantsNatural && !natural) naturalRefused.increment();
        if (natural) {
            naturalForms.increment();
        } else if (profile == null) {
            plugin.core().structureGenerator().tree(access, new Random(job.seed()), species)
                    .buildNormal(base);
        } else {
            CoreTreeProfiles.tree(plugin.core(), access, new Random(job.seed()), species, profile)
                    .buildNormal(base);
        }
        if (species == TreeSpecies.SPRUCE && !access.changedTreeBlocks.isEmpty()) {
            SpruceGround.decorate(access, base, 4, job.seed(), settings, world::getTemperature);
        }
        decorateTrunk(access, base, job, settings, vanillaHearts, natural ? width : 1);
        // The old tree carried generator snow: the new crown gets the same thin cover on its top faces.
        if (cleared.snow() > 0) snowTop(access, world, access.placed.keySet());
        if (plugin.fireGuard() != null) plugin.fireGuard().markAll(access.changedTreeBlocks);
        replacedTrees.increment();
    }

    /**
     * Second 1.52.0 run: an azalea tree, huge mushroom or Nether fungus is replaced by a wild form of its kind (only
     * when natural forms are on and the kind has forms). Its stem, its own crown and what hangs or stands on it go first;
     * when no variant finds room, everything is put back as it was (there is no sapling form to fall back to). The rooted
     * dirt and hanging roots under an azalea and the soil stay.
     */
    private void replaceWild(TreeJob job, ActiveTreeSettings active, World world) {
        GeneratedTreeScanner.WildKind wild = job.base().wild();
        TreeForms forms = active.forms();
        if (!active.forestMix().naturalForms() || !forms.has(wild.key)) return;
        StructurePos base = job.base().position();
        List<RegionShape> regions = ProtectedRegions.within(plugin.core().area().regions(), world.getUID(),
                base.x() - PROTECTION_MARGIN, base.z() - PROTECTION_MARGIN, base.x() + PROTECTION_MARGIN, base.z() + PROTECTION_MARGIN);
        PassAccess access = new PassAccess(world, plugin.core().compat().platform().getCurrentTick(), regions);
        if (!access.contains(base.x(), base.y(), base.z()) || access.isPassBlock(base.x(), base.y(), base.z())
                || !wild.stem(access.getType(base.x(), base.y(), base.z()))
                || !wild.soils.contains(access.getType(base.x(), base.y() - 1, base.z()))) return;
        access.undo = new LinkedHashMap<>();
        TreeRemoval removal = GeneratedTreeScanner.measure(access, job.base(), access::isPassBlock);
        access.removing = true;
        GeneratedTreeScanner.Removed cleared = GeneratedTreeScanner.removeCounting(access, removal, access::isPassBlock, access::wet);
        access.removing = false;
        access.placed.clear();
        boolean natural = false;
        for (int attempt = 0; !natural && attempt < 4; attempt++) {
            Random random = new Random(job.seed() + attempt * 0x9E3779B97F4A7C15L);
            TreeForm form = forms.pick(wild.key, job.biome(), random);
            if (form == null) break;
            natural = buildForm(access, random, form, base, 1);
            if (natural) formsBuilt.merge(wild.key + "/" + form.id(), 1L, Long::sum);
        }
        if (!natural) {
            access.restore();
            naturalRefused.increment();
            return;
        }
        naturalForms.increment();
        if (cleared.snow() > 0) snowTop(access, world, access.placed.keySet());
        if (plugin.fireGuard() != null) plugin.fireGuard().markAll(access.changedTreeBlocks);
        replacedTrees.increment();
    }

    /** 2 when the base is the north-west corner of a 2x2 trunk of the same wood (vanilla mega spruce and jungle), else 1. */
    static int trunkWidth(StructureAccess access, StructurePos base, TreeSpecies species) {
        for (int[] d : new int[][] {{1, 0}, {0, 1}, {1, 1}}) {
            if (TreeSpecies.fromLog(access.getType(base.x() + d[0], base.y(), base.z() + d[1])) != species
                    || TreeSpecies.fromLog(access.getType(base.x() + d[0], base.y() + 1, base.z() + d[1])) != species) return 1;
        }
        return 2;
    }

    private String formsLine() {
        StringBuilder s = new StringBuilder();
        formsBuilt.forEach((k, n) -> s.append(s.isEmpty() ? "" : ",").append(k).append(':').append(n));
        return s.isEmpty() ? "none" : s.toString();
    }

    /** Wild forms built since the start, per species/variant (for {@code /customtrees status}). */
    private final Map<String, Long> formsBuilt = new TreeMap<>();

    /** First cell above the ground below {@code base}: down through air and water (at most 16 blocks). */
    static StructurePos floor(StructureAccess access, StructurePos base) {
        int y = base.y();
        for (int k = 0; k < 16 && access.contains(base.x(), y - 1, base.z()); k++) {
            Material below = access.getType(base.x(), y - 1, base.z());
            if (!(below.isAir() || below == Material.WATER)) break;
            y--;
        }
        return new StructurePos(base.x(), y, base.z());
    }

    /** Builds a wild form from {@code forms.yml}; false (nothing written) when one of its logs has no room. */
    private static boolean buildForm(PassAccess access, Random random, TreeForm form, StructurePos base, int width) {
        FormGenerator.Ground ground = (x, z) -> {
            for (int y = base.y() + 2; y > base.y() - 16; y--) {
                if (!access.contains(x, y, z)) return Integer.MIN_VALUE;
                Material t = access.getType(x, y, z);
                if (!(free(t) || t == Material.WATER) && !t.name().endsWith("_LEAVES")) return y;
            }
            return Integer.MIN_VALUE;
        };
        // Wood never touches another tree's wood (26-neighbourhood): touching trunks or branches would make two trees one
        // for timber and for the next replacement (found in the 1.52.0 world proof: jungle and dark forest trees merged).
        FormGenerator.Space space = (x, y, z) -> {
            if (!access.contains(x, y, z) || access.isPassBlock(x, y, z)) return false;
            for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
                if (!access.contains(x + dx, y + dy, z + dz)) continue;
                if (TimberScanner.woodForLeaves(access.getType(x + dx, y + dy, z + dz))) return false;
            }
            return true;
        };
        BlockPlan plan = FormGenerator.build(form, random, base.x(), base.y(), base.z(), width, ground, space);
        if (plan.wood() < GeneratedTreeScanner.MIN_TREE_LOGS + 1) return false; // no room for a real trunk here
        // A trunk or branch may take a neighbour's leaf (vanilla trunks grow through leaves too); leaves only fill free
        // cells; roots and what hangs may also go into water (mangrove swamps).
        java.util.function.Predicate<StructurePos> mine = pos -> access.contains(pos.x(), pos.y(), pos.z()) && !access.isPassBlock(pos.x(), pos.y(), pos.z());
        if (!plan.finish(pos -> mine.test(pos) && (free(access.getType(pos.x(), pos.y(), pos.z()))
                        || access.getType(pos.x(), pos.y(), pos.z()).name().endsWith("_LEAVES")),
                (pos, kind) -> {
                    if (!mine.test(pos)) return false;
                    Material t = access.getType(pos.x(), pos.y(), pos.z());
                    return free(t) || (t == Material.WATER && (kind == BlockPlan.Kind.ROOT || kind == BlockPlan.Kind.HANGING || kind == BlockPlan.Kind.LEAVES));
                })) return false;
        write(access, plan, form.palette());
        return true;
    }

    /** Writes a generator plan with the form's palette; roots, leaves and propagules in water are waterlogged. */
    static void write(StructureAccess access, BlockPlan plan, TreeForm.Palette palette) {
        for (Map.Entry<StructurePos, BlockPlan.Cell> e : plan.cells.entrySet()) {
            StructurePos p = e.getKey();
            BlockData data = data(plan, p, e.getValue(), palette, access.getType(p.x(), p.y(), p.z()) == Material.WATER);
            if (data != null) access.setBlockData(p.x(), p.y(), p.z(), data);
        }
    }

    /** The block of one plan cell with the form's palette; null when the palette has nothing for it. */
    static BlockData data(BlockPlan plan, StructurePos p, BlockPlan.Cell cell, TreeForm.Palette palette, boolean water) {
        {
            BlockData data;
            switch (cell.kind()) {
                case LOG -> {
                    data = palette.log().createBlockData();
                    if (data instanceof Orientable orientable) orientable.setAxis(cell.axis());
                }
                case WOOD -> data = palette.wood().createBlockData();
                case LEAVES, FLOWERING_LEAVES -> {
                    Material m = cell.kind() == BlockPlan.Kind.FLOWERING_LEAVES && palette.flowering() != null ? palette.flowering() : palette.leaves();
                    data = m.createBlockData();
                    if (data instanceof Leaves leaf) {
                        leaf.setPersistent(false);
                        leaf.setDistance(Math.max(1, Math.min(7, cell.distance())));
                    }
                }
                case CAP -> data = palette.leaves().createBlockData();
                case LIGHT -> {
                    if (palette.light() == null) return null;
                    data = palette.light().createBlockData();
                }
                case RISING -> {
                    if (palette.rising() == null) return null;
                    // the top of a twisting vine column is the growing tip, the blocks below it the plant
                    boolean tip = !isKind(plan, p.add(0, 1, 0), BlockPlan.Kind.RISING);
                    data = (tip ? palette.rising() : plantOf(palette.rising())).createBlockData();
                }
                case ROOT -> data = (palette.root() == null ? palette.log() : palette.root()).createBlockData();
                case HANGING -> {
                    if (palette.hanging() == null) return null;
                    boolean tip = !isKind(plan, p.add(0, -1, 0), BlockPlan.Kind.HANGING);
                    data = (tip ? palette.hanging() : plantOf(palette.hanging())).createBlockData();
                    if (data instanceof org.bukkit.block.data.Hangable hangable) hangable.setHanging(true);
                    if (data instanceof Ageable ageable && palette.hanging() == Material.MANGROVE_PROPAGULE) ageable.setAge(Math.min(ageable.getMaximumAge(), 2));
                }
                case BEE_NEST -> {
                    data = Material.BEE_NEST.createBlockData();
                    if (data instanceof org.bukkit.block.data.Directional d && cell.face() != null) d.setFacing(cell.face());
                }
                default -> {
                    data = Material.VINE.createBlockData();
                    if (data instanceof MultipleFacing facing) facing.setFace(cell.face(), true);
                }
            }
            if (data instanceof org.bukkit.block.data.Waterlogged wet) wet.setWaterlogged(water);
            mushroomFaces(plan, p, data);
            return data;
        }
    }

    /** Huge mushroom blocks and stems: the skin outside, the pores where they touch another block of the same tree. */
    static void mushroomFaces(BlockPlan plan, StructurePos p, BlockData data) {
        if (!(data instanceof MultipleFacing faces) || !(data.getMaterial() == Material.MUSHROOM_STEM
                || data.getMaterial() == Material.RED_MUSHROOM_BLOCK || data.getMaterial() == Material.BROWN_MUSHROOM_BLOCK)) return;
        for (org.bukkit.block.BlockFace face : faces.getAllowedFaces()) {
            BlockPlan.Cell n = plan.cells.get(p.add(face.getModX(), face.getModY(), face.getModZ()));
            boolean inner = n != null && (n.wood() || n.kind() == BlockPlan.Kind.CAP);
            boolean stemEnd = data.getMaterial() == Material.MUSHROOM_STEM && (face == org.bukkit.block.BlockFace.UP || face == org.bukkit.block.BlockFace.DOWN);
            faces.setFace(face, !inner && !stemEnd);
        }
    }

    private static boolean isKind(BlockPlan plan, StructurePos pos, BlockPlan.Kind kind) {
        BlockPlan.Cell c = plan.cells.get(pos);
        return c != null && c.kind() == kind;
    }

    /** The plant block below a growing vine tip (weeping and twisting vines); other blocks stand for themselves. */
    static Material plantOf(Material tip) {
        if (tip == Material.WEEPING_VINES) return Material.WEEPING_VINES_PLANT;
        if (tip == Material.TWISTING_VINES) return Material.TWISTING_VINES_PLANT;
        return tip;
    }

    /** Cells a forest form may fill after the old tree is gone. */
    static boolean free(Material type) {
        return GroundCover.replaceable(type) || type == Material.VINE || type == Material.VOID_AIR
                || type == Material.CRIMSON_ROOTS || type == Material.WARPED_ROOTS || type == Material.NETHER_SPROUTS
                || type == Material.WEEPING_VINES || type == Material.WEEPING_VINES_PLANT
                || type == Material.TWISTING_VINES || type == Material.TWISTING_VINES_PLANT;
    }

    static void write(StructureAccess access, BlockPlan plan, Material log, Material leaves) {
        for (Map.Entry<StructurePos, BlockPlan.Cell> e : plan.cells.entrySet()) {
            StructurePos p = e.getKey();
            BlockPlan.Cell cell = e.getValue();
            BlockData data;
            switch (cell.kind()) {
                case LOG -> {
                    data = log.createBlockData();
                    if (data instanceof Orientable orientable) orientable.setAxis(cell.axis());
                }
                case LEAVES, FLOWERING_LEAVES -> {
                    data = (cell.kind() == BlockPlan.Kind.FLOWERING_LEAVES ? Material.FLOWERING_AZALEA_LEAVES : leaves).createBlockData();
                    if (data instanceof Leaves leaf) {
                        leaf.setPersistent(false);
                        leaf.setDistance(Math.max(1, Math.min(7, cell.distance())));
                    }
                }
                default -> {
                    data = Material.VINE.createBlockData();
                    if (data instanceof MultipleFacing facing) facing.setFace(cell.face(), true);
                }
            }
            access.setBlockData(p.x(), p.y(), p.z(), data);
        }
    }

    /** One ground cover spot: written only where every cell still is as the snapshot saw it. */
    private void cover(CoverJob job) {
        ActiveTreeSettings active = activeSupplier.get();
        World world = Bukkit.getWorld(job.chunk().worldId());
        if (active == null || world == null || !active.groundCover().enabled() || !passWanted(active, world)) return;
        GroundCover.Placement placement = job.placement();
        int x = placement.x(), g = placement.groundY(), z = placement.z();
        if (!world.isChunkLoaded(x >> 4, z >> 4)) return;
        if (!generationAllowed(world, new StructurePos(x, g + 1, z))) return;
        List<RegionShape> regions = ProtectedRegions.within(plugin.core().area().regions(), world.getUID(),
                x - 4, z - 4, x + 4, z + 4);
        PassAccess access = new PassAccess(world, plugin.core().compat().platform().getCurrentTick(), regions);
        Random random = new Random(placement.seed() ^ 0x42455252L);
        boolean placed;
        switch (placement.kind().shape()) {
            case BERRIES -> {
                int n = 0;
                for (int i = 0; i < 4 && n < 1 + random.nextInt(3); i++) {
                    int px = x + (i == 0 ? 0 : random.nextInt(3) - 1), pz = z + (i == 0 ? 0 : random.nextInt(3) - 1);
                    if (plant(access, px, g, pz, Material.SWEET_BERRY_BUSH, GroundCover.SOIL, 1 + random.nextInt(3))) n++;
                }
                placed = n > 0;
            }
            case DEAD_BUSH -> placed = plant(access, x, g, z, Material.DEAD_BUSH, GroundCover.DRY_SOIL, -1);
            default -> {
                BlockPlan plan = GroundCover.shape(placement);
                placed = plan != null && plan.finish(pos -> access.contains(pos.x(), pos.y(), pos.z())
                        && !access.isPassBlock(pos.x(), pos.y(), pos.z())
                        && GroundCover.placeable(placement, pos, access.getType(pos.x(), pos.y(), pos.z())));
                if (placed) {
                    write(access, plan, placement.kind().log(), placement.kind().leaves());
                    if (placement.snowy()) snowTop(access, world, plan.cells.keySet());
                }
            }
        }
        if (placed) coverPlaced.merge(placement.kind().id(), 1L, Long::sum);
    }

    private static boolean plant(PassAccess access, int x, int g, int z, Material plant, Set<Material> soil, int age) {
        if (!access.contains(x, g, z) || !access.contains(x, g + 1, z) || access.isPassBlock(x, g + 1, z)
                || !soil.contains(access.getType(x, g, z)) || !GroundCover.replaceable(access.getType(x, g + 1, z))
                || access.getType(x, g + 1, z) == Material.SNOW) return false;
        BlockData data = plant.createBlockData();
        if (age >= 0 && data instanceof Ageable ageable) ageable.setAge(Math.min(ageable.getMaximumAge(), age));
        access.setBlockData(x, g + 1, z, data);
        return true;
    }

    /**
     * Hearts (pale oak) and cocoa (jungle) for the replacement tree. A vanilla pale oak that had hearts keeps them in
     * its replacement (they used to stay behind in the air), up to the cap of a single trunk.
     */
    private void decorateTrunk(PassAccess access, StructurePos base, TreeJob job, TreeSettings settings, int vanillaHearts, int width) {
        try {
            TreeExtras.decorate(access.extrasView(), List.copyOf(access.placed.keySet()),
                    new TreeExtras.Trunk(base.x(), base.z(), width, base.y()), job.base().species().log, false,
                    settings.extras(), new Random(TreeExtras.seed(job.seed())), vanillaHearts, new TreeExtras.Writer() {
                        @Override public void put(StructurePos pos, BlockData data) { access.setBlockData(pos.x(), pos.y(), pos.z(), data); }

                        @Override public void clear(StructurePos pos) { access.setType(pos.x(), pos.y(), pos.z(), Material.AIR); }
                    });
        } catch (RuntimeException | LinkageError failure) {
            DebugMessages.mid("[CustomTrees/GeneratedTreeListener] Trunk decoration skipped at " + base + ": " + failure);
        }
    }

    /** One snow layer on every given leaf that is the top block of its column (as the world generator's freeze pass). */
    private static void snowTop(PassAccess access, World world, Collection<StructurePos> blocks) {
        for (StructurePos pos : List.copyOf(blocks)) {
            int x = pos.x(), y = pos.y(), z = pos.z();
            if (!TreeSpecies.isLeaves(access.getType(x, y, z)) && !access.getType(x, y, z).name().endsWith("_LEAVES")) continue;
            if (!access.contains(x, y + 1, z) || access.getType(x, y + 1, z) != Material.AIR || world.getHighestBlockYAt(x, z) != y) continue;
            access.setType(x, y + 1, z, Material.SNOW);
        }
    }

    private interface Job {
    }

    private record TreeJob(ChunkKey chunk, TreeBase base, long seed, String biome) implements Job {
    }

    private record CoverJob(ChunkKey chunk, GroundCover.Placement placement) implements Job {
    }

    private record SnapshotReader(ChunkSnapshot snapshot) implements GeneratedTreeScanner.ChunkReader, GroundCover.Reader, BiomeReader {
        @Override
        public Material type(int x, int y, int z) {
            return snapshot.getBlockType(x & 15, y, z & 15);
        }

        @Override
        public int highestY(int x, int z) {
            return snapshot.getHighestBlockYAt(x & 15, z & 15);
        }

        @Override
        public String biome(int x, int y, int z) {
            return PaperCompat.key(snapshot.getBiome(x & 15, y, z & 15));
        }
    }

    /** World access restricted to fresh chunks outside protected regions; records what it builds. */
    private final class PassAccess implements StructureAccess {
        private final World world;
        private final UUID worldId;
        private final long tick;
        private final List<RegionShape> regions;
        private final List<org.bukkit.block.Block> changedTreeBlocks = new ArrayList<>();
        private final Map<Long, Boolean> freshChunks = new HashMap<>();

        private PassAccess(World world, long tick, List<RegionShape> regions) {
            this.world = world;
            this.worldId = world.getUID();
            this.tick = tick;
            this.regions = regions;
        }

        @Override
        public Material getType(int x, int y, int z) {
            return contains(x, y, z) ? world.getBlockAt(x, y, z).getType() : Material.BARRIER;
        }

        /** Second 1.52.0 run: blocks as they were before the job changed them, to put back a replacement that failed. */
        private Map<StructurePos, BlockData> undo;

        private void remember(int x, int y, int z) {
            if (undo != null) undo.putIfAbsent(new StructurePos(x, y, z), world.getBlockAt(x, y, z).getBlockData());
        }

        /** Puts back every block this job changed (no pass marks: they are the generator's blocks again). */
        void restore() {
            if (undo == null) return;
            for (Map.Entry<StructurePos, BlockData> e : undo.entrySet()) {
                StructurePos p = e.getKey();
                world.getBlockAt(p.x(), p.y(), p.z()).setBlockData(e.getValue(), false);
            }
            undo = null;
            placed.clear();
            changedTreeBlocks.clear();
        }

        @Override
        public void setType(int x, int y, int z, Material material) {
            if (contains(x, y, z) && mayWrite(x, y, z, material)) {
                remember(x, y, z);
                world.getBlockAt(x, y, z).setType(material, false);
                record(x, y, z, material);
            }
        }

        /**
         * Building never overwrites what an earlier job of the pass built, nor another tree's wood (second 1.52.0 run):
         * the sapling-form fallback of Core writes its whole shape, and in a dense bamboo jungle it cut branches out of
         * a neighbouring new tree, whose leaves then hung without wood (11 such leaves in the first world proof).
         * Clearing (air, water) is the removal's own decision and always passes.
         */
        /** True while the measured tree is being removed (only then may the job clear blocks an earlier job built). */
        boolean removing;

        private boolean mayWrite(int x, int y, int z, Material material) {
            // clearing: the removal decides itself (it keeps the pass's own blocks); a builder (Core's sapling form) may clear
            // only what no earlier job built (it cut 12 leaves of a neighbouring new oak in the bamboo jungle test area)
            if (material.isAir() || material == Material.WATER) return removing || !isPassBlock(x, y, z) || placed.containsKey(new StructurePos(x, y, z));
            if (placed.containsKey(new StructurePos(x, y, z))) return true;
            if (isPassBlock(x, y, z)) return false;
            return !TimberScanner.woodForLeaves(world.getBlockAt(x, y, z).getType());
        }

        @Override
        public void setBlockData(int x, int y, int z, BlockData data) {
            if (contains(x, y, z) && mayWrite(x, y, z, data.getMaterial())) {
                remember(x, y, z);
                world.getBlockAt(x, y, z).setBlockData(data, false);
                record(x, y, z, data.getMaterial(), !(data instanceof org.bukkit.block.data.Orientable orientable)
                        || orientable.getAxis() == org.bukkit.Axis.Y);
            }
        }

        @Override
        public boolean contains(int x, int y, int z) {
            return y >= world.getMinHeight() && y < world.getMaxHeight()
                    && isFreshChunk(x >> 4, z >> 4)
                    && (regions.isEmpty() || !ProtectedRegions.contains(regions, worldId, x, y, z));
        }

        /** The block there is waterlogged (mangrove roots in a swamp): removing it leaves water. */
        boolean wet(int x, int y, int z) {
            return contains(x, y, z) && world.getBlockAt(x, y, z).getBlockData() instanceof org.bukkit.block.data.Waterlogged w && w.isWaterlogged();
        }

        boolean isPassBlock(int x, int y, int z) {
            return fresh.isPassBlock(ChunkKey.ofBlock(worldId, x, z), x, y, z);
        }

        /** Blocks this pass placed for the new tree, with false for sideways logs. */
        private final Map<StructurePos, Boolean> placed = new java.util.LinkedHashMap<>();

        TreeExtras.View extrasView() {
            return new TreeExtras.View() {
                @Override public Material type(int x, int y, int z) { return getType(x, y, z); }

                @Override public boolean own(int x, int y, int z) { return placed.containsKey(new StructurePos(x, y, z)); }

                @Override public boolean upright(int x, int y, int z) {
                    return Boolean.TRUE.equals(placed.get(new StructurePos(x, y, z)));
                }
            };
        }

        private void record(int x, int y, int z, Material material) {
            record(x, y, z, material, true);
        }

        private void record(int x, int y, int z, Material material, boolean upright) {
            StructurePos pos = new StructurePos(x, y, z);
            if (material.isAir()) placed.remove(pos);
            else placed.put(pos, upright);
            if (TreeSpecies.isLog(material) || TreeSpecies.isLeaves(material)) changedTreeBlocks.add(world.getBlockAt(x, y, z));
            if (!material.isAir()) {
                fresh.recordPassBlock(ChunkKey.ofBlock(worldId, x, z), x, y, z);
            }
        }

        private boolean isFreshChunk(int chunkX, int chunkZ) {
            long packed = (long) chunkX << 32 | (chunkZ & 0xFFFFFFFFL);
            Boolean cached = freshChunks.get(packed);
            if (cached == null) {
                ChunkKey key = new ChunkKey(worldId, chunkX, chunkZ);
                cached = fresh.isTracked(key) && world.isChunkLoaded(chunkX, chunkZ)
                        && fresh.isFresh(key, tick, world.getChunkAt(chunkX, chunkZ).getInhabitedTime());
                freshChunks.put(packed, cached);
            }
            return cached;
        }
    }
}
