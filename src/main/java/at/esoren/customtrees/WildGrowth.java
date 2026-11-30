package at.esoren.customtrees;

import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructurePos;
import Vystorm.vystorm_core._parsersDebuggerEtc.debugger.DebugMessages;
import at.esoren.customtrees.GeneratedTreeScanner.WildKind;
import java.util.List;
import java.util.Random;
import java.util.function.Supplier;
import org.bukkit.Material;
import org.bukkit.TreeType;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.world.StructureGrowEvent;

/**
 * Second 1.52.0 run: a huge mushroom, a Nether fungus or an azalea tree that a player grows with bone meal (one plant)
 * becomes a wild variant of {@code forms.yml} instead of vanilla's shape. The bone meal growth itself stays vanilla's
 * (chance, sounds, item use); only the blocks of the grow event are exchanged, early (LOWEST), so protection plugins
 * still see and may filter or cancel them. A flowering azalea grows a tree with more flowering leaves; no rooted dirt
 * is put under a player's azalea tree. When no variant has room, vanilla's tree grows as before.
 * <p>
 * Formations (2x2, 3x3, 5x5) of azaleas are not offered: the formation code works with Core's sapling species, and an
 * azalea bush is none (see the CHANGELOG). Mushroom and fungus squares keep the existing 10x10 world-tree growth.
 */
final class WildGrowth implements Listener {
    /** Share of flowering leaves on a tree grown from a flowering azalea bush (at least). */
    static final double FLOWERING_BUSH_SHARE = 0.55;

    private final CustomTreesPlugin plugin;
    private final Supplier<ActiveTreeSettings> active;
    private long grown, refused;

    WildGrowth(CustomTreesPlugin plugin, Supplier<ActiveTreeSettings> active) {
        this.plugin = plugin;
        this.active = active;
    }

    long grown() { return grown; }

    long refused() { return refused; }

    /** The wild kind a vanilla grow event of {@code type} from the plant {@code plant} makes, or null. */
    static WildKind kind(TreeType type, Material plant) {
        if (type == null) return null;
        return switch (type) {
            case RED_MUSHROOM -> WildKind.RED_MUSHROOM;
            case BROWN_MUSHROOM -> WildKind.BROWN_MUSHROOM;
            case CRIMSON_FUNGUS -> WildKind.CRIMSON_FUNGUS;
            case WARPED_FUNGUS -> WildKind.WARPED_FUNGUS;
            case AZALEA -> plant == Material.AZALEA || plant == Material.FLOWERING_AZALEA ? WildKind.AZALEA : null;
            default -> null;
        };
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onGrow(StructureGrowEvent event) {
        if (plugin.worldTrees() != null && plugin.worldTrees().ownsEvent()) return;
        Block plant = event.getLocation().getBlock();
        WildKind kind = kind(event.getSpecies(), plant.getType());
        ActiveTreeSettings current = active.get();
        TreeSettings settings = current == null ? null : current.settings();
        World world = event.getWorld();
        Player player = event.getPlayer();
        if (kind == null || settings == null || !settings.customPlayerGrownTrees() || !settings.enablesWorld(world.getName())
                || (player != null && !player.hasPermission("customtrees.grow")) || !current.forms().has(kind.key)) return;
        if (!CustomTreesPlugin.flags(plugin).allowed(TreeFlags.Key.TREE_GROWTH, event.getLocation())) return;
        try {
            List<BlockState> states = plan(world, plant, kind, current.forms(), event.getBlocks());
            if (states == null) { refused++; return; }
            event.getBlocks().clear();
            event.getBlocks().addAll(states);
            grown++;
            changed = event;
            changedKind = kind;
        } catch (RuntimeException | LinkageError failure) {
            DebugMessages.mid("[CustomTrees/WildGrowth] " + kind.key + " at " + plant.getX() + " " + plant.getY() + " " + plant.getZ()
                    + " stays vanilla: " + failure);
        }
    }

    /** The last event this listener changed, for the herbarium entry once it really grew. */
    private StructureGrowEvent changed;
    private WildKind changedKind;

    /** After every plugin had its say: the herbarium counts the grown form for the player. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGrown(StructureGrowEvent event) {
        if (event != changed) return;
        changed = null;
        Player player = event.getPlayer();
        if (player == null || plugin.herbarium() == null || event.getBlocks().isEmpty()) return;
        if (changedKind == WildKind.AZALEA) plugin.herbarium().grown(player, Herbarium.Plant.AZALEA, Herbarium.Stage.SINGLE, false);
        else plugin.herbarium().worldGrown(player, plant(changedKind), 1);
    }

    /** The plant item of a mushroom or fungus kind. */
    static Material plant(WildKind kind) {
        return switch (kind) {
            case RED_MUSHROOM -> Material.RED_MUSHROOM;
            case BROWN_MUSHROOM -> Material.BROWN_MUSHROOM;
            case CRIMSON_FUNGUS -> Material.CRIMSON_FUNGUS;
            case WARPED_FUNGUS -> Material.WARPED_FUNGUS;
            case AZALEA -> Material.AZALEA;
        };
    }

    /**
     * Whether a single mushroom or fungus that a player bone-meals is left to vanilla's growth so this listener can give
     * it a wild variant (the 10x10 world-tree growth otherwise takes single fungi over with its own 1x1 shape).
     */
    boolean takesSingle(Material plant, World world) {
        WildKind kind = switch (plant) {
            case RED_MUSHROOM -> WildKind.RED_MUSHROOM;
            case BROWN_MUSHROOM -> WildKind.BROWN_MUSHROOM;
            case CRIMSON_FUNGUS -> WildKind.CRIMSON_FUNGUS;
            case WARPED_FUNGUS -> WildKind.WARPED_FUNGUS;
            default -> null;
        };
        ActiveTreeSettings current = active.get();
        TreeSettings settings = current == null ? null : current.settings();
        return kind != null && settings != null && settings.customPlayerGrownTrees() && settings.enablesWorld(world.getName())
                && current.forms().has(kind.key);
    }

    /** The block states of a wild variant on {@code plant}; null when none has room. */
    private List<BlockState> plan(World world, Block plant, WildKind kind, TreeForms forms, List<BlockState> vanilla) {
        int x = plant.getX(), y = plant.getY(), z = plant.getZ();
        // the vanilla shape's cells count as free: they are still empty in the world while the event runs
        java.util.Set<StructurePos> vanillaCells = new java.util.HashSet<>();
        for (BlockState s : vanilla) vanillaCells.add(new StructurePos(s.getX(), s.getY(), s.getZ()));
        StructurePos foot = new StructurePos(x, y, z);
        java.util.function.Predicate<StructurePos> loaded = p -> p.y() > world.getMinHeight() && p.y() < world.getMaxHeight()
                && world.isChunkLoaded(p.x() >> 4, p.z() >> 4);
        java.util.function.Predicate<StructurePos> free = p -> p.equals(foot) || (loaded.test(p) && GeneratedTreeListener.free(world.getBlockAt(p.x(), p.y(), p.z()).getType()));
        FormGenerator.Space space = (bx, by, bz) -> {
            StructurePos p = new StructurePos(bx, by, bz);
            if (!free.test(p)) return false;
            // the new wood never touches other wood (it would join two trees for timber)
            for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
                StructurePos n = p.add(dx, dy, dz);
                if (!loaded.test(n) || vanillaCells.contains(n)) continue;
                if (TimberScanner.woodForLeaves(world.getBlockAt(n.x(), n.y(), n.z()).getType())) return false;
            }
            return true;
        };
        String biome = PaperCompat.key(world.getBiome(x, y, z));
        Random random = new Random(world.getSeed() ^ FreshChunks.pack(x, y, z) ^ System.nanoTime());
        boolean flowering = plant.getType() == Material.FLOWERING_AZALEA;
        for (int attempt = 0; attempt < 4; attempt++) {
            TreeForm form = forms.pick(kind.key, biome, random);
            if (form == null) return null;
            if (flowering && form.palette().flowering() != null && form.palette().floweringShare() < FLOWERING_BUSH_SHARE) form = withFlowers(form);
            BlockPlan plan = FormGenerator.build(form, random, x, y, z, 1, FormGenerator.Ground.FLAT, space);
            if (plan.wood() < GeneratedTreeScanner.MIN_TREE_LOGS) continue;
            if (!plan.finish(free, (p, k) -> free.test(p))) continue;
            List<BlockState> states = new java.util.ArrayList<>(plan.cells.size());
            for (var e : plan.cells.entrySet()) {
                StructurePos p = e.getKey();
                BlockData data = GeneratedTreeListener.data(plan, p, e.getValue(), form.palette(), world.getBlockAt(p.x(), p.y(), p.z()).getType() == Material.WATER);
                if (data == null) continue;
                BlockState state = world.getBlockAt(p.x(), p.y(), p.z()).getState();
                state.setBlockData(data);
                states.add(state);
            }
            return states;
        }
        return null;
    }

    /** The form with at least {@link #FLOWERING_BUSH_SHARE} flowering leaves (a tree from a flowering azalea bush). */
    static TreeForm withFlowers(TreeForm form) {
        TreeForm.Palette p = form.palette();
        TreeForm.Palette more = new TreeForm.Palette(p.log(), p.wood(), p.leaves(), p.flowering(), Math.max(p.floweringShare(), FLOWERING_BUSH_SHARE),
                p.root(), p.hanging(), p.light(), p.rising());
        return new TreeForm(form.species(), form.id(), form.weight(), form.biomes(), more, form.trunk(), form.branches(), form.crown(),
                form.roots(), form.extras(), form.limits());
    }
}
