package at.esoren.customtrees;

import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructureAccess;
import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructurePos;
import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.TreeGenerator;
import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.TreeSpecies;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.TreeType;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockGrowEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.StructureGrowEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

final class GiantSaplingListener implements Listener {
    private GiantSaplingRoom roomPart;
    /** The GiantSaplingRoom part, made on first use (also on a Mockito mock in tests). */
    private GiantSaplingRoom room() { GiantSaplingRoom part = roomPart; if (part == null) roomPart = part = new GiantSaplingRoom(this); return part; }
    boolean canFit(SaplingPlan plan) { return room().canFit(plan); }
    boolean canFit(GiantGrid grid, TreeSettings settings) { return room().canFit(grid, settings); }
    boolean canFit(ColossalGrid grid, TreeSettings settings) { return room().canFit(grid, settings); }
    private Refund prepareGrowth(PlayerInteractEvent event, Player player, GrowthMethod method, TreeSettings settings, int amount) { return room().prepareGrowth(event, player, method, settings, amount); }
    private void refund(Refund refund) { room().refund(refund); }
    private void refund(Refund refund, boolean denied) { room().refund(refund, denied); }

    private GiantSaplingGrowth growthPart;
    /** The GiantSaplingGrowth part, made on first use (also on a Mockito mock in tests). */
    private GiantSaplingGrowth growth() { GiantSaplingGrowth part = growthPart; if (part == null) growthPart = part = new GiantSaplingGrowth(this); return part; }

    private GiantSaplingPreview previewsPart;
    /** The GiantSaplingPreview part, made on first use (also on a Mockito mock in tests). */
    private GiantSaplingPreview previews() { GiantSaplingPreview part = previewsPart; if (part == null) previewsPart = part = new GiantSaplingPreview(this); return part; }

    static final int HEDGE_MIN_LENGTH = 4;
    static final int MAX_CONNECTED_SAPLINGS = 128;
    /**
     * CoreProtect logs our StructureGrowEvent itself and SmoothTimber adds "#"
     * removals five ticks later; protected trunks are logged after that.
     */
    static final long COREPROTECT_LOG_DELAY_TICKS = 20L;
    static final int[][] HEDGE_NEIGHBORS = {
            {1, 0}, {-1, 0}, {0, 1}, {0, -1},
            {1, 1}, {1, -1}, {-1, 1}, {-1, -1}
    };

    final CustomTreesPlugin plugin;
    private final Supplier<ActiveTreeSettings> activeSupplier;
    final CoreProtectBridge coreProtect;
    final GlowstoneGuard glowstoneGuard = new GlowstoneGuard();
    final CatalystUseLimiter catalystUseLimiter = new CatalystUseLimiter();
    final CatalystCrown catalystCrown = CatalystCrown.detect();
    final Map<UUID, CoalQuote> coalQuotes = new java.util.concurrent.ConcurrentHashMap<>();
    record CoalQuote(TreeKey key, TreeSpecies species, CoalGrowthCosts.GrowthClass growthClass, int amount, long expiresNanos) {}
    // Players in different regions grow trees at the same time on Folia: concurrent state.
    final Set<TreeKey> pending = java.util.concurrent.ConcurrentHashMap.newKeySet();
    final Map<TreeKey, PendingPlayerGrowth> pendingPlayerGrowths = new java.util.concurrent.ConcurrentHashMap<>();
    private final LongAdder regularTreesGrown = new LongAdder();
    private final LongAdder giantTreesGrown = new LongAdder();
    private final LongAdder colossalTreesGrown = new LongAdder();
    private final LongAdder shrubsGrown = new LongAdder();
    private final LongAdder hedgesGrown = new LongAdder();
    final LongAdder glowstoneTreesGrown = new LongAdder();
    final LongAdder coalTreesGrown = new LongAdder();
    final LongAdder glowstoneBlocksPlaced = new LongAdder();
    final Map<TreeSpecies, LongAdder> speciesTreesGrown = new EnumMap<>(TreeSpecies.class);
    /** Used only on the primary thread while one preview pattern is being resolved. */
    boolean previewPatternUnverified;
    /** Particles and sound after a growth; replaceable in tests (Sound needs a running server). */
    GrowthEffects effects = growth()::playGrowthEffects;
    /** Set while CustomTrees fires its own StructureGrowEvent, so it does not react to it. */
    boolean firingOwnGrowEvent;

    GiantSaplingListener(CustomTreesPlugin plugin, Supplier<TreeSettings> settingsSupplier) {
        this(plugin, () -> new ActiveTreeSettings(settingsSupplier.get(), BiomeGrowthProfiles.EMPTY), true);
    }

    private GiantSaplingListener(CustomTreesPlugin plugin, Supplier<ActiveTreeSettings> activeSupplier,
            boolean activeSnapshot) {
        this.plugin = plugin;
        this.activeSupplier = activeSupplier;
        this.coreProtect = new CoreProtectBridge(plugin);
        for (TreeSpecies species : TreeSpecies.values()) speciesTreesGrown.put(species, new LongAdder());
    }

    static GiantSaplingListener withActiveSettings(CustomTreesPlugin plugin,
            Supplier<ActiveTreeSettings> activeSupplier) {
        return new GiantSaplingListener(plugin, activeSupplier, true);
    }

    private ActiveTreeSettings currentActive() {
        return activeSupplier.get();
    }

    private TreeSettings currentSettings() {
        ActiveTreeSettings active = currentActive();
        return active == null ? null : active.settings();
    }

    /**
     * Growing with a catalyst and the preview go through Core's stages: ACT, the feature consumes a click that nobody
     * denied. Register it after the other click features of this plugin; it used to run behind them.
     */
    void handleInteract(org.bukkit.plugin.Plugin owner, Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages stages) {
        stages.handle(owner, PlayerInteractEvent.class, Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage.ACT, this::onGrowthCatalyst);
    }
    /* Stage ACT, registered in handleInteract */
    public void onGrowthCatalyst(PlayerInteractEvent event) {
        // master trees (1.53.0): an admin's bone meal on a complete 25x25 square opens their menu; nobody else notices them
        if (plugin.masters() != null && plugin.masters().interact(event)) return;
        if (plugin.worldTrees() != null && plugin.worldTrees().interact(event)) return;
        TreeSettings settings = currentSettings();
        Block clicked = event.getClickedBlock();
        ItemStack item = event.getItem();
        Player player = event.getPlayer();
        if (settings != null && CustomTreesPlugin.enabled(plugin, Feature.PREVIEW) && event.getAction() == Action.RIGHT_CLICK_BLOCK && clicked != null
                && event.getHand() == EquipmentSlot.HAND && player.isSneaking()
                && isEmpty(item)) {
            TreeSpecies previewSpecies = TreeSpecies.fromSapling(clicked.getType());
            if (previewSpecies != null && player.hasPermission("customtrees.grow")) {
                if (!CustomTreesPlugin.flags(plugin).allowedOrTell(TreeFlags.Key.TREE_GARDEN, player, clicked.getLocation())) return;
                if (settings.enables(clicked.getWorld().getName(), clicked.getWorld().getEnvironment())) {
                    previews().preview(player, clicked, previewSpecies, settings);
                } else {
                    plugin.message(player, "growth.preview-disabled");
                }
                cancelCatalyst(event);
                return;
            }
        }
        GrowthMethod method = item == null ? null : GrowthMethod.from(item.getType());
        if (settings == null || event.getAction() != Action.RIGHT_CLICK_BLOCK || clicked == null || item == null
                || method == null || !player.hasPermission("customtrees.grow")) {
            return;
        }
        TreeSpecies species = TreeSpecies.fromSapling(clicked.getType());
        if (species == null
                || !settings.enables(clicked.getWorld().getName(), clicked.getWorld().getEnvironment())) {
            return;
        }
        if (method == GrowthMethod.BONE_BLOCK && plugin.worldTrees() != null
                && plugin.worldTrees().interceptNatural(clicked)) {
            cancelCatalyst(event);
            plugin.message(player, "world-tree.bonemeal");
            return;
        }
        if ((method == GrowthMethod.GLOWSTONE && !settings.glowstoneGrowth())
                || (method == GrowthMethod.COAL && !settings.coalGrowth())) {
            return;
        }

        if (!CustomTreesPlugin.flags(plugin).allowed(TreeFlags.Key.TREE_GROWTH, clicked.getLocation())) return;
        ColossalGrid colossal = SaplingPatterns.findColossalGrid(clicked, species);
        if (settings.colossalSaplings()
                && (method != GrowthMethod.BONEMEAL || settings.bonemealColossalGrowth())
                && colossal != null) {
            if (!CustomTreesPlugin.flags(plugin).allowed(TreeFlags.Key.GIANT_TREES, clicked.getLocation())) return;
            if (!canFit(colossal, settings)) {
                room().rejectNoRoom(event, player);
                return;
            }
            growth().startPlayerGrowth(event, player, method, settings, colossalGrowth(colossal));
            return;
        }

        GiantGrid grid = SaplingPatterns.findGrid(clicked, species);
        if (settings.giantSaplings()
                && (method != GrowthMethod.BONEMEAL || settings.bonemealGiantGrowth())
                && grid != null) {
            if (!CustomTreesPlugin.flags(plugin).allowed(TreeFlags.Key.GIANT_TREES, clicked.getLocation())) return;
            if (!canFit(grid, settings)) {
                room().rejectNoRoom(event, player);
                return;
            }
            growth().startPlayerGrowth(event, player, method, settings, giantGrowth(grid));
            return;
        }

        if (settings.customPlayerGrownTrees()) {
            SaplingPlan square = SaplingPatterns.findTwoByTwo(clicked, species);
            if (square != null) {
                if (!canFit(square)) {
                    room().rejectNoRoom(event, player);
                    return;
                }
                growth().startPlayerGrowth(event, player, method, settings, customGrowth(square));
                return;
            }

            ConnectedPlan connected = settings.connectedShrubsAndHedges()
                    ? SaplingPatterns.findConnectedPlan(clicked, species, settings.mixedHedges()) : null;
            if (connected != null) {
                if (method == GrowthMethod.BONE_BLOCK) return;
                if (!canFit(connected)) {
                    room().rejectNoRoom(event, player);
                    return;
                }
                growth().startPlayerGrowth(event, player, method, settings, connectedGrowth(connected));
                return;
            }

            SaplingPlan plan = SaplingPatterns.singlePlan(clicked, species);
            if (!canFit(plan)) {
                room().rejectNoRoom(event, player);
                return;
            }
            growth().startPlayerGrowth(event, player, method, settings, customGrowth(plan));
        }
    }

    private static boolean isEmpty(ItemStack item) {
        return item == null || item.getAmount() <= 0 || item.getType() == Material.AIR
                || item.getType() == Material.CAVE_AIR || item.getType() == Material.VOID_AIR;
    }











    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onNaturalGrowth(BlockGrowEvent event) {
        if ((plugin.worldTrees() != null && plugin.worldTrees().interceptNatural(event.getBlock()))
                || (plugin.masters() != null && plugin.masters().reserved(event.getBlock()))) {
            if (CustomTreesPlugin.flags(plugin).allowed(TreeFlags.Key.TREE_GROWTH, event.getBlock().getLocation())) event.setCancelled(true);
            return;
        }
        TreeSettings settings = currentSettings();
        Block block = event.getBlock();
        TreeSpecies species = TreeSpecies.fromSapling(block.getType());
        if (settings == null || species == null
                || !settings.enables(block.getWorld().getName(), block.getWorld().getEnvironment())) {
            return;
        }
        if (!CustomTreesPlugin.flags(plugin).allowed(TreeFlags.Key.TREE_GROWTH, block.getLocation())) return;
        ColossalGrid colossal = SaplingPatterns.findColossalGrid(block, species);
        if (settings.colossalSaplings() && settings.naturalColossalGrowth()
                && colossal != null) {
            if (!CustomTreesPlugin.flags(plugin).allowed(TreeFlags.Key.GIANT_TREES, block.getLocation())) return;
            if (canFit(colossal, settings)) {
                event.setCancelled(true);
                growth().schedule(colossalGrowth(colossal), GrowthMethod.DEFAULT, null, false, Refund.NONE);
                return;
            }
        }
        GiantGrid grid = SaplingPatterns.findGrid(block, species);
        if (settings.giantSaplings() && settings.naturalGiantGrowth()
                && grid != null) {
            if (!CustomTreesPlugin.flags(plugin).allowed(TreeFlags.Key.GIANT_TREES, block.getLocation())) return;
            if (canFit(grid, settings)) {
                event.setCancelled(true);
                growth().schedule(giantGrowth(grid), GrowthMethod.DEFAULT, null, false, Refund.NONE);
                return;
            }
        }
        if (settings.customPlayerGrownTrees()) {
            SaplingPlan square = SaplingPatterns.findTwoByTwo(block, species);
            if (square != null && canFit(square)) {
                event.setCancelled(true);
                growth().schedule(customGrowth(square), GrowthMethod.DEFAULT, null, false, Refund.NONE);
                return;
            }
            ConnectedPlan connected = settings.connectedShrubsAndHedges()
                    ? SaplingPatterns.findConnectedPlan(block, species, settings.mixedHedges()) : null;
            if (connected != null && canFit(connected)) {
                event.setCancelled(true);
                growth().schedule(connectedGrowth(connected), GrowthMethod.DEFAULT, null, false, Refund.NONE);
                return;
            }
            SaplingPlan plan = SaplingPatterns.singlePlan(block, species);
            if (canFit(plan)) {
                event.setCancelled(true);
                growth().schedule(customGrowth(plan), GrowthMethod.DEFAULT, null, false, Refund.NONE);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onVanillaTreeAttempt(StructureGrowEvent event) {
        if (plugin.masters() != null && plugin.masters().ownsEvent()) return;
        if (firingOwnGrowEvent || plugin.worldTrees() != null && plugin.worldTrees().ownsEvent()) return;
        if (!CustomTreesPlugin.enabled(plugin, Feature.TREES)
                || !CustomTreesPlugin.flags(plugin).allowed(TreeFlags.Key.TREE_GROWTH, event.getLocation())) return;
        takeOverVanillaTree(event);
        // Still vanilla's tree after the checks above: it gets the hearts here (after the protection plugins' turn).
        if (!event.isCancelled()) growth().decorateVanillaTree(event, currentSettings());
    }

    private void takeOverVanillaTree(StructureGrowEvent event) {
        if (plugin.masters() != null && !event.isFromBonemeal() && plugin.masters().reserved(event.getLocation().getBlock())) { event.setCancelled(true); return; }
        if (plugin.worldTrees() != null) {
            if (plugin.worldTrees().ownsEvent()) return;
            if (plugin.worldTrees().interceptNatural(event.getLocation().getBlock())) {event.setCancelled(true);return;}
        }
        if (firingOwnGrowEvent) {
            return;
        }
        TreeSettings settings = currentSettings();
        Block block = event.getLocation().getBlock();
        TreeSpecies species = TreeSpecies.fromSapling(block.getType());
        Player player = event.getPlayer();
        if (settings == null || species == null
                || (player != null && !player.hasPermission("customtrees.grow"))
                || !settings.enables(block.getWorld().getName(), block.getWorld().getEnvironment())) {
            return;
        }
        boolean bonemeal = event.isFromBonemeal();

        ColossalGrid colossal = SaplingPatterns.findColossalGrid(block, species);
        boolean colossalGrowthEnabled = settings.colossalSaplings()
                && (bonemeal ? settings.bonemealColossalGrowth() : settings.naturalColossalGrowth());
        if (colossalGrowthEnabled && colossal != null) {
            if (!CustomTreesPlugin.flags(plugin).allowed(TreeFlags.Key.GIANT_TREES, block.getLocation())) return;
            if (canFit(colossal, settings)) {
                event.setCancelled(true);
                growth().schedule(colossalGrowth(colossal), GrowthMethod.DEFAULT, player, bonemeal, Refund.NONE);
                return;
            }
        }

        GiantGrid grid = SaplingPatterns.findGrid(block, species);
        boolean giantGrowthEnabled = settings.giantSaplings()
                && (bonemeal ? settings.bonemealGiantGrowth() : settings.naturalGiantGrowth());
        if (giantGrowthEnabled && grid != null) {
            if (!CustomTreesPlugin.flags(plugin).allowed(TreeFlags.Key.GIANT_TREES, block.getLocation())) return;
            if (canFit(grid, settings)) {
                event.setCancelled(true);
                growth().schedule(giantGrowth(grid), GrowthMethod.DEFAULT, player, bonemeal, Refund.NONE);
                return;
            }
        }

        if (!settings.customPlayerGrownTrees()) {
            return;
        }
        SaplingPlan square = SaplingPatterns.findTwoByTwo(block, species);
        if (square != null && canFit(square)) {
            event.setCancelled(true);
            growth().schedule(customGrowth(square), GrowthMethod.DEFAULT, player, bonemeal, Refund.NONE);
            return;
        }
        ConnectedPlan connected = settings.connectedShrubsAndHedges()
                ? SaplingPatterns.findConnectedPlan(block, species, settings.mixedHedges()) : null;
        if (connected != null && canFit(connected)) {
            event.setCancelled(true);
            growth().schedule(connectedGrowth(connected), GrowthMethod.DEFAULT, player, bonemeal, Refund.NONE);
            return;
        }
        SaplingPlan plan = SaplingPatterns.singlePlan(block, species);
        if (plan != null && canFit(plan)) {
            event.setCancelled(true);
            growth().schedule(customGrowth(plan), GrowthMethod.DEFAULT, player, bonemeal, Refund.NONE);
        }
    }

    private Growth giantGrowth(GiantGrid grid) {
        return new Growth(grid.world(), grid.species(), new TreeKey(grid.world().getUID(), grid.x(), grid.y(), grid.z()),
                GiantTrunks.square(grid.x(), grid.y(), grid.z(), 3), treeType(grid.species(), 3),
                grid.x() + 1.5, grid.y(), grid.z() + 1.5, 0L, 1L, true, true, CoalGrowthCosts.GrowthClass.GIANT,
                current -> current.giantSaplings()
                        && SaplingPatterns.findGrid(grid.world().getBlockAt(grid.x(), grid.y(), grid.z()), grid.species()) != null
                        && canFit(grid, current),
                (access, builder, current) -> builder.buildGiant(new StructurePos(grid.x(), grid.y(), grid.z()),
                        current.giantMinHeight(), current.giantMaxHeight(), current.giantCanopyRadius()),
                giantTreesGrown::increment, 40, 0.65f);
    }

    private Growth colossalGrowth(ColossalGrid grid) {
        return new Growth(grid.world(), grid.species(), new TreeKey(grid.world().getUID(), grid.x(), grid.y(), grid.z()),
                GiantTrunks.square(grid.x(), grid.y(), grid.z(), 5), treeType(grid.species(), 5),
                grid.x() + 2.5, grid.y(), grid.z() + 2.5, 0L, 5L, true, true, CoalGrowthCosts.GrowthClass.COLOSSAL,
                current -> current.colossalSaplings()
                        && SaplingPatterns.findColossalGrid(grid.world().getBlockAt(grid.x(), grid.y(), grid.z()), grid.species()) != null
                        && canFit(grid, current),
                (access, builder, current) -> builder.buildColossal(new StructurePos(grid.x(), grid.y(), grid.z()),
                        current.colossalMinHeight(), current.colossalMaxHeight(), current.colossalCanopyRadius()),
                colossalTreesGrown::increment, 70, 0.52f);
    }

    private Growth customGrowth(SaplingPlan plan) {
        double centerOffset = plan.width() / 2.0;
        return new Growth(plan.world(), plan.species(), new TreeKey(plan.world().getUID(), plan.x(), plan.y(), plan.z()),
                GiantTrunks.square(plan.x(), plan.y(), plan.z(), plan.width()), treeType(plan.species(), plan.width()),
                plan.x() + centerOffset, plan.y(), plan.z() + centerOffset, 0L, 1L, false, true, plan.width() == 2 ? CoalGrowthCosts.GrowthClass.MEDIUM : CoalGrowthCosts.GrowthClass.NORMAL,
                current -> current.customPlayerGrownTrees() && SaplingPatterns.matches(plan) && canFit(plan),
                (access, builder, current) -> {
                    StructurePos base = new StructurePos(plan.x(), plan.y(), plan.z());
                    if (plan.width() == 2) {
                        builder.buildMedium(base);
                    } else {
                        builder.buildNormal(base);
                    }
                },
                regularTreesGrown::increment, plan.width() == 2 ? 28 : 18, 0.85f);
    }

    private Growth connectedGrowth(ConnectedPlan plan) {
        StructurePos anchor = plan.members().getFirst();
        boolean hedge = plan.members().size() >= HEDGE_MIN_LENGTH;
        double centerX = plan.members().stream().mapToInt(StructurePos::x).average().orElse(anchor.x()) + 0.5;
        double centerZ = plan.members().stream().mapToInt(StructurePos::z).average().orElse(anchor.z()) + 0.5;
        return new Growth(plan.world(), plan.species(), new TreeKey(plan.world().getUID(), anchor.x(), anchor.y(), anchor.z()),
                plan.members(), treeType(plan.species(), 1), centerX - 0.5, plan.y(), centerZ - 0.5,
                plan.members().size() * 42317861L, 1L, false, false, hedge ? CoalGrowthCosts.GrowthClass.HEDGE : CoalGrowthCosts.GrowthClass.NORMAL,
                current -> current.customPlayerGrownTrees() && current.connectedShrubsAndHedges()
                        && (!plan.mixed() || current.mixedHedges())
                        && SaplingPatterns.matches(plan) && canFit(plan),
                (access, builder, current) -> {
                    if (!hedge || !plan.mixed()) {
                        builder.buildConnectedPlant(plan.members(), hedge);
                        return;
                    }
                    for (HedgeSegment segment : mixedHedgeSegments(plan)) {
                        plugin.core().structureGenerator().tree(access,
                                new Random(segment.seed()), segment.species())
                                .buildConnectedPlant(segment.members(), true);
                    }
                },
                hedge ? hedgesGrown::increment : shrubsGrown::increment,
                Math.min(60, 12 + plan.members().size() * 5), hedge ? 1.1f : 1.3f);
    }

    static List<HedgeSegment> mixedHedgeSegments(ConnectedPlan plan) {
        Set<StructurePos> unassigned = new HashSet<>(plan.members());
        List<HedgeSegment> segments = new ArrayList<>();
        while (!unassigned.isEmpty()) {
            StructurePos start = unassigned.stream()
                    .min(Comparator.comparingInt(StructurePos::x).thenComparingInt(StructurePos::z))
                    .orElseThrow();
            TreeSpecies species = plan.memberSpecies().get(start);
            ArrayDeque<StructurePos> pending = new ArrayDeque<>();
            List<StructurePos> members = new ArrayList<>();
            unassigned.remove(start);
            pending.add(start);
            while (!pending.isEmpty()) {
                StructurePos current = pending.removeFirst();
                members.add(current);
                for (int[] direction : HEDGE_NEIGHBORS) {
                    StructurePos neighbor = current.add(direction[0], 0, direction[1]);
                    if (unassigned.contains(neighbor) && plan.memberSpecies().get(neighbor) == species) {
                        unassigned.remove(neighbor);
                        pending.addLast(neighbor);
                    }
                }
            }
            members.sort(Comparator.comparingInt(StructurePos::x).thenComparingInt(StructurePos::z));
            StructurePos first = members.getFirst();
            long seed = ((long) first.x() << 32) ^ (first.z() & 0xffffffffL) ^ species.ordinal();
            segments.add(new HedgeSegment(species, List.copyOf(members), seed));
        }
        return List.copyOf(segments);
    }

    record HedgeSegment(TreeSpecies species, List<StructurePos> members, long seed) {
    }


    static TreeType treeType(TreeSpecies species, int width) {
        boolean large = width > 1;
        return switch (species.name()) {
            case "BIRCH" -> large ? TreeType.TALL_BIRCH : TreeType.BIRCH;
            case "SPRUCE" -> large ? TreeType.MEGA_REDWOOD : TreeType.REDWOOD;
            case "JUNGLE" -> large ? TreeType.JUNGLE : TreeType.SMALL_JUNGLE;
            case "ACACIA" -> TreeType.ACACIA;
            case "DARK_OAK" -> TreeType.DARK_OAK;
            case "MANGROVE" -> large ? TreeType.TALL_MANGROVE : TreeType.MANGROVE;
            case "CHERRY" -> TreeType.CHERRY;
            case "PALE_OAK" -> PaperCompat.treeType("PALE_OAK", TreeType.DARK_OAK);
            case "POPLAR" -> PaperCompat.treeType("POPLAR", large ? TreeType.BIG_TREE : TreeType.TREE);
            default -> large ? TreeType.BIG_TREE : TreeType.TREE;
        };
    }

    final Map<java.util.UUID, Integer> glowQuotes = new java.util.HashMap<>();






    /**
     * Width of the world form this growth takes (3 or 5), or 0 for the existing forms: only giants and colossi, only at
     * the configured share (per species where {@link WorldFormShares} sets one), decided by the square's place, and never when a biome profile or a tagged sapling fixes
     * the crown form.
     */
    static int worldFormWidth(Growth growth, TreeSettings settings, long worldSeed, BiomeGrowthProfiles.Profile profile) {
        int percent = switch (growth.growthClass()) {
            case GIANT -> settings.worldFormPercent(growth.species(), true);
            case COLOSSAL -> settings.worldFormPercent(growth.species(), false);
            default -> 0;
        };
        if (percent <= 0 || profile != null && profile.crownForm() != BiomeGrowthProfiles.CrownForm.RANDOM) return 0;
        TreeKey key = growth.key();
        if (!WorldForm.chosen(worldSeed, key.x(), key.y(), key.z(), percent)) return 0;
        return growth.growthClass() == CoalGrowthCosts.GrowthClass.GIANT ? 3 : 5;
    }






    GlowstoneGuard glowstoneGuard() {
        return glowstoneGuard;
    }

    long regularTreesGrown() {
        return regularTreesGrown.sum();
    }

    long giantTreesGrown() {
        return giantTreesGrown.sum();
    }

    long colossalTreesGrown() {
        return colossalTreesGrown.sum();
    }

    long coreProtectLoggedBlocks() {
        return coreProtect.loggedBlocks();
    }

    long shrubsGrown() {
        return shrubsGrown.sum();
    }

    long hedgesGrown() {
        return hedgesGrown.sum();
    }

    long glowstoneTreesGrown() {
        return glowstoneTreesGrown.sum();
    }

    long coalTreesGrown() {
        return coalTreesGrown.sum();
    }

    Map<String, Long> speciesTreesGrown() {
        Map<String, Long> snapshot = new java.util.LinkedHashMap<>();
        for (TreeSpecies species : TreeSpecies.values()) {
            snapshot.put(species.name().toLowerCase(Locale.ROOT), speciesTreesGrown.get(species).sum());
        }
        return Collections.unmodifiableMap(snapshot);
    }

    void clearPendingReservations() {
        coalQuotes.clear();
        for (PendingPlayerGrowth attempt : pendingPlayerGrowths.values()) {
            attempt.aborted = true;
            if (!attempt.refunded) { room().refund(attempt.refund); attempt.refunded = true; }
        }
        catalystUseLimiter.clearPending();
        pendingPlayerGrowths.clear();
        pending.clear();
    }

    /** Cancels scheduled player growth when the player disconnects before its next-tick commit. */
    void onPlayerQuit(Player player) {
        glowQuotes.remove(player.getUniqueId());
        UUID playerId = player.getUniqueId();
        coalQuotes.remove(playerId);
        for (PendingPlayerGrowth attempt : pendingPlayerGrowths.values()) {
            if (attempt.player == null || !playerId.equals(attempt.player.getUniqueId())) continue;
            attempt.aborted = true;
            if (attempt.reservation != null) catalystUseLimiter.release(attempt.reservation);
            if (!attempt.refunded) {
                room().refund(attempt.refund);
                attempt.refunded = true;
            }
        }
    }

    long glowstoneBlocksPlaced() {
        return glowstoneBlocksPlaced.sum();
    }


    /**
     * A protected tree: grown with glowstone, or a formation protected by default (3x3, 5x5) grown without coal. Its trunk
     * is logged to CoreProtect as a CustomTrees placement and (5x5, 1.53.0) fire does not spread into it; coal builds
     * without protection.
     */
    static boolean protectedGrowth(GrowthMethod method, boolean protectedByDefault) {
        return method == GrowthMethod.GLOWSTONE || method != GrowthMethod.COAL && protectedByDefault;
    }



    static boolean canFit(ConnectedPlan plan) {
        if (plan.y() + 5 >= plan.world().getMaxHeight()) {
            return false;
        }
        for (StructurePos position : plan.members()) {
            for (int y = plan.y() + 1; y <= plan.y() + 5; y++) {
                    if (!isClearanceReplaceable(
                            plan.world().getBlockAt(position.x(), y, position.z()).getType(),
                            plan.memberSpecies().get(position))) {
                    return false;
                }
            }
        }
        return true;
    }



    static boolean isClearanceReplaceable(Material material, TreeSpecies species) {
        return material == Material.AIR || material == Material.CAVE_AIR || material == Material.VOID_AIR
                || TreeSpecies.isLog(material) || TreeSpecies.isLeaves(material)
                || material == Material.VINE
                || material == Material.SHORT_GRASS || material == Material.TALL_GRASS
                || material == Material.FERN || material == Material.LARGE_FERN
                || material == species.sapling;
    }






    static void cancelCatalyst(PlayerInteractEvent event) {
        event.setCancelled(true);
        event.setUseInteractedBlock(Event.Result.DENY);
        event.setUseItemInHand(Event.Result.DENY);
    }


    record GiantGrid(World world, int x, int y, int z, TreeSpecies species) {
    }

    record ColossalGrid(World world, int x, int y, int z, TreeSpecies species) {
    }

    record SaplingPlan(World world, int x, int y, int z, TreeSpecies species, int width) {
    }

    record ConnectedPlan(World world, int y, TreeSpecies species, List<StructurePos> members,
            Map<StructurePos, TreeSpecies> memberSpecies, boolean mixed, boolean allowMixed) {
    }

    record PreviewPlan(Growth growth, String pattern, int clearanceHeight, int radius, SpaceState space) {
    }

    enum SpaceState {
        CLEAR, BLOCKED, UNLOADED
    }

    record TreeKey(UUID worldId, int x, int y, int z) {
    }

    /** Everything needed to grow one detected formation later on the main thread. */
    record Growth(World world, TreeSpecies species, TreeKey key, List<StructurePos> saplings,
            TreeType treeType, double centerX, int y, double centerZ, long seedSalt, long timeFactor,
            boolean protectedByDefault, boolean profiled, CoalGrowthCosts.GrowthClass growthClass, Predicate<TreeSettings> stillValid,
            GrowthBuilder build, Runnable counter, int particles, float pitch) {
    }

    @FunctionalInterface
    interface GrowthBuilder {
        void build(StructureAccess access, TreeGenerator builder, TreeSettings settings);
    }

    @FunctionalInterface
    interface GrowthEffects {
        void play(World world, double x, int y, double z, int particles, float pitch);
    }

    record Refund(Player player, ItemStack item, int experience, int amount) {
        static final Refund NONE = new Refund(null, null, 0, 0);
    }


    enum GrowthMethod {
        DEFAULT,
        BONEMEAL,
        BONE_BLOCK,
        GLOWSTONE,
        COAL;

        double crownScale(TreeSettings settings) {
            return this == BONE_BLOCK ? settings.crownScale() : 1.0;
        }

        static GrowthMethod from(Material material) {
            return switch (material) {
                case BONE_MEAL -> BONEMEAL;
                case BONE_BLOCK -> BONE_BLOCK;
                case GLOWSTONE_DUST -> GLOWSTONE;
                case COAL -> COAL;
                default -> null;
            };
        }
    }


    /** {@link #currentActive} for GiantSaplingPreview: static, so a mocked GiantSaplingListener in tests keeps the real private method. */
    static ActiveTreeSettings currentActive(GiantSaplingListener plugin) { return plugin.currentActive(); }

    /** {@link #colossalGrowth} for GiantSaplingPreview: static, so a mocked GiantSaplingListener in tests keeps the real private method. */
    static Growth colossalGrowth(GiantSaplingListener plugin, ColossalGrid grid) { return plugin.colossalGrowth(grid); }

    /** {@link #giantGrowth} for GiantSaplingPreview: static, so a mocked GiantSaplingListener in tests keeps the real private method. */
    static Growth giantGrowth(GiantSaplingListener plugin, GiantGrid grid) { return plugin.giantGrowth(grid); }

    /** {@link #customGrowth} for GiantSaplingPreview: static, so a mocked GiantSaplingListener in tests keeps the real private method. */
    static Growth customGrowth(GiantSaplingListener plugin, SaplingPlan plan) { return plugin.customGrowth(plan); }

    /** {@link #connectedGrowth} for GiantSaplingPreview: static, so a mocked GiantSaplingListener in tests keeps the real private method. */
    static Growth connectedGrowth(GiantSaplingListener plugin, ConnectedPlan plan) { return plugin.connectedGrowth(plan); }

    /** {@link #worldFormReach} for GiantSaplingPreview: static, so a mocked GiantSaplingListener in tests keeps the real private method. */
    static int worldFormReach(GiantSaplingListener plugin, Growth growth, TreeSettings settings, int width, long worldSeed) { return plugin.growth().worldFormReach(growth, settings, width, worldSeed); }

    /** {@link #prepareGrowth} for GiantSaplingGrowth: static, so a mocked GiantSaplingListener in tests keeps the real private method. */
    static Refund prepareGrowth(GiantSaplingListener plugin, PlayerInteractEvent event, Player player,
            GrowthMethod method, TreeSettings settings, int amount) { return plugin.prepareGrowth(event, player, method, settings, amount); }

    /** {@link #refund(Refund)} for GiantSaplingGrowth: static, so a mocked GiantSaplingListener in tests keeps the real private method. */
    static void refund(GiantSaplingListener plugin, Refund refund) { plugin.refund(refund); }

    /** {@link #refund(Refund, boolean)} for GiantSaplingGrowth: static, so a mocked GiantSaplingListener in tests keeps the real private method. */
    static void refund(GiantSaplingListener plugin, Refund refund, boolean denied) { plugin.refund(refund, denied); }
}
