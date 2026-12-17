package at.esoren.customtrees;

import Vystorm.vystorm_core._uiMethods.settings.Setting;
import Vystorm.vystorm_core._uiMethods.settings.SettingsSection;
import Vystorm.vystorm_core.lang.Lang;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Orientable;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.event.server.PluginEnableEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitTask;

/**
 * Built-in timber: chopping a log of a natural or CustomTrees tree fells the whole tree, either straight down
 * ({@code drop}) or as a real tree fall ({@code fall}) shown with block displays that turn into items on impact.
 * <p>
 * Flow per chop: chunk snapshots are captured on the server thread (budgeted), the tree is detected off-thread
 * ({@link TimberScanner}, optional CoreProtect lookup), then every block is offered to protection plugins as a
 * {@link TimberBreakEvent} and removed in budgeted batches. Display entities are non-persistent, tagged and removed on
 * finish, chunk unload, plugin disable and on load.
 */
final class TimberFeature implements Listener {
    private TimberSettings settingsPart;
    /** The TimberSettings part, made on first use (also on a Mockito mock in tests). */
    private TimberSettings settings() { TimberSettings part = settingsPart; if (part == null) settingsPart = part = new TimberSettings(this); return part; }
    private boolean personallyEnabled(Player player) { return settings().personallyEnabled(player); }
    private TimberOptions.PlayerMode personalMode(Player player) { return settings().personalMode(player); }
    void personalCommand(Player player, String word) { settings().personalCommand(player, word); }

    static final List<String> OTHER_TIMBER_PLUGINS = List.of("SmoothTimber", "UltimateTimber", "TreeAssist",
            "TreeCapitator", "TreeFeller", "Timber", "TimberX", "Lumberjack", "LumberJack", "TreeTimber", "FastTreeFeller");
    static final String PERMISSION = "customtrees.timber";
    static final String PREF_USE = "timber-use", PREF_MODE = "timber-mode", SECTION_ID = "timber";
    static final int SMALL_RADIUS = 12, CROWN_MARGIN = 8, SNAPSHOTS_PER_TICK = 16,
            PER_BLOCK_CHECK_LIMIT = 4096, LEAF_DROP_SAMPLE = 600, DROP_CELL = 3, MERGE_AT = 256, OBSTACLE_SAMPLE = 300;

    final CustomTreesPlugin plugin;
    final Lang lang;
    volatile TimberOptions options = TimberOptions.DEFAULTS;
    private final ChopProgress progress = new ChopProgress();
    final TimberGuards.Limits limits = new TimberGuards.Limits();
    final TimberClaims claims = new TimberClaims();
    final TimberCoreProtect coreProtect;
    // Chops of players in different regions arrive on their own threads (Folia): copy-on-write lists.
    private final List<TimberScan> scans = new java.util.concurrent.CopyOnWriteArrayList<>();
    final List<TimberFell> fells = new java.util.concurrent.CopyOnWriteArrayList<>();
    final TimberCost cost = new TimberCost();
    /** Core 0.88.2+: felled trees are reported once, after the removal ({@link GatherLink}). */
    final boolean gatherLink = Vystorm.vystorm_core.CoreApi.has("gather-event");
    private volatile String conflict;
    private String reportedConflict = "";
    private String lastRefusal = "none";
    private BukkitTask ticker;
    boolean settingsRegistered;
    long felled, blocksRemoved, displaysSpawned, refused, replanted, straightOverCap, straightOverPlayer, straightTooBig,
            snowRemoved, leftoversRemoved;

    TimberFeature(CustomTreesPlugin plugin, Lang lang) {
        this.plugin = plugin;
        this.coreProtect = new TimberCoreProtect(plugin.debug());
        this.lang = lang;
    }

    TimberOptions options() { return options; }

    void apply(TimberOptions next) {
        options = next;
        if (ticker != null) checkConflicts();
    }

    /** Registers listener, ticker and the personal settings; removes displays a crash may have left behind. */
    void start() {
        Bukkit.getPluginManager().registerEvents(this, plugin.owner());
        ticker = CustomTreesPlugin.tasks(plugin).timer(1, 1, this::tick);
        int removed = 0;
        // Folia: no world-wide entity scan from here; the chunk-load cleanup below removes leftovers.
        if (!CustomTreesPlugin.folia())
            for (World world : Bukkit.getWorlds()) removed += TimberGuards.cleanup(world.getEntitiesByClass(BlockDisplay.class));
        leftoversRemoved += removed;
        if (removed > 0) plugin.getLogger().info("Removed " + removed + " leftover timber displays");
        // Other plugins enable after CustomTrees (load: STARTUP): look for a second timber once everything is up.
        CustomTreesPlugin.tasks(plugin).now(this::checkConflicts);
        settings().registerSettings();
    }

    /** Finishes every running fell at once (drops land, displays go), then stops. */
    void stop() {
        boolean folia = CustomTreesPlugin.folia();
        for (TimberFell fell : new ArrayList<>(fells)) {
            // Folia stops the regions before the plugins: what cannot be finished stays (the displays are not saved).
            try { finishNow(fell); }
            catch (RuntimeException notOwned) { if (!folia) throw notOwned; }
        }
        fells.clear();
        scans.clear();
        clearIdleAxeMarks();
        progress.clear();
        limits.clear();
        claims.clear();
        if (ticker != null) { ticker.cancel(); ticker = null; }
        if (!folia) for (World world : Bukkit.getWorlds()) TimberGuards.cleanup(world.getEntitiesByClass(BlockDisplay.class));
    }

    // ---- personal settings (/vsettings) ----


    private static final org.bukkit.NamespacedKey FIRST_CUT = new org.bukkit.NamespacedKey("customtrees", "first_timber_cut");

    @EventHandler
    public void onFirstJoin(org.bukkit.event.player.PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (player.hasPlayedBefore() || !options.enabled() || !options.playerChoice()) return;
        player.getPersistentDataContainer().set(FIRST_CUT, org.bukkit.persistence.PersistentDataType.BYTE, (byte) 1);
    }

    private void singleLogHint(Player player) {
        if (options.sneaking() == TimberOptions.Sneaking.STANDING) lang.send(player, "timber.single-log");
    }

    private static final org.bukkit.NamespacedKey AXE_ID = new org.bukkit.NamespacedKey("customtrees", "timber_axe");
    private final Map<UUID, Long> refusalTimes = new java.util.concurrent.ConcurrentHashMap<>();

    static String axeId(ItemStack tool) {
        if (tool == null || !tool.hasItemMeta()) return null;
        return tool.getItemMeta().getPersistentDataContainer().get(AXE_ID, org.bukkit.persistence.PersistentDataType.STRING);
    }

    private final Map<String, UUID> markedAxes = new java.util.concurrent.ConcurrentHashMap<>();
    private int markerTicks;

    private void identifyAxe(Player player, ItemStack tool) {
        if (player.getGameMode() == GameMode.CREATIVE || options.durabilityPerLog() <= 0 || !TimberBlocks.axe(tool.getType())) return;
        String id = axeId(tool);
        if (id == null) {
            id = UUID.randomUUID().toString();
            var meta = tool.getItemMeta();
            meta.getPersistentDataContainer().set(AXE_ID, org.bukkit.persistence.PersistentDataType.STRING, id);
            tool.setItemMeta(meta);
            player.getInventory().setItemInMainHand(tool);
        }
        markedAxes.put(id, player.getUniqueId());
    }

    private void clearIdleAxeMarks() {
        if (markedAxes.isEmpty()) return;
        Set<String> active = new HashSet<>();
        for (TimberScan scan : scans) active.add(axeId(scan.tool));
        for (TimberFell fell : fells) active.add(axeId(fell.tool));
        markedAxes.entrySet().removeIf(entry -> {
            if (active.contains(entry.getKey())) return false;
            Player player = Bukkit.getPlayer(entry.getValue());
            String axe = entry.getKey();
            // The inventory belongs to the player's thread (Folia); at once on Paper's main thread.
            if (player != null) CustomTreesPlugin.forPlayer(plugin, player, () -> {
                int slot = axeSlot(player, axe);
                if (slot >= 0) {
                    ItemStack stack = player.getInventory().getItem(slot);
                    var meta = stack.getItemMeta();
                    meta.getPersistentDataContainer().remove(AXE_ID);
                    stack.setItemMeta(meta);
                    player.getInventory().setItem(slot, stack);
                }
            });
            return true;
        });
    }

    static int axeSlot(Player player, String id) {
        if (id == null) return -1;
        var inventory = player.getInventory();
        for (int i = 0; i < inventory.getSize(); i++)
            if (id.equals(axeId(inventory.getItem(i)))) return i;
        return -1;
    }

    private boolean inventorySaplings(Player player) {
        return plugin.core().settings().prefs().bool(plugin.owner(), player, "inventory-saplings", false);
    }




    /** Words of {@code /customtrees timber}; they write the same values as the two rows in /vsettings. */
    static final List<String> PERSONAL_WORDS = List.of("on", "off", "fall", "drop", "server");


    // ---- other timber plugins ----

    /** Name of an enabled timber plugin, or null. */
    static String otherTimber() {
        for (String name : OTHER_TIMBER_PLUGINS) {
            var other = Bukkit.getPluginManager().getPlugin(name);
            if (other != null && other.isEnabled()) return other.getName();
        }
        return null;
    }

    private void checkConflicts() {
        String found = otherTimber();
        conflict = found;
        String key = found == null ? "" : found + "/" + options.pauseForOtherTimber() + "/" + options.enabled();
        if (key.equals(reportedConflict)) return;
        reportedConflict = key;
        if (found == null || !options.enabled()) return;
        if (options.pauseForOtherTimber()) {
            plugin.getLogger().warning(found + " is installed, so the built-in CustomTrees timber is paused"
                    + " (timber.other-timber-plugins: pause). Remove " + found + " or set run-both to use the built-in timber.");
        } else {
            plugin.getLogger().warning(found + " and the built-in CustomTrees timber both run (timber.other-timber-plugins:"
                    + " run-both); both may react to the same chop. Pick one of them.");
        }
    }

    boolean paused() { return conflict != null && options.pauseForOtherTimber(); }

    @EventHandler
    public void onPluginEnable(PluginEnableEvent event) { if (ticker != null && event.getPlugin() != plugin.owner()) checkConflicts(); }

    @EventHandler
    public void onPluginDisable(PluginDisableEvent event) { if (ticker != null && event.getPlugin() != plugin.owner()) checkConflicts(); }

    /** Status line of {@code /customtrees status}. */
    String status() {
        TimberOptions o = options;
        return String.format(Locale.ROOT, "CustomTrees timber: enabled=%s, mode=%s, trigger=%s%s, paused-by=%s, felled=%d, blocks=%d, displays=%d, refused=%d, replanted=%d, running=%d, animated=%d/%d total, per-player-limit=%d, straight-over-cap=%d (player limit %d), chopping=%d, falling-per-player=%s",
                o.enabled(), o.mode().id(), o.trigger().id(), o.trigger() == TimberOptions.Trigger.PERCENT ? " " + o.trunkPercent() + "%" : "",
                paused() ? conflict : "none", felled, blocksRemoved, displaysSpawned, refused, replanted, fells.size() + scans.size(),
                limits.active(), o.maxFallingTrees(), o.playerFallLimit(), straightOverCap, straightOverPlayer, progress.size(),
                TimberStatusLine.perPlayerLine(limits.perPlayer(), id -> {
                    Player online = Bukkit.getPlayer(id);
                    return online == null ? null : online.getName();
                }))
                + String.format(Locale.ROOT, ", straight-too-big=%d, last-refusal=%s, peak-timber-tick=%.2fms, snow-taken-off=%d, leftover-displays-removed=%d",
                        straightTooBig, lastRefusal, cost.peakTickMs(), snowRemoved, leftoversRemoved)
                + (cost.newest() == null ? "" : ", last-fell: " + cost.newest().line());
    }


    // ---- chop ----

    /**
     * Block break and place go through Core's stages, so Core decides when they run among all Vystorm plugins.
     * The timber starts from a break that really happened and never touches the event (every further block gets its
     * own TimberBreakEvent): OBSERVE, the final outcome, never a cancelled event.
     */
    void handleBlockEvents(org.bukkit.plugin.Plugin owner, Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages stages) {
        stages.handle(owner, BlockBreakEvent.class, Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage.OBSERVE, this::onBreak);
    }

    /** Stage OBSERVE, registered in {@link #handleBlockEvents}. */
    public void onBreak(BlockBreakEvent event) {
        if (event instanceof TimberBreakEvent) return;
        TimberOptions o = options;
        if (!o.enabled() || paused()) return;
        Block block = event.getBlock();
        if (TimberBlocks.family(block.getType()) == null) return;
        Player player = event.getPlayer();
        if (player.getGameMode() == GameMode.SPECTATOR || !player.hasPermission(PERMISSION)) return;
        World world = block.getWorld();
        if (!o.worldAllowed(world.getName()) || !o.sneaking().allows(player.isSneaking())) return;
        ItemStack tool = player.getInventory().getItemInMainHand();
        if (o.requireAxe() && !TimberBlocks.axe(tool.getType())) return;
        if (!settings().personallyEnabled(player)) return;
        var firstCut = player.getPersistentDataContainer();
        if (firstCut != null && Byte.valueOf((byte) 1).equals(firstCut.get(FIRST_CUT, org.bukkit.persistence.PersistentDataType.BYTE))) {
            // a new player's first fell: tell once how to chop a single log instead
            firstCut.set(FIRST_CUT, org.bukkit.persistence.PersistentDataType.BYTE, (byte) 0);
            singleLogHint(player);
        }
        // master trees (1.53.0, up to 750,000 blocks) are never felled or animated: a break there stays one block
        if (plugin.masters() != null && plugin.masters().covers(world, block.getX(), block.getY(), block.getZ())) return;
        long position = TimberScanner.pack(block.getX(), block.getY(), block.getZ());
        // A log of a tree that is already coming down: that fell takes the rest; this break stays a plain break.
        if (claims.claimed(world.getUID(), position)) return;
        if (!CustomTreesPlugin.flags(plugin).allowedOrTell(TreeFlags.Key.TIMBER, player, block.getLocation())) return;
        identifyAxe(player, tool);
        long now = System.currentTimeMillis();
        if (o.trigger() == TimberOptions.Trigger.PERCENT) {
            ChopProgress.Cut cut = progress.find(world.getUID(), position, now);
            if (cut != null) {
                progress.chop(cut, position, now, o.percentMemorySeconds() * 1000L);
                plugin.actionBar(player, "timber.progress", "chopped", cut.chopped(), "required", cut.required);
                if (cut.ready()) fell(player, tool.clone(), world, cut.plan);
                return;
            }
        }
        // No per-player lock: every chop gets its own scan and fell, so a quick player fells several trees at once.
        TimberScan scan = new TimberScan(player, world, block, tool.clone(), o.trigger(), Math.min(SMALL_RADIUS, o.maxRadius()));
        scans.add(scan);
        regionTick(scan, block.getLocation());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        refusalTimes.remove(id);
        for (Iterator<TimberScan> it = scans.iterator(); it.hasNext(); ) {
            TimberScan scan = it.next();
            if (scan.playerId.equals(id) && !scan.async) it.remove();
        }
        // The feller's trees land at once: nothing of his stays half-way down after he left.
        for (TimberFell fell : new ArrayList<>(fells)) if (fell.playerId.equals(id)) endBroken(fell);
    }


    /**
     * What a block looks like as a display: leaves render the same whatever their distance or persistence, a log by
     * its type and axis; anything else by its full block state. Blocks of one look may share a scaled display.
     */
    static String look(BlockData data) {
        if (data instanceof Leaves) return data.getMaterial().name();
        if (data instanceof Orientable orientable) return data.getMaterial().name() + "|" + orientable.getAxis();
        return data.getAsString();
    }

    static long chunkKey(int cx, int cz) { return ((long) cx << 32) | (cz & 0xFFFFFFFFL); }

    static TimberScanner.Cell cell(BlockData data, boolean marked) {
        Material type = data.getMaterial();
        org.bukkit.Axis axis = data instanceof Orientable orientable ? orientable.getAxis() : null;
        if (data instanceof Leaves leaves) return new TimberScanner.Cell(type, axis, leaves.isPersistent(), leaves.getDistance(), marked);
        boolean hanging = data instanceof org.bukkit.block.data.Hangable hangable && hangable.isHanging();
        return new TimberScanner.Cell(type, axis, false, 7, marked, hanging);
    }

    /**
     * What a removed block leaves: water when it was waterlogged (mangrove roots and leaves in a swamp, 1.52.0; before,
     * the fell left holes of air in the water), air otherwise.
     */
    static Material leftBehind(BlockData data) {
        return data instanceof org.bukkit.block.data.Waterlogged wet && wet.isWaterlogged() ? Material.WATER : Material.AIR;
    }


    /** Cost of the last fells (newest last), as in {@code /customtrees status}. */
    List<String> costLines() { return cost.lines(); }

    /**
     * End of this tick's time budget for the timber ({@code performance.max-ms-per-tick}), System.nanoTime(). Per thread:
     * on Folia every region ticks its own fells at the same time.
     */
    private final ThreadLocal<long[]> deadline = ThreadLocal.withInitial(() -> new long[] {Long.MAX_VALUE});

    /** Whether this tick's timber time budget is used up (every loop still makes a little progress per tick). */
    private boolean overTime() { return System.nanoTime() > deadline.get()[0]; }

    private void tick() {
        if (++markerTicks == 20) { markerTicks = 0; clearIdleAxeMarks(); }
        // Folia: every scan and fell has its own timer on the thread of its tree's region (see regionTick).
        if (CustomTreesPlugin.folia()) return;
        long tickStart = System.nanoTime();
        deadline.get()[0] = tickStart + options.tickBudgetMillis() * 1_000_000L;
        try {
            int[] snapshotBudget = {SNAPSHOTS_PER_TICK};
            for (TimberScan scan : new ArrayList<>(scans)) tickScan(scan, snapshotBudget);
            int[] budgets = {options.checksPerTick(), options.blocksPerTick(), options.displaysPerTick()};
            for (TimberFell fell : new ArrayList<>(fells)) tickFell(fell, budgets);
        } catch (RuntimeException failure) {
            plugin.debug().high("[CustomTrees/Timber] Tick failed: " + failure);
        }
        if (!fells.isEmpty() || !scans.isEmpty()) cost.tick(System.nanoTime() - tickStart);
    }

    /**
     * Folia: one timer per scan or fell on the thread of its tree's region, each with a whole tick's budget. It stops
     * when the scan or fell is gone. Paper keeps the one shared timer above.
     */
    private void regionTick(Object work, Location at) {
        if (!CustomTreesPlugin.folia()) return;
        BukkitTask[] self = new BukkitTask[1];
        self[0] = CustomTreesPlugin.tasks(plugin).regionTimer(at, 1, 1, () -> {
            boolean alive = work instanceof TimberScan scan ? scans.contains(scan) : fells.contains((TimberFell) work);
            if (!alive) { if (self[0] != null) self[0].cancel(); return; }
            long tickStart = System.nanoTime();
            deadline.get()[0] = tickStart + options.tickBudgetMillis() * 1_000_000L;
            try {
                if (work instanceof TimberScan scan) tickScan(scan, new int[] {SNAPSHOTS_PER_TICK});
                else tickFell((TimberFell) work, new int[] {options.checksPerTick(), options.blocksPerTick(), options.displaysPerTick()});
            } catch (RuntimeException failure) {
                plugin.debug().high("[CustomTrees/Timber] Tick failed: " + failure);
            }
            cost.tick(System.nanoTime() - tickStart);
        });
    }

    private void tickScan(TimberScan scan, int[] snapshotBudget) {
                if (scan.async) return;
                if (!scan.player.isOnline()) { scans.remove(scan); return; }
                long scanStart = System.nanoTime();
                while (!scan.pending.isEmpty() && snapshotBudget[0] > 0 && (snapshotBudget[0] == SNAPSHOTS_PER_TICK || !overTime())) {
                    long[] chunk = scan.pending.removeLast();
                    int cx = (int) chunk[0], cz = (int) chunk[1];
                    if (!scan.world.isChunkLoaded(cx, cz)) continue;
                    var loaded = scan.world.getChunkAt(cx, cz);
                    long key = chunkKey(cx, cz);
                    scan.snapshots.put(key, loaded.getChunkSnapshot(false, false, false));
                    Set<Integer> marked = new HashSet<>();
                    if (plugin.fireGuard() != null) marked.addAll(plugin.fireGuard().markedPositions(loaded));
                    GlowstoneGuard glow = plugin.glowstoneGuard();
                    if (glow != null) marked.addAll(glow.trackedPositions(loaded));
                    if (!marked.isEmpty()) scan.marks.put(key, marked);
                    snapshotBudget[0]--;
                }
                long scanSpent = System.nanoTime() - scanStart;
                scan.mainNanos += scanSpent;
                scan.mainPeakNanos = Math.max(scan.mainPeakNanos, scanSpent);
                scan.mainTicks++;
                if (scan.pending.isEmpty()) launch(scan);
    }

    private void tickFell(TimberFell fell, int[] budgets) {
                Phase before = fell.phase;
                fell.tickUpdates = 0;
                fell.landing = 0;
                long start = System.nanoTime();
                try { fell.step(budgets); }
                catch (RuntimeException failure) {
                    // One broken fell must neither freeze (its displays would hang in the air) nor stop the others.
                    plugin.debug().high("[CustomTrees/Timber] Fell failed, finishing it at once: " + failure);
                    endBroken(fell);
                    return;
                }
                long spent = System.nanoTime() - start - fell.landing;
                if (before == Phase.ANIMATE) fell.stats.anim(spent, fell.tickUpdates);
                else if (before != Phase.DONE) fell.stats.chop(before.ordinal(), spent);
    }

    private void launch(TimberScan scan) {
        scan.async = true;
        TimberOptions o = options;
        TimberScanner.Limits scanLimits = new TimberScanner.Limits(o.maxBlocks(), scan.radius, o.maxHeight(), o.minLeaves(), o.naturalGround(), o.maxRadius());
        TimberSnapshotView view = new TimberSnapshotView(Map.copyOf(scan.snapshots), Map.copyOf(scan.marks),
                TimberScanner.pack(scan.ox, scan.oy, scan.oz), scan.origin, scan.world.getMinHeight(), scan.world.getMaxHeight());
        boolean lookup = o.coreProtectCheck() || o.onlyGeneratedTrees();
        CustomTreesPlugin.tasks(plugin).async(() -> {
            TimberScanner.Result result;
            TimberGuards.History history = TimberGuards.History.UNKNOWN;
            try {
                result = TimberScanner.scan(view, scan.ox, scan.oy, scan.oz, scan.trigger, scanLimits);
                if (result.tree() && lookup && coreProtect.available()) {
                    List<Long> sample = new ArrayList<>(result.slice());
                    sample.addAll(TimberMath.sample(result.logs(), 24));
                    history = coreProtect.history(scan.world, TimberMath.sample(sample, 48));
                }
            } catch (RuntimeException failure) {
                plugin.debug().high("[CustomTrees/Timber] Tree scan failed: " + failure);
                result = TimberScanner.Result.rejected(TimberScanner.Verdict.NOT_A_LOG);
            }
            TimberScanner.Result done = result;
            TimberGuards.History known = history;
            if (!plugin.isEnabled()) return;
            CustomTreesPlugin.tasks(plugin).region(new Location(scan.world, scan.ox, scan.oy, scan.oz), () -> scanned(scan, done, known));
        });
    }

    private void scanned(TimberScan scan, TimberScanner.Result result, TimberGuards.History history) {
        TimberOptions o = options;
        if (result.verdict() == TimberScanner.Verdict.OUTSIDE_VIEW && scan.radius < o.maxRadius()) {
            scan.async = false;
            scan.plan(o.maxRadius());
            return;
        }
        scans.remove(scan);
        Player player = scan.player;
        if (!result.tree() || !player.isOnline()
                || !TimberGuards.originAccepted(result.markedBlocks(), history, o.coreProtectCheck(), o.onlyGeneratedTrees())) {
            refused++;
            lastRefusal = !result.tree() ? result.verdict().name() : !player.isOnline() ? "OFFLINE" : "ORIGIN";
            if (player.isOnline() && (result.verdict() == TimberScanner.Verdict.TOO_LARGE || result.verdict() == TimberScanner.Verdict.OUTSIDE_VIEW))
                plugin.actionBar(player, "timber.too-large");
            else if (player.isOnline() && (result.verdict() == TimberScanner.Verdict.FOREIGN_BLOCK || result.verdict() == TimberScanner.Verdict.NOT_GROUNDED)
                    && System.currentTimeMillis() >= refusalTimes.getOrDefault(player.getUniqueId(), 0L)) {
                refusalTimes.put(player.getUniqueId(), System.currentTimeMillis() + 5000);
                plugin.actionBar(player, result.verdict() == TimberScanner.Verdict.FOREIGN_BLOCK ? "timber.built" : "timber.soil");
            }
            return;
        }
        if (decide(player, result.size()) == null) return;
        // Another chop of the same tree finished its scan first: that fell already takes this tree.
        if (claims.anyClaimed(scan.world.getUID(), result.logs())) return;
        long origin = TimberScanner.pack(scan.ox, scan.oy, scan.oz);
        if (scan.trigger == TimberOptions.Trigger.PERCENT) {
            ChopProgress.Cut cut = progress.start(scan.world.getUID(), result, origin, o.trunkPercent(),
                    System.currentTimeMillis(), o.percentMemorySeconds() * 1000L);
            plugin.actionBar(player, "timber.progress", "chopped", cut.chopped(), "required", cut.required);
            if (!cut.ready()) return;
        }
        TimberFell started = fell(player, scan.tool, scan.world, result);
        if (started != null) started.stats.scan(scan.mainNanos, scan.mainPeakNanos, scan.mainTicks);
    }

    // ---- fell ----

    enum Phase { CHECK, SPAWN, REMOVE, ANIMATE, DONE }

    record Approved(long pos, BlockData data, int part, boolean drops, boolean logToCoreProtect) {}

    /**
     * What a worker thread works out for a fall (no world access): the keyframe ticks, the displays (pieces) and the
     * order in which the real blocks go (each piece's blocks right after the piece, then those no piece shows).
     */
    record FallPlan(int[] frames, List<TimberMath.Piece> pieces, int[] removal, int[] pieceEnd) {
        static FallPlan make(List<Approved> approved, int total, double finalAngle, double radius,
                double pivotX, double pivotY, double pivotZ, int budget) {
            int[] frames = TimberMath.keyframes(total, finalAngle, TimberMath.KEYFRAME_ERROR_DEGREES,
                    TimberMath.maxSegmentDegrees(radius, TimberMath.KEYFRAME_SAG_BLOCKS));
            int bx = (int) Math.floor(pivotX), bz = (int) Math.floor(pivotZ);
            List<int[]> blocks = new ArrayList<>(approved.size());
            Map<String, Integer> looks = new HashMap<>();
            for (Approved a : approved)
                blocks.add(new int[] {TimberScanner.x(a.pos()) - bx, TimberScanner.y(a.pos()) - (int) pivotY, TimberScanner.z(a.pos()) - bz,
                        a.part(), looks.computeIfAbsent(look(a.data()), key -> looks.size())});
            List<TimberMath.Piece> pieces = TimberMath.pieces(blocks, budget);
            boolean[] covered = new boolean[approved.size()];
            int[] removal = new int[approved.size()];
            int[] pieceEnd = new int[pieces.size()];
            int n = 0;
            for (int k = 0; k < pieces.size(); k++) {
                for (int i : pieces.get(k).covers()) if (!covered[i]) { covered[i] = true; removal[n++] = i; }
                pieceEnd[k] = n;
            }
            for (int i = 0; i < covered.length; i++) if (!covered[i]) removal[n++] = i;
            return new FallPlan(frames, pieces, removal, pieceEnd);
        }
    }

    /** The breaking player's mode for this tree, or null when only the chopped log breaks ({@link TimberOptions#decide}). */
    private TimberOptions.Mode decide(Player player, TimberOptions.SizeClass size) {
        return options.decide(player.hasPermission(PERMISSION), personallyEnabled(player), personalMode(player), size);
    }

    /**
     * Starts the fell of a scanned tree. Each fell is independent (own blocks, drops, displays, cleanup). A tree whose
     * trunk already belongs to a running fell is left to that fell; crown blocks of a neighbour that is coming down are
     * left out. Over the cap of animated falls the tree is not refused: it comes down straight, without displays.
     */
    private TimberFell fell(Player player, ItemStack tool, World world, TimberScanner.Result plan) {
        TimberOptions o = options;
        TimberOptions.Mode mode = decide(player, plan.size());
        if (mode == null) return null;
        UUID worldId = world.getUID();
        if (claims.anyClaimed(worldId, plan.logs())) return null;
        boolean creative = player.getGameMode() == GameMode.CREATIVE;
        int damage = creative ? 0 : TimberDrops.damage(Math.max(0, plan.logs().size() - 1), o.durabilityPerLog());
        int startingAxeSlot = axeSlot(player, axeId(tool));
        if (damage > 0 && axeId(tool) != null && startingAxeSlot < 0) return null;
        if (o.spareTool() && damage > 0 && !toolSurvives(startingAxeSlot < 0 ? tool : player.getInventory().getItem(startingAxeSlot), damage)) {
            plugin.actionBar(player, "timber.tool-spared");
            return null;
        }
        if (mode == TimberOptions.Mode.FALL && o.maxFallBlocks() > 0 && plan.blocks() > o.maxFallBlocks()) {
            // Too big to animate cheaply: comes down straight, like a tree over the limits.
            mode = TimberOptions.Mode.DROP;
            straightTooBig++;
            plugin.actionBar(player, "timber.too-big-to-fall");
        }
        int units = TimberMath.fallUnits(plan.blocks(), o.maxDisplays());
        TimberGuards.Slot admitted = limits.admit(mode, worldId, player.getUniqueId(), fallLimit(player, o), o, units);
        boolean slot = admitted == TimberGuards.Slot.GRANTED;
        if (admitted != null && !slot) {
            mode = TimberOptions.Mode.DROP;
            straightOverCap++;
            if (admitted == TimberGuards.Slot.PLAYER_FULL) straightOverPlayer++;
            plugin.actionBar(player, admitted == TimberGuards.Slot.PLAYER_FULL ? "timber.busy-player" : "timber.busy");
        }
        TimberFell fell = new TimberFell(this, player, tool, world, plan, claims.free(worldId, plan.crown()), claims.free(worldId, plan.attachments()),
                mode, slot, creative, o);
        fell.units = units;
        claims.claim(fell, worldId, fell.order);
        fells.add(fell);
        regionTick(fell, fell.at());
        return fell;
    }

    /**
     * How many trees this player may have falling with animation at once. The one lookup of the per-player limit:
     * a permission-based override (planned as a family-wide Core limit helper) belongs here.
     */
    static int fallLimit(Player player, TimberOptions o) {
        return o.playerFallLimit();
    }

    private static boolean toolSurvives(ItemStack tool, int damage) {
        ItemMeta meta = tool.getItemMeta();
        if (!(meta instanceof Damageable damageable)) return true;
        int max = damageable.hasMaxDamage() ? damageable.getMaxDamage() : tool.getType().getMaxDurability();
        // +1: the chopped log's own wear is applied after the break event.
        return TimberDrops.toolSurvives(max, damageable.getDamage() + 1, damage,
                tool.getEnchantmentLevel(Enchantment.UNBREAKING), meta.isUnbreakable());
    }


    /**
     * Removes the snow layers lying on {@code below} (a block the timber just took away without physics, so vanilla
     * never drops them): the whole stack of layers, nothing else. Returns how many layers went.
     */
    static int clearSnowAbove(Block below) { return clearSnowAbove(below, 16); }

    static int clearSnowAbove(Block below, int limit) {
        int cleared = 0;
        Block up = below.getRelative(org.bukkit.block.BlockFace.UP);
        while (cleared < Math.min(16, limit) && up.getY() < up.getWorld().getMaxHeight() && up.getType() == Material.SNOW) {
            up.setType(Material.AIR, false);
            cleared++;
            up = up.getRelative(org.bukkit.block.BlockFace.UP);
        }
        return cleared;
    }

    static List<ItemStack> merge(List<ItemStack> items) {
        return TimberDrops.merge(items, ItemStack::isSimilar, ItemStack::getAmount, ItemStack::getMaxStackSize,
                (item, amount) -> { ItemStack copy = item.clone(); copy.setAmount(amount); return copy; });
    }

    /** A fell whose step threw: land it at once; if that fails too, drop it and take its displays away. */
    private void endBroken(TimberFell fell) {
        try { finishNow(fell); }
        catch (RuntimeException again) {
            plugin.debug().high("[CustomTrees/Timber] Fell could not land, removed: " + again);
            fell.abort();
        } finally {
            if (fells.remove(fell)) fell.releaseSlots();
            for (BlockDisplay display : fell.displays) display.remove();
            fell.displays.clear();
        }
    }

    /** Ends a fell at once: unchecked fells are dropped, started ones remove the rest and land immediately. */
    private void finishNow(TimberFell fell) {
        if (fell.phase == Phase.CHECK || fell.phase == Phase.DONE) { fell.abort(); return; }
        if (fell.phase == Phase.SPAWN) { fell.abort(); return; }
        if (fell.phase == Phase.REMOVE) {
            if (fell.mode == TimberOptions.Mode.FALL) {
                while (fell.removeCursor < fell.removal.length) fell.removeOne(fell.approved.get(fell.removal[fell.removeCursor++]));
            } else while (fell.index < fell.approved.size()) fell.removeOne(fell.approved.get(fell.index++));
        }
        fell.finish();
    }

    @EventHandler
    public void onChunkUnload(ChunkUnloadEvent event) {
        int cx = event.getChunk().getX(), cz = event.getChunk().getZ();
        for (TimberFell fell : new ArrayList<>(fells)) if (fell.world.equals(event.getWorld()) && fell.touches(cx, cz)) endBroken(fell);
        leftoversRemoved += TimberGuards.cleanup(List.of(event.getChunk().getEntities()));
    }

    /** Timber displays in loaded chunks that no running fell owns (leftovers), optionally removed. */
    Set<UUID> leftoverIds(World world, java.util.function.Predicate<Location> where) {
        Set<Entity> running = new HashSet<>();
        for (TimberFell fell : fells) running.addAll(fell.displays);
        Set<UUID> found = new HashSet<>();
        for (BlockDisplay display : world.getEntitiesByClass(BlockDisplay.class))
            if (TimberGuards.isTimberDisplay(display) && !running.contains(display) && where.test(display.getLocation()))
                found.add(display.getUniqueId());
        return found;
    }

    int removeLeftovers(World world, Set<UUID> preview, java.util.function.Predicate<Location> where) {
        if (preview.isEmpty()) return 0;
        int removed = 0;
        for (UUID id : leftoverIds(world, where)) {
            if (!preview.contains(id)) continue;
            Entity entity = plugin.core().compat().platform().getEntity(world, id);
            if (entity != null) { entity.remove(); removed++; }
        }
        leftoversRemoved += removed;
        return removed;
    }

    @EventHandler
    public void onEntitiesLoad(EntitiesLoadEvent event) {
        List<Entity> stale = new ArrayList<>();
        for (Entity entity : event.getEntities()) if (TimberGuards.isTimberDisplay(entity)) stale.add(entity);
        if (stale.isEmpty()) return;
        // Not ours if a running fell owns it.
        Set<Entity> running = new HashSet<>();
        for (TimberFell fell : fells) running.addAll(fell.displays);
        stale.removeIf(running::contains);
        leftoversRemoved += TimberGuards.cleanup(stale);
    }

    /** {@link #overTime} for TimberFell: static, so a mocked TimberFeature in tests keeps the real private method. */
    static boolean overTime(TimberFeature plugin) { return plugin.overTime(); }

    /** {@link #inventorySaplings} for TimberFell: static, so a mocked TimberFeature in tests keeps the real private method. */
    static boolean inventorySaplings(TimberFeature plugin, Player player) { return plugin.inventorySaplings(player); }

    /** {@link #singleLogHint} for TimberSettings: static, so a mocked TimberFeature in tests keeps the real private method. */
    static void singleLogHint(TimberFeature plugin, Player player) { plugin.singleLogHint(player); }
}
