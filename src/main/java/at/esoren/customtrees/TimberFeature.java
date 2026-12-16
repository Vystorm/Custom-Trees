package at.esoren.customtrees;

import Vystorm.vystorm_core._parsersDebuggerEtc.debugger.DebugMessages;
import Vystorm.vystorm_core._uiMethods.settings.Setting;
import Vystorm.vystorm_core._uiMethods.settings.SettingsSection;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.region.Region;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Bukkit;
import org.bukkit.ChunkSnapshot;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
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
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.event.server.PluginEnableEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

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
    static final List<String> OTHER_TIMBER_PLUGINS = List.of("SmoothTimber", "UltimateTimber", "TreeAssist",
            "TreeCapitator", "TreeFeller", "Timber", "TimberX", "Lumberjack", "LumberJack", "TreeTimber", "FastTreeFeller");
    static final String PERMISSION = "customtrees.timber";
    static final String PREF_USE = "timber-use", PREF_MODE = "timber-mode", SECTION_ID = "timber";
    private static final int SMALL_RADIUS = 12, CROWN_MARGIN = 8, SNAPSHOTS_PER_TICK = 16,
            PER_BLOCK_CHECK_LIMIT = 4096, LEAF_DROP_SAMPLE = 600, DROP_CELL = 3, MERGE_AT = 256, OBSTACLE_SAMPLE = 300;

    private final CustomTreesPlugin plugin;
    private final Lang lang;
    private volatile TimberOptions options = TimberOptions.DEFAULTS;
    private final ChopProgress progress = new ChopProgress();
    private final TimberGuards.Limits limits = new TimberGuards.Limits();
    private final TimberClaims claims = new TimberClaims();
    private final TimberCoreProtect coreProtect = new TimberCoreProtect();
    // Chops of players in different regions arrive on their own threads (Folia): copy-on-write lists.
    private final List<Scan> scans = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final List<Fell> fells = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final TimberCost cost = new TimberCost();
    private volatile String conflict;
    private String reportedConflict = "";
    private String lastRefusal = "none";
    private BukkitTask ticker;
    private boolean settingsRegistered;
    private long felled, blocksRemoved, displaysSpawned, refused, replanted, straightOverCap, straightOverPlayer, straightTooBig,
            snowRemoved, leftoversRemoved;

    TimberFeature(CustomTreesPlugin plugin, Lang lang) {
        this.plugin = plugin;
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
        registerSettings();
    }

    /** Finishes every running fell at once (drops land, displays go), then stops. */
    void stop() {
        boolean folia = CustomTreesPlugin.folia();
        for (Fell fell : new ArrayList<>(fells)) {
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

    private void registerSettings() {
        if (settingsRegistered) return;
        try {
            LinkedHashMap<String, String> modes = new LinkedHashMap<>();
            modes.put("server", lang.ref("timber.player.mode-server"));
            modes.put("drop", lang.ref("timber.player.mode-drop"));
            modes.put("fall", lang.ref("timber.player.mode-fall"));
            SettingsSection section = SettingsSection.player(SECTION_ID, lang.ref("timber.player.title"),
                    lang.ref("timber.player.description"), List.of(
                            Setting.toggle(PREF_USE, lang.ref("timber.player.use.label"), lang.ref("timber.player.use.description"),
                                    this::personalPreference,
                                    (player, value) -> {
                                        if (!options.playerChoice()) return lang.ref("timber.player.locked");
                                        plugin.core().settings().prefs().setBool(plugin.owner(), player, PREF_USE, value);
                                        if (value) singleLogHint(player);
                                        return null;
                                    }).permission(PERMISSION),
                            Setting.choice(PREF_MODE, lang.ref("timber.player.mode.label"), lang.ref("timber.player.mode.description"), modes,
                                    player -> TimberOptions.PlayerMode.parse(plugin.core().settings().prefs().text(plugin.owner(), player, PREF_MODE, "server")).id(),
                                    (player, value) -> {
                                        if (!options.playerChoice()) return lang.ref("timber.player.locked");
                                        plugin.core().settings().prefs().setText(plugin.owner(), player, PREF_MODE, TimberOptions.PlayerMode.parse(value).id());
                                        return null;
                                    }).permission(PERMISSION),
                            Setting.toggle("inventory-saplings", lang.ref("timber.inventory-saplings"), lang.ref("timber.inventory-saplings-help"),
                                    this::inventorySaplings, (player, value) -> {
                                        plugin.core().settings().prefs().setBool(plugin.owner(), player, "inventory-saplings", value);
                                        return null;
                                    }).permission(PERMISSION)));
            plugin.core().settings().register(plugin.owner(), section);
            settingsRegistered = true;
        } catch (RuntimeException failure) {
            DebugMessages.mid("[CustomTrees/Timber] Personal timber settings unavailable: " + failure);
        }
    }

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

    private static String axeId(ItemStack tool) {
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
        for (Scan scan : scans) active.add(axeId(scan.tool));
        for (Fell fell : fells) active.add(axeId(fell.tool));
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

    private static int axeSlot(Player player, String id) {
        if (id == null) return -1;
        var inventory = player.getInventory();
        for (int i = 0; i < inventory.getSize(); i++)
            if (id.equals(axeId(inventory.getItem(i)))) return i;
        return -1;
    }

    private boolean inventorySaplings(Player player) {
        return plugin.core().settings().prefs().bool(plugin.owner(), player, "inventory-saplings", false);
    }

    private boolean personalPreference(Player player) {
        var data = player.getPersistentDataContainer();
        // Timber stays on by default for everyone, new players included (released behaviour since 1.0)
        boolean fallback = true;
        try { return plugin.core().settings().prefs().bool(plugin.owner(), player, PREF_USE, fallback); }
        catch (RuntimeException unavailable) { return fallback; }
    }

    private boolean personallyEnabled(Player player) {
        if (!options.playerChoice()) return true;
        return personalPreference(player);
    }

    private TimberOptions.PlayerMode personalMode(Player player) {
        if (!options.playerChoice()) return TimberOptions.PlayerMode.SERVER;
        try { return TimberOptions.PlayerMode.parse(plugin.core().settings().prefs().text(plugin.owner(), player, PREF_MODE, "server")); }
        catch (RuntimeException failure) { return TimberOptions.PlayerMode.SERVER; }
    }

    /** Words of {@code /customtrees timber}; they write the same values as the two rows in /vsettings. */
    static final List<String> PERSONAL_WORDS = List.of("on", "off", "fall", "drop", "server");

    /**
     * {@code /customtrees timber [on|off|fall|drop|server]}: the player's own timber switch and mode (same store as
     * /vsettings → Timber). Without a word it shows the current choice. Locked while {@code player-choice} is false.
     */
    void personalCommand(Player player, String word) {
        String choice = word == null ? null : word.trim().toLowerCase(Locale.ROOT);
        if (choice != null && !PERSONAL_WORDS.contains(choice)) { lang.send(player, "timber.player.usage"); return; }
        if (choice != null) {
            if (!options.playerChoice()) { lang.send(player, "timber.player.locked-chat"); return; }
            var prefs = plugin.core().settings().prefs();
            switch (choice) {
                case "on" -> prefs.setBool(plugin.owner(), player, PREF_USE, true);
                case "off" -> prefs.setBool(plugin.owner(), player, PREF_USE, false);
                default -> {
                    prefs.setBool(plugin.owner(), player, PREF_USE, true);
                    prefs.setText(plugin.owner(), player, PREF_MODE, TimberOptions.PlayerMode.parse(choice).id());
                }
            }
        }
        if (choice != null && !"off".equals(choice)) singleLogHint(player);
        String key = !personallyEnabled(player) ? "timber.player.state-off" : switch (personalMode(player)) {
            case DROP -> "timber.player.mode-drop";
            case FALL -> "timber.player.mode-fall";
            case SERVER -> "timber.player.mode-server";
        };
        String state = lang.plain(player, key);
        lang.send(player, "timber.player.now", "state", state);
    }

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
                perPlayerLine(limits.perPlayer(), id -> {
                    Player online = Bukkit.getPlayer(id);
                    return online == null ? null : online.getName();
                }))
                + String.format(Locale.ROOT, ", straight-too-big=%d, last-refusal=%s, peak-timber-tick=%.2fms, snow-taken-off=%d, leftover-displays-removed=%d",
                        straightTooBig, lastRefusal, cost.peakTickMs(), snowRemoved, leftoversRemoved)
                + (cost.newest() == null ? "" : ", last-fell: " + cost.newest().line());
    }

    /**
     * {@code name=count} of the ONLINE players with animated falls in progress (names sorted), or {@code none}; trees
     * of a player who left are still in the total until they land.
     */
    static String perPlayerLine(Map<UUID, Integer> counts, java.util.function.Function<UUID, String> onlineName) {
        java.util.TreeMap<String, Integer> named = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        counts.forEach((id, count) -> {
            String name = onlineName.apply(id);
            if (name != null && count > 0) named.merge(name, count, Integer::sum);
        });
        if (named.isEmpty()) return "none";
        StringBuilder line = new StringBuilder();
        named.forEach((name, count) -> line.append(line.isEmpty() ? "" : " ").append(name).append('=').append(count));
        return line.toString();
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
        if (!personallyEnabled(player)) return;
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
        Scan scan = new Scan(player, world, block, tool.clone(), o.trigger(), Math.min(SMALL_RADIUS, o.maxRadius()));
        scans.add(scan);
        regionTick(scan, block.getLocation());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        refusalTimes.remove(id);
        for (Iterator<Scan> it = scans.iterator(); it.hasNext(); ) {
            Scan scan = it.next();
            if (scan.playerId.equals(id) && !scan.async) it.remove();
        }
        // The feller's trees land at once: nothing of his stays half-way down after he left.
        for (Fell fell : new ArrayList<>(fells)) if (fell.playerId.equals(id)) endBroken(fell);
    }

    /** Chunk snapshots and CustomTrees markers around one chop, captured over a few ticks, then scanned off-thread. */
    private final class Scan {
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

        Scan(Player player, World world, Block block, ItemStack tool, TimberOptions.Trigger trigger, int radius) {
            this.player = player;
            this.playerId = player.getUniqueId();
            this.world = world;
            this.ox = block.getX(); this.oy = block.getY(); this.oz = block.getZ();
            this.origin = cell(block.getBlockData(), false);
            this.tool = tool;
            this.trigger = trigger;
            plan(radius);
        }

        void plan(int newRadius) {
            radius = newRadius;
            int reach = radius + CROWN_MARGIN;
            for (int cx = (ox - reach) >> 4; cx <= (ox + reach) >> 4; cx++)
                for (int cz = (oz - reach) >> 4; cz <= (oz + reach) >> 4; cz++)
                    if (!snapshots.containsKey(chunkKey(cx, cz))) pending.add(new long[] {cx, cz});
        }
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

    /** Snapshot-backed view; the chopped log itself is overlaid (it may be gone from the world already). */
    private static final class SnapshotView implements TimberScanner.View {
        private final Map<Long, ChunkSnapshot> chunks;
        private final Map<Long, Set<Integer>> marks;
        private final long origin;
        private final TimberScanner.Cell originCell;
        private final int minY, maxY;

        SnapshotView(Map<Long, ChunkSnapshot> chunks, Map<Long, Set<Integer>> marks, long origin, TimberScanner.Cell originCell, int minY, int maxY) {
            this.chunks = chunks; this.marks = marks; this.origin = origin; this.originCell = originCell; this.minY = minY; this.maxY = maxY;
        }

        @Override
        public TimberScanner.Cell at(int x, int y, int z) {
            if (y < minY || y >= maxY) return TimberScanner.Cell.of(Material.VOID_AIR);
            if (TimberScanner.pack(x, y, z) == origin) return originCell;
            long key = chunkKey(x >> 4, z >> 4);
            ChunkSnapshot snapshot = chunks.get(key);
            if (snapshot == null) return null;
            Set<Integer> marked = marks.get(key);
            return cell(snapshot.getBlockData(x & 15, y, z & 15),
                    marked != null && marked.contains(TreeFireGuard.pack(x, y, z)));
        }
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
            for (Scan scan : new ArrayList<>(scans)) tickScan(scan, snapshotBudget);
            int[] budgets = {options.checksPerTick(), options.blocksPerTick(), options.displaysPerTick()};
            for (Fell fell : new ArrayList<>(fells)) tickFell(fell, budgets);
        } catch (RuntimeException failure) {
            DebugMessages.high("[CustomTrees/Timber] Tick failed: " + failure);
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
            boolean alive = work instanceof Scan scan ? scans.contains(scan) : fells.contains((Fell) work);
            if (!alive) { if (self[0] != null) self[0].cancel(); return; }
            long tickStart = System.nanoTime();
            deadline.get()[0] = tickStart + options.tickBudgetMillis() * 1_000_000L;
            try {
                if (work instanceof Scan scan) tickScan(scan, new int[] {SNAPSHOTS_PER_TICK});
                else tickFell((Fell) work, new int[] {options.checksPerTick(), options.blocksPerTick(), options.displaysPerTick()});
            } catch (RuntimeException failure) {
                DebugMessages.high("[CustomTrees/Timber] Tick failed: " + failure);
            }
            cost.tick(System.nanoTime() - tickStart);
        });
    }

    private void tickScan(Scan scan, int[] snapshotBudget) {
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

    private void tickFell(Fell fell, int[] budgets) {
                Phase before = fell.phase;
                fell.tickUpdates = 0;
                fell.landing = 0;
                long start = System.nanoTime();
                try { fell.step(budgets); }
                catch (RuntimeException failure) {
                    // One broken fell must neither freeze (its displays would hang in the air) nor stop the others.
                    DebugMessages.high("[CustomTrees/Timber] Fell failed, finishing it at once: " + failure);
                    endBroken(fell);
                    return;
                }
                long spent = System.nanoTime() - start - fell.landing;
                if (before == Phase.ANIMATE) fell.stats.anim(spent, fell.tickUpdates);
                else if (before != Phase.DONE) fell.stats.chop(before.ordinal(), spent);
    }

    private void launch(Scan scan) {
        scan.async = true;
        TimberOptions o = options;
        TimberScanner.Limits scanLimits = new TimberScanner.Limits(o.maxBlocks(), scan.radius, o.maxHeight(), o.minLeaves(), o.naturalGround(), o.maxRadius());
        SnapshotView view = new SnapshotView(Map.copyOf(scan.snapshots), Map.copyOf(scan.marks),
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
                DebugMessages.high("[CustomTrees/Timber] Tree scan failed: " + failure);
                result = TimberScanner.Result.rejected(TimberScanner.Verdict.NOT_A_LOG);
            }
            TimberScanner.Result done = result;
            TimberGuards.History known = history;
            if (!plugin.isEnabled()) return;
            CustomTreesPlugin.tasks(plugin).region(new Location(scan.world, scan.ox, scan.oy, scan.oz), () -> scanned(scan, done, known));
        });
    }

    private void scanned(Scan scan, TimberScanner.Result result, TimberGuards.History history) {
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
        Fell started = fell(player, scan.tool, scan.world, result);
        if (started != null) started.stats.scan(scan.mainNanos, scan.mainPeakNanos, scan.mainTicks);
    }

    // ---- fell ----

    private enum Phase { CHECK, SPAWN, REMOVE, ANIMATE, DONE }

    private record Approved(long pos, BlockData data, int part, boolean drops, boolean logToCoreProtect) {}

    /**
     * What a worker thread works out for a fall (no world access): the keyframe ticks, the displays (pieces) and the
     * order in which the real blocks go (each piece's blocks right after the piece, then those no piece shows).
     */
    private record FallPlan(int[] frames, List<TimberMath.Piece> pieces, int[] removal, int[] pieceEnd) {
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
    private Fell fell(Player player, ItemStack tool, World world, TimberScanner.Result plan) {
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
        Fell fell = new Fell(player, tool, world, plan, claims.free(worldId, plan.crown()), claims.free(worldId, plan.attachments()),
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

    private final class Fell {
        final Player player;
        final UUID playerId;
        final String playerName;
        final ItemStack tool;
        final World world;
        final TimberScanner.Result plan;
        final TimberOptions.Mode mode;
        /** Holds one of the animated-fall slots ({@link TimberGuards.Limits}). */
        final boolean slot;
        final boolean creative;
        final TimberOptions o;
        /** This fell's own crown and attachments: blocks a neighbouring fell already owns are left out. */
        final List<Long> crown, attachments;
        final List<Long> order = new ArrayList<>();
        final List<Region> regions;
        final Map<Long, Boolean> cellDecision = new HashMap<>();
        final boolean batched;
        final List<Approved> approved = new ArrayList<>();
        final List<Block> unmark = new ArrayList<>();
        final Map<Long, List<ItemStack>> drops = new HashMap<>();
        /** Loot of each log block state of this tree (asked once per state, copied per block below). */
        final Map<BlockData, Collection<ItemStack>> logDrops = new HashMap<>();
        final int leafEvery;
        Phase phase = Phase.CHECK;
        int index, leafIndex, logsRemoved;
        // fall animation
        final List<BlockDisplay> displays = new ArrayList<>();
        final List<float[]> offsets = new ArrayList<>();
        double pivotX, pivotY, pivotZ, finalAngle;
        double[] axis;
        int fallTick, fallTotal;
        List<double[]> impact = List.of();
        final TimberCost.Fell stats = new TimberCost.Fell();
        int tickUpdates;
        long landing;
        /** Animated-fall units this tree holds ({@link TimberMath#fallUnits}). */
        int units = 1;
        // display plan of a fall: pieces are spawned in batches, each batch's blocks removed in the same tick
        List<TimberMath.Piece> pieces = List.of();
        int[] removal = new int[0], pieceEnd = new int[0];
        int pieceCursor, removeCursor, removeUntil;
        int[] frames = {0, 1};
        int frame;
        Location anchor;
        float viewRange = 1f;
        List<Player> viewers = List.of();
        /** The worker is making the fall plan; the fell waits in SPAWN. */
        boolean planning;

        /** Where the tree stands: its fell runs on this region's thread (Folia). */
        Location at() { return new Location(world, plan.pivotX(), plan.cutY(), plan.pivotZ()); }

        Fell(Player player, ItemStack tool, World world, TimberScanner.Result plan, List<Long> crown, List<Long> attachments,
                TimberOptions.Mode mode, boolean slot, boolean creative, TimberOptions o) {
            this.player = player;
            this.playerId = player.getUniqueId();
            this.playerName = player.getName();
            this.tool = tool;
            this.world = world;
            this.plan = plan;
            this.crown = crown;
            this.attachments = attachments;
            this.mode = mode;
            this.slot = slot;
            this.creative = creative;
            this.o = o;
            order.addAll(plan.logs());
            order.addAll(crown);
            order.addAll(attachments);
            batched = crown.size() > PER_BLOCK_CHECK_LIMIT;
            leafEvery = Math.max(1, (int) Math.ceil(crown.size() / (double) LEAF_DROP_SAMPLE));
            int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
            for (long p : order) {
                minX = Math.min(minX, TimberScanner.x(p)); maxX = Math.max(maxX, TimberScanner.x(p));
                minZ = Math.min(minZ, TimberScanner.z(p)); maxZ = Math.max(maxZ, TimberScanner.z(p));
            }
            List<Region> found;
            try { found = order.isEmpty() ? List.of() : plugin.core().area().regions().intersecting(world.getUID(), minX, minZ, maxX, maxZ); }
            catch (RuntimeException failure) { found = List.of(); }
            regions = found;
            pivotX = plan.pivotX();
            pivotY = plan.cutY();
            pivotZ = plan.pivotZ();
        }

        int part(int i) {
            int logs = plan.logs().size(), leaves = crown.size();
            return i < logs ? 0 : i < logs + leaves ? 1 : 2;
        }

        boolean matches(int part, Material type) {
            return switch (part) {
                case 0 -> TimberBlocks.trunk(plan.family(), type);
                case 1 -> TimberBlocks.leaves(type) || TimberBlocks.cap(type);
                default -> TimberBlocks.attachment(type) || type == Material.GLOWSTONE || TimberBlocks.rootOf(type, plan.family())
                        || type == Material.MANGROVE_PROPAGULE || TimberBlocks.carpet(type);
            };
        }

        boolean regionDenied(int x, int y, int z) {
            if (regions.isEmpty()) return false;
            List<Region> containing = new ArrayList<>(2);
            for (Region region : regions) if (region.shape().contains(world.getUID(), x, y, z)) containing.add(region);
            return TimberGuards.regionDenies(containing, o.protectedRegionKinds());
        }

        void step(int[] budgets) {
            switch (phase) {
                case CHECK -> check(budgets);
                case SPAWN -> { if (!planning && budgets[2] > 0) spawn(); }
                case REMOVE -> remove(budgets);
                case ANIMATE -> animate();
                case DONE -> { }
            }
        }

        void check(int[] budgets) {
            if (!player.isOnline()) { abort(); return; }
            int visits = budgets[0] * 4;
            int work = 0;
            while (index < order.size() && budgets[0] > 0 && visits-- > 0 && !(((++work) & 15) == 0 && overTime())) {
                int i = index++;
                long p = order.get(i);
                int part = part(i), x = TimberScanner.x(p), y = TimberScanner.y(p), z = TimberScanner.z(p);
                if (!world.isChunkLoaded(x >> 4, z >> 4)) continue;
                Block block = world.getBlockAt(x, y, z);
                if (!matches(part, block.getType())) continue;
                if (regionDenied(x, y, z)) {
                    if (part == 0) { plugin.actionBar(player, "timber.protected"); abort(); return; }
                    continue;
                }
                long cell = TimberScanner.pack(x >> 2, y >> 2, z >> 2);
                Boolean decided = batched && part == 1 ? cellDecision.get(cell) : null;
                if (decided != null) {
                    if (decided) approved.add(new Approved(p, block.getBlockData(), part, true, true));
                    continue;
                }
                budgets[0]--;
                BlockData data = block.getBlockData();
                TimberBreakEvent event = new TimberBreakEvent(block, player);
                Bukkit.getPluginManager().callEvent(event);
                boolean allowed = !event.isCancelled() && block.getType() == data.getMaterial();
                if (batched && part == 1) cellDecision.put(cell, allowed);
                if (!allowed) {
                    if (part == 0) { plugin.actionBar(player, "timber.protected"); abort(); return; }
                    continue;
                }
                approved.add(new Approved(p, data, part, event.isDropItems(), false));
            }
            if (index < order.size()) return;
            if (approved.stream().noneMatch(a -> a.part() == 0)) { abort(); return; }
            // Blocks a protection refused stay in the world and are free for other fells again.
            List<Long> kept = new ArrayList<>(approved.size());
            for (Approved a : approved) kept.add(a.pos());
            claims.shrink(this, world.getUID(), kept);
            index = 0;
            if (mode == TimberOptions.Mode.DROP) {
                approved.sort((a, b) -> Integer.compare(TimberScanner.y(a.pos()), TimberScanner.y(b.pos())));
                phase = Phase.REMOVE;
            } else phase = Phase.SPAWN;
        }

        /** Fall: obstacle check, displays in place of the tree, then the real blocks go. */
        void spawn() {
            TimberMath.Blocked blocked = blockedCheck();
            double[] direction = TimberMath.fallDirection(player.isOnline() ? player.getLocation().getX() : pivotX,
                    player.isOnline() ? player.getLocation().getZ() : pivotZ,
                    player.isOnline() ? player.getLocation().getYaw() : 0f, pivotX, pivotZ);
            axis = TimberMath.axis(direction);
            List<double[]> points = new ArrayList<>();
            for (Approved a : TimberMath.sample(approved, OBSTACLE_SAMPLE))
                points.add(new double[] {TimberScanner.x(a.pos()) + 0.5 - pivotX, TimberScanner.y(a.pos()) + 0.5 - pivotY,
                        TimberScanner.z(a.pos()) + 0.5 - pivotZ});
            finalAngle = TimberMath.stopAngle(points, new double[] {pivotX, pivotY, pivotZ}, axis, 90, 5, blocked);
            int top = 0;
            for (Approved a : approved) top = Math.max(top, TimberScanner.y(a.pos()) - (int) pivotY + 1);
            fallTotal = TimberMath.fallTicks(finalAngle, TimberMath.fullFallTicks(o.fallTicks(), top));
            List<double[]> landing = new ArrayList<>();
            double radians = Math.toRadians(finalAngle);
            for (double[] point : TimberMath.sample(points, 64)) {
                double[] moved = TimberMath.rotate(point, axis, radians);
                landing.add(new double[] {pivotX + moved[0], pivotY + moved[1] + 0.5, pivotZ + moved[2]});
            }
            impact = landing;

            double radius = 1;
            for (double[] point : points) radius = Math.max(radius, Math.sqrt(point[0] * point[0] + point[1] * point[1] + point[2] * point[2]) + 1);
            // Keyframes and the display plan are pure maths on the approved list (fixed since the checks): a worker
            // thread does them, the server thread only takes the result. The tree stands untouched meanwhile.
            planning = true;
            List<Approved> fixed = List.copyOf(approved);
            int total = fallTotal, budget = o.maxDisplays();
            double angle = finalAngle, reach = radius, px = pivotX, py = pivotY, pz = pivotZ;
            Runnable work = () -> {
                long start = System.nanoTime();
                FallPlan made;
                try { made = FallPlan.make(fixed, total, angle, reach, px, py, pz, budget); }
                catch (RuntimeException failure) {
                    DebugMessages.high("[CustomTrees/Timber] Fall plan failed: " + failure);
                    made = null;
                }
                FallPlan done = made;
                long spent = System.nanoTime() - start;
                if (!plugin.isEnabled()) return;
                CustomTreesPlugin.tasks(plugin).region(at(), () -> planned(done, spent));
            };
            try { CustomTreesPlugin.tasks(plugin).async(work); }
            catch (RuntimeException | LinkageError noScheduler) { work.run(); }
        }

        /** Server thread: takes the worker's plan; the pieces then appear in {@link #removeFalling}. */
        void planned(FallPlan made, long workerNanos) {
            long mainStart = System.nanoTime();
            try { take(made, workerNanos); }
            finally { if (phase != Phase.DONE) stats.chop(Phase.SPAWN.ordinal(), System.nanoTime() - mainStart); }
        }

        private void take(FallPlan made, long workerNanos) {
            planning = false;
            if (phase != Phase.SPAWN || !fells.contains(this)) return;
            if (made == null) { abort(); return; }
            stats.workerNanos = workerNanos;
            frames = made.frames();
            frame = 0;
            pieces = made.pieces();
            removal = made.removal();
            pieceEnd = made.pieceEnd();
            pieceCursor = removeCursor = removeUntil = 0;
            anchor = new Location(world, pivotX, pivotY, pivotZ);
            viewRange = (float) Math.clamp(plan.blocks() / 400.0, 1.0, 4.0);
            viewers = o.viewDistance() > 0 ? nearby(anchor, o.viewDistance()) : List.of();
            stats.blocks = approved.size();
            stats.viewers = o.viewDistance() > 0 ? viewers.size() : viewers(anchor);
            world.playSound(anchor, Sound.ENTITY_ZOMBIE_ATTACK_WOODEN_DOOR, 0.8f, 0.5f);
            phase = Phase.REMOVE;
        }

        /** Spawns one display of the plan in its place (still upright). */
        void spawnPiece(TimberMath.Piece piece, int bx, int bz) {
            float[] offset = {(float) (piece.x() + bx - pivotX), piece.y(), (float) (piece.z() + bz - pivotZ), piece.size()};
            BlockData data = approved.get(piece.source()).data();
            boolean hide = o.viewDistance() > 0;
            BlockDisplay display = null;
            try {
                display = world.spawn(anchor, BlockDisplay.class, d -> {
                    d.setPersistent(false);
                    d.addScoreboardTag(TimberGuards.DISPLAY_TAG);
                    if (hide) d.setVisibleByDefault(false);
                    d.setBlock(data);
                    d.setViewRange(viewRange);
                    d.setInterpolationDelay(0);
                    d.setInterpolationDuration(0);
                    d.setTransformation(transform(offset, 0));
                });
                // Kept before anything else can fail: every spawned display is in the list the fell removes.
                displays.add(display);
                offsets.add(offset);
                displaysSpawned++;
                stats.displays++;
                stats.spawnUpdates++;
                for (Player viewer : viewers) if (viewer.isOnline()) viewer.showEntity(plugin.owner(), display);
            } catch (RuntimeException failure) {
                DebugMessages.mid("[CustomTrees/Timber] Display not spawned: " + failure);
                if (display != null && !displays.contains(display)) display.remove();
                pieceCursor = pieces.size();
            }
        }

        /**
         * Fall, after {@link #spawn}: per tick up to the display budget of pieces appear, and the real blocks they show
         * go in the same tick (no doubled block, no gap); the blocks without a piece go last. Then the fall starts.
         */
        void removeFalling(int[] budgets) {
            int bx = (int) Math.floor(pivotX), bz = (int) Math.floor(pivotZ);
            int removedNow = 0;
            int work = 0;
            while (!(((++work) & 15) == 0 && overTime())) {
                if (removeCursor < removeUntil) {
                    if (budgets[1] <= 0) break;
                    if (removeOne(approved.get(removal[removeCursor++]))) removedNow++;
                    budgets[1]--;
                    continue;
                }
                if (pieceCursor < pieces.size()) {
                    if (budgets[2] <= 0) break;
                    spawnPiece(pieces.get(pieceCursor), bx, bz);
                    budgets[2]--;
                    removeUntil = pieceCursor < pieceEnd.length ? pieceEnd[pieceCursor] : removal.length;
                    pieceCursor++;
                    continue;
                }
                if (removeUntil < removal.length) { removeUntil = removal.length; continue; }
                break;
            }
            flushUnmark();
            if (pieceCursor >= pieces.size() && removeCursor >= removal.length) { phase = Phase.ANIMATE; fallTick = 0; }
        }

        /** Online players within {@code distance} blocks of the stump (they are sent the displays). */
        List<Player> nearby(Location at, int distance) {
            List<Player> near = new ArrayList<>();
            double square = (double) distance * distance;
            for (Player online : world.getPlayers()) if (online.getLocation().distanceSquared(at) <= square) near.add(online);
            return near;
        }

        TimberMath.Blocked blockedCheck() {
            Set<Long> own = new HashSet<>(approved.size() * 2);
            for (Approved a : approved) own.add(a.pos());
            int minY = world.getMinHeight(), maxY = world.getMaxHeight();
            UUID worldId = world.getUID();
            return (x, y, z) -> {
                if (y < minY) return true;
                long p = TimberScanner.pack(x, y, z);
                // Own blocks, and blocks of a neighbour that is coming down at the same time, do not stop the fall.
                if (y >= maxY || own.contains(p) || claims.claimed(worldId, p)) return false;
                if (!world.isChunkLoaded(x >> 4, z >> 4)) return true;
                Material type = world.getBlockAt(x, y, z).getType();
                return !(TimberBlocks.open(type) || type == Material.WATER || type == Material.LAVA || TimberBlocks.cap(type));
            };
        }

        Transformation transform(float[] offset, double degrees) {
            return transform(offset, rotation(degrees));
        }

        Quaternionf rotation(double degrees) {
            float[] q = TimberMath.quaternion(axis == null ? new double[] {1, 0, 0} : axis, Math.toRadians(degrees));
            return new Quaternionf(q[0], q[1], q[2], q[3]);
        }

        Transformation transform(float[] offset, Quaternionf rotation) {
            Vector3f translation = new Vector3f(offset[0], offset[1], offset[2]).rotate(rotation);
            return new Transformation(translation, new Quaternionf(rotation), new Vector3f(offset[3], offset[3], offset[3]), new Quaternionf());
        }

        void remove(int[] budgets) {
            if (mode == TimberOptions.Mode.FALL) { removeFalling(budgets); return; }
            int perTick = budgets[1];
            if (mode == TimberOptions.Mode.DROP) perTick = Math.min(perTick, Math.max(32, (int) Math.ceil(approved.size() / 20.0)));
            int removedNow = 0;
            int work = 0;
            while (index < approved.size() && removedNow < perTick && !(((++work) & 15) == 0 && overTime())) {
                Approved a = approved.get(index++);
                if (removeOne(a)) removedNow++;
                if (mode == TimberOptions.Mode.DROP && removedNow % 12 == 1) {
                    Location at = new Location(world, TimberScanner.x(a.pos()) + 0.5, TimberScanner.y(a.pos()) + 0.5, TimberScanner.z(a.pos()) + 0.5);
                    world.spawnParticle(Particle.BLOCK, at, 6, .3, .3, .3, 0, a.data());
                }
            }
            budgets[1] -= removedNow;
            flushUnmark();
            if (mode == TimberOptions.Mode.DROP && removedNow > 0 && ThreadLocalRandom.current().nextInt(3) == 0) {
                Approved a = approved.get(Math.max(0, index - 1));
                world.playSound(new Location(world, TimberScanner.x(a.pos()), TimberScanner.y(a.pos()), TimberScanner.z(a.pos())),
                        a.part() == 0 ? Sound.BLOCK_WOOD_BREAK : Sound.BLOCK_AZALEA_LEAVES_BREAK, 0.8f, 0.8f);
            }
            if (index < approved.size()) return;
            if (mode == TimberOptions.Mode.FALL) { phase = Phase.ANIMATE; fallTick = 0; }
            else finish();
        }

        boolean removeOne(Approved a) {
            int x = TimberScanner.x(a.pos()), y = TimberScanner.y(a.pos()), z = TimberScanner.z(a.pos());
            if (!world.isChunkLoaded(x >> 4, z >> 4)) return false;
            Block block = world.getBlockAt(x, y, z);
            if (block.getType() != a.data().getMaterial()) return false;
            collectDrops(block, a);
            block.setType(leftBehind(block.getBlockData()), false);
            snowCleared += clearSnowAbove(block);
            if (a.logToCoreProtect()) coreProtect.logRemoval(playerName, block, a.data());
            unmark.add(block);
            if (a.part() == 0) logsRemoved++;
            blocksRemoved++;
            return true;
        }

        /** Snow layers this fell took off removed blocks (they would have floated). */
        int snowCleared;

        /**
         * After the landing: no snow layer may stay in the air where this tree stood (snow another plugin laid on a
         * block after its own check, or on blocks the removal reached before the snow's turn).
         */
        void sweepSnow() {
            for (Approved a : approved) {
                int x = TimberScanner.x(a.pos()), y = TimberScanner.y(a.pos()), z = TimberScanner.z(a.pos());
                if (!world.isChunkLoaded(x >> 4, z >> 4)) continue;
                Block block = world.getBlockAt(x, y, z);
                if (block.getType().isAir()) snowCleared += clearSnowAbove(block);
            }
        }

        void flushUnmark() {
            if (unmark.isEmpty()) return;
            if (plugin.fireGuard() != null) plugin.fireGuard().unmarkAll(unmark);
            unmark.clear();
        }

        void collectDrops(Block block, Approved a) {
            if (creative || !a.drops() || (a.part() == 1 && !o.leafDrops())) return;
            int scale = 1;
            if (a.part() == 1 && leafEvery > 1) {
                if (leafIndex++ % leafEvery != 0) return;
                scale = leafEvery;
            }
            Collection<ItemStack> items;
            long dropStart = System.nanoTime();
            try {
                // A log drops the same for the same block state and tool (vanilla: itself), so its loot is asked once.
                if (a.part() == 0) {
                    Collection<ItemStack> known = logDrops.get(a.data());
                    if (known == null) {
                        known = block.getDrops(tool, player.isOnline() ? player : null);
                        logDrops.put(a.data(), known);
                    }
                    items = known;
                } else items = block.getDrops(tool, player.isOnline() ? player : null);
            }
            catch (RuntimeException failure) { return; }
            finally { stats.dropNanos += System.nanoTime() - dropStart; }
            long bucket = mode == TimberOptions.Mode.DROP
                    ? TimberScanner.pack(Math.floorDiv(block.getX(), DROP_CELL), 0, Math.floorDiv(block.getZ(), DROP_CELL)) : 0L;
            List<ItemStack> list = drops.computeIfAbsent(bucket, ignored -> new ArrayList<>());
            for (ItemStack item : items) {
                if (item == null || item.getType().isAir() || item.getAmount() <= 0) continue;
                ItemStack copy = item.clone();
                if (scale > 1) copy.setAmount(item.getAmount() * scale);
                list.add(copy);
            }
            if (list.size() > MERGE_AT) {
                List<ItemStack> merged = merge(list);
                list.clear();
                list.addAll(merged);
            }
        }

        void animate() {
            fallTick++;
            int now = fallTick - 1;
            // At each keyframe every display gets the next keyframe's angle and turns there on the client by itself.
            if (frame < frames.length - 1 && now >= frames[frame]) {
                int target = frames[frame + 1];
                frame++;
                double degrees = TimberMath.angleAt(target, fallTotal, finalAngle);
                int duration = Math.max(1, target - now);
                Quaternionf rotation = rotation(degrees);
                for (int i = 0; i < displays.size(); i++) {
                    BlockDisplay display = displays.get(i);
                    if (!display.isValid()) continue;
                    display.setInterpolationDelay(0);
                    display.setInterpolationDuration(duration);
                    display.setTransformation(transform(offsets.get(i), rotation));
                    tickUpdates++;
                }
                stats.keyframes++;
            }
            if (fallTick >= fallTotal + 2) finish();
        }

        /** Impact (fall) or end of the collapse (drop): particles, sound, items, tool wear; displays go. */
        void finish() {
            if (phase == Phase.DONE) return;
            long landingStart = System.nanoTime();
            try { land(); }
            finally {
                landing = System.nanoTime() - landingStart;
                stats.landingNanos = landing;
                stats.mode = mode.id();
                if (stats.blocks == 0) stats.blocks = approved.size();
                cost.finished(stats);
            }
        }

        private void land() {
            phase = Phase.DONE;
            fells.remove(this);
            releaseSlots();
            felled++;
            // Every display goes, also one that is not "valid" right now (its chunk left the tracked state): skipped,
            // it would come back frozen in mid-fall when the chunk is tracked again.
            for (BlockDisplay display : displays) { display.remove(); stats.removeUpdates++; }
            displays.clear();
            flushUnmark();
            sweepSnow();
            // 1.53.0: a felled big tree gives up its fire region once none of its base blocks is wood any more
            TreeFireRegions fire = plugin.fireRegions();
            if (fire != null && !approved.isEmpty()) {
                java.util.Set<Long> seen = new java.util.HashSet<>();
                for (Approved a : approved) {
                    int ax = TimberScanner.x(a.pos()), az = TimberScanner.z(a.pos());
                    if (seen.add(MasterPlan.chunkKey(ax, az))) fire.check(world.getUID(), ax, az, p -> TreeFireRegions.wood(world, p));
                }
            }
            snowRemoved += snowCleared;
            BlockData logData = approved.isEmpty() ? Material.OAK_LOG.createBlockData() : approved.getFirst().data();
            long t0 = System.nanoTime();
            boolean replantedByPlayer = o.replant() && plan.size() == TimberOptions.SizeClass.SMALL && !approved.isEmpty() && replant(approved.getFirst().data().getMaterial());
            ForestRegrowth regrowth = plugin.regrowth();
            if (regrowth != null && !approved.isEmpty() && regrowth.felled(world, plan.size(), plan.logs(), approved.getFirst().data().getMaterial(), replantedByPlayer)
                    && player.isOnline()) regrowth.offerCancel(player);
            long t1 = System.nanoTime();
            stats.landParts[0] += t1 - t0;
            if (mode == TimberOptions.Mode.FALL) {
                List<double[]> spots = impact.isEmpty() ? List.of(new double[] {pivotX, pivotY + 0.5, pivotZ}) : impact;
                for (double[] spot : TimberMath.sample(spots, 24)) {
                    Location at = new Location(world, spot[0], spot[1], spot[2]);
                    world.spawnParticle(Particle.BLOCK, at, 10, .6, .4, .6, 0, logData);
                    world.spawnParticle(Particle.POOF, at, 2, .5, .3, .5, 0.02);
                }
                Location crash = new Location(world, spots.get(spots.size() / 2)[0], spots.get(spots.size() / 2)[1], spots.get(spots.size() / 2)[2]);
                world.playSound(crash, Sound.BLOCK_WOOD_BREAK, 1.4f, 0.55f);
                world.playSound(crash, Sound.ENTITY_PLAYER_BIG_FALL, 1.2f, 0.6f);
                world.playSound(crash, Sound.BLOCK_AZALEA_LEAVES_BREAK, 1.0f, 0.7f);
                List<ItemStack> all = new ArrayList<>();
                for (List<ItemStack> list : drops.values()) all.addAll(list);
                deliver(merge(all), spots);
            } else {
                for (Map.Entry<Long, List<ItemStack>> bucket : drops.entrySet()) {
                    double x = (TimberScanner.x(bucket.getKey()) + 0.5) * DROP_CELL, z = (TimberScanner.z(bucket.getKey()) + 0.5) * DROP_CELL;
                    deliver(merge(bucket.getValue()), List.of(new double[] {x, groundY(x, z), z}));
                }
            }
            drops.clear();
            stats.landParts[1] += System.nanoTime() - t1;
            int damage = TimberDrops.damage(Math.max(0, logsRemoved), o.durabilityPerLog());
            if (!creative && damage > 0 && player.isOnline()) {
                int slot = axeSlot(player, axeId(tool));
                if (slot >= 0) {
                    var inventory = player.getInventory();
                    try {
                        if (slot == inventory.getHeldItemSlot())
                            plugin.core().compat().gameplay().damageItemStack(player, EquipmentSlot.HAND, damage);
                        else {
                            ItemStack axe = inventory.getItem(slot);
                            plugin.core().compat().gameplay().damage(axe, damage, player);
                            if (axeId(tool).equals(axeId(inventory.getItem(slot)))) inventory.setItem(slot, axe);
                        }
                    } catch (RuntimeException | LinkageError failure) { DebugMessages.mid("[CustomTrees/Timber] Tool wear failed: " + failure); }
                } else if (axeId(tool) == null && !TimberBlocks.axe(tool.getType()) && tool.isSimilar(player.getInventory().getItemInMainHand())) {
                    plugin.core().compat().gameplay().damageItemStack(player, EquipmentSlot.HAND, damage);
                }
            }
        }

        /**
         * Puts a sapling on each spot of the lowest trunk layer (one, or four for a 2x2 trunk) when the ground fits
         * and the player has enough: saplings from this tree's own drops first, then from the inventory (creative: free).
         * Every sapling fires a {@link TimberReplantEvent}; one refusal takes the whole replanting back.
         */
        boolean replant(Material log) {
            Material sapling = TimberReplant.sapling(log);
            // an azalea tree (oak wood under azalea leaves) gets its bush back, not an oak sapling (second 1.52.0 run)
            if (sapling == Material.OAK_SAPLING) {
                java.util.Map<Material, Integer> crown = new java.util.EnumMap<>(Material.class);
                for (Approved a : approved) if (a.part() != 0) crown.merge(a.data().getMaterial(), 1, Integer::sum);
                if (TimberReplant.leafCount(crown) == 0) {
                    // leaves that stay (timber without leaves): read the crown around the felled wood
                    for (long pos : plan.logs()) for (org.bukkit.block.BlockFace f : new org.bukkit.block.BlockFace[] {org.bukkit.block.BlockFace.UP,
                            org.bukkit.block.BlockFace.NORTH, org.bukkit.block.BlockFace.SOUTH, org.bukkit.block.BlockFace.EAST, org.bukkit.block.BlockFace.WEST}) {
                        int x = TimberScanner.x(pos) + f.getModX(), y = TimberScanner.y(pos) + f.getModY(), z = TimberScanner.z(pos) + f.getModZ();
                        if (world.isChunkLoaded(x >> 4, z >> 4)) crown.merge(world.getBlockAt(x, y, z).getType(), 1, Integer::sum);
                    }
                }
                sapling = TimberReplant.oakOrAzalea(crown);
            }
            List<Long> spots = TimberReplant.spots(plan.logs());
            if (sapling == null || spots.isEmpty() || !player.isOnline() || !player.getWorld().equals(world)) return false;
            BlockData data = sapling.createBlockData();
            List<Block> blocks = new ArrayList<>(spots.size());
            List<BlockData> datas = new ArrayList<>(spots.size());
            // A mangrove stands high on its roots: its propagule goes down through the cleared roots, air and water to
            // the swamp floor (1.52.0; before, the spot over the roots never took a propagule, so nothing was replanted).
            int depth = TimberReplant.sinks(sapling) ? TimberScanner.ROOT_DEPTH : 0;
            for (long pos : spots) {
                int x = TimberScanner.x(pos), y = TimberScanner.y(pos), z = TimberScanner.z(pos);
                if (!world.isChunkLoaded(x >> 4, z >> 4)) return false;
                int at = TimberReplant.plantY(y, depth, world.getMinHeight(),
                        yy -> { Material t = world.getBlockAt(x, yy, z).getType(); return t.isAir() || (depth > 0 && t == Material.WATER); },
                        yy -> data.isSupported(world.getBlockAt(x, yy, z)));
                if (at == Integer.MIN_VALUE) return false;
                Block block = world.getBlockAt(x, at, z);
                BlockData placed = data.clone();
                if (block.getType() == Material.WATER && placed instanceof org.bukkit.block.data.Waterlogged wet) wet.setWaterlogged(true);
                blocks.add(block);
                datas.add(placed);
            }
            int need = blocks.size();
            if (!creative && countSaplings(sapling) < need) return false;
            List<org.bukkit.block.BlockState> placed = new ArrayList<>(need);
            for (int k = 0; k < blocks.size(); k++) {
                Block block = blocks.get(k);
                org.bukkit.block.BlockState before = block.getState();
                block.setBlockData(datas.get(k), false);
                placed.add(before);
                TimberReplantEvent event = new TimberReplantEvent(block, before, new ItemStack(sapling), player);
                Bukkit.getPluginManager().callEvent(event);
                if (event.isCancelled() || !event.canBuild()) {
                    for (int i = placed.size() - 1; i >= 0; i--) placed.get(i).update(true, false);
                    return false;
                }
            }
            if (!creative) takeSaplings(sapling, need);
            replanted++;
            world.playSound(blocks.getFirst().getLocation().add(0.5, 0.5, 0.5), Sound.BLOCK_GRASS_PLACE, 0.8f, 1.0f);
            return true;
        }

        int countSaplings(Material sapling) {
            int count = 0;
            for (List<ItemStack> list : drops.values())
                for (ItemStack item : list) if (item.getType() == sapling && !item.hasItemMeta()) count += item.getAmount();
            if (!inventorySaplings(player)) return count;
            for (ItemStack item : player.getInventory().getStorageContents())
                if (item != null && item.getType() == sapling && !item.hasItemMeta()) count += item.getAmount();
            return count;
        }

        void takeSaplings(Material sapling, int amount) {
            int left = amount;
            for (List<ItemStack> list : drops.values()) {
                for (Iterator<ItemStack> it = list.iterator(); it.hasNext() && left > 0; ) {
                    ItemStack item = it.next();
                    if (item.getType() != sapling || item.hasItemMeta()) continue;
                    int take = Math.min(left, item.getAmount());
                    left -= take;
                    if (take == item.getAmount()) it.remove(); else item.setAmount(item.getAmount() - take);
                }
            }
            if (left > 0) player.getInventory().removeItem(new ItemStack(sapling, left));
        }

        double groundY(double x, double z) {
            int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
            if (!world.isChunkLoaded(bx >> 4, bz >> 4)) return pivotY + 0.5;
            for (int y = (int) pivotY + 2; y > Math.max(world.getMinHeight(), (int) pivotY - 24); y--) {
                Material below = world.getBlockAt(bx, y - 1, bz).getType();
                if (!TimberBlocks.open(below) && below != Material.WATER) return y + 0.2;
            }
            return pivotY + 0.5;
        }

        void deliver(List<ItemStack> stacks, List<double[]> spots) {
            List<ItemStack> left = stacks;
            if (o.intoInventory() && player.isOnline()) {
                left = new ArrayList<>(player.getInventory().addItem(stacks.toArray(ItemStack[]::new)).values());
            }
            int i = 0;
            for (ItemStack stack : left) {
                double[] spot = spots.get(i++ % spots.size());
                world.dropItem(new Location(world, spot[0], spot[1], spot[2]), stack);
            }
        }

        void abort() {
            if (phase == Phase.DONE) return;
            phase = Phase.DONE;
            fells.remove(this);
            releaseSlots();
            refused++;
            for (BlockDisplay display : displays) display.remove();
            displays.clear();
        }

        /** Gives back the animated-fall slot and this fell's blocks. */
        void releaseSlots() {
            if (slot) limits.release(world.getUID(), playerId, units);
            claims.release(this);
        }

        /** Players close enough to be sent the displays (entity tracking reaches about 128 blocks). */
        int viewers(Location at) {
            int count = 0;
            for (Player online : world.getPlayers()) if (online.getLocation().distanceSquared(at) < 128 * 128) count++;
            return count;
        }

        boolean touches(int cx, int cz) {
            return ((int) Math.floor(pivotX) >> 4) == cx && ((int) Math.floor(pivotZ) >> 4) == cz;
        }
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

    private static List<ItemStack> merge(List<ItemStack> items) {
        return TimberDrops.merge(items, ItemStack::isSimilar, ItemStack::getAmount, ItemStack::getMaxStackSize,
                (item, amount) -> { ItemStack copy = item.clone(); copy.setAmount(amount); return copy; });
    }

    /** A fell whose step threw: land it at once; if that fails too, drop it and take its displays away. */
    private void endBroken(Fell fell) {
        try { finishNow(fell); }
        catch (RuntimeException again) {
            DebugMessages.high("[CustomTrees/Timber] Fell could not land, removed: " + again);
            fell.abort();
        } finally {
            if (fells.remove(fell)) fell.releaseSlots();
            for (BlockDisplay display : fell.displays) display.remove();
            fell.displays.clear();
        }
    }

    /** Ends a fell at once: unchecked fells are dropped, started ones remove the rest and land immediately. */
    private void finishNow(Fell fell) {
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
        for (Fell fell : new ArrayList<>(fells)) if (fell.world.equals(event.getWorld()) && fell.touches(cx, cz)) endBroken(fell);
        leftoversRemoved += TimberGuards.cleanup(List.of(event.getChunk().getEntities()));
    }

    /** Timber displays in loaded chunks that no running fell owns (leftovers), optionally removed. */
    Set<UUID> leftoverIds(World world, java.util.function.Predicate<Location> where) {
        Set<Entity> running = new HashSet<>();
        for (Fell fell : fells) running.addAll(fell.displays);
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
        for (Fell fell : fells) running.addAll(fell.displays);
        stale.removeIf(running::contains);
        leftoversRemoved += TimberGuards.cleanup(stale);
    }
}
