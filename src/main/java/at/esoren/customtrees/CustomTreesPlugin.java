package at.esoren.customtrees;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.CoreApi;
import Vystorm.vystorm_core._parsersDebuggerEtc.debugger.DebugMessages;
import Vystorm.vystorm_core.commands.Arg;
import Vystorm.vystorm_core.commands.CommandSpec;
import Vystorm.vystorm_core.lang.Lang;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.logging.Level;
import java.util.Locale;
import Vystorm.vystorm_core._uiMethods.menu.MenuCategory;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.World;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;

/** Full-mode services. Bukkit registrations belong to the server-created bootstrap plugin. */
public final class CustomTreesPlugin implements Listener {
    private final JavaPlugin owner;

    CustomTreesPlugin(JavaPlugin owner) { this.owner = owner; }
    JavaPlugin owner() { return owner; }
    org.bukkit.configuration.file.FileConfiguration getConfig() { return owner.getConfig(); }
    java.io.File getDataFolder() { return owner.getDataFolder(); }
    java.util.logging.Logger getLogger() { return owner.getLogger(); }
    boolean isEnabled() { return owner.isEnabled(); }
    String getName() { return owner.getName(); }

    private volatile Vystorm.vystorm_core.schedule.TaskGroup tasks;

    /**
     * The plugin's Core task group (closed in onDisable). Global work runs on the main thread, on Folia on the global
     * region thread; blocks go through {@link #at}, players through {@code entity(..)}/{@code runFor(..)}.
     */
    Vystorm.vystorm_core.schedule.TaskGroup tasks() {
        var group = tasks;
        if (group == null) synchronized (this) {
            group = tasks;
            if (group == null) {
                var system = core == null ? null : core.tasks();
                tasks = group = system != null ? system.of(owner, "customtrees") : Vystorm.vystorm_core.schedule.TaskGroup.of(owner, "customtrees");
            }
        }
        return group;
    }

    /**
     * The plugin's task group; static so classes holding a mocked plugin (tests) get a working group on the test
     * scheduler instead of null.
     */
    static Vystorm.vystorm_core.schedule.TaskGroup tasks(CustomTreesPlugin plugin) {
        var group = plugin.tasks();
        return group != null ? group : Vystorm.vystorm_core.schedule.TaskGroup.of(plugin.owner(), "customtrees");
    }

    /** Runs {@code action} at once when this thread owns the place (always on the main thread of Paper), otherwise on the thread of its region. */
    static void at(CustomTreesPlugin plugin, org.bukkit.Location place, Runnable action) {
        if (Vystorm.vystorm_core.schedule.TaskGroup.owns(place)) action.run();
        else tasks(plugin).region(place, action);
    }

    /** Runs {@code action} on the thread of the player (at once when this thread owns him). */
    static void forPlayer(CustomTreesPlugin plugin, Player player, Runnable action) { tasks(plugin).runFor(player, action); }

    /** True on Folia: every region of the world ticks on its own thread (Core's {@code tasks().regionThreaded()}). */
    static boolean folia() { return Vystorm.vystorm_core.schedule.TaskGroup.regionThreaded(); }
    private WorldTreeGrowth worldTrees;
    private WorldTreeSettings worldTreeSettings;
    private volatile TreeShaking.Options shakingOptions;
    private TreeShaking shaking;
    private HerbariumFeature herbarium;
    private PlantingHelper planting;
    private TreesPanels panels;
    private TimberFeature timber;
    TimberFeature timber() { return timber; }
    private final TreesRepair repair = new TreesRepair(this);
    private ForestRegrowth regrowth;
    private ForestSpread spread;
    private FruitTrees fruitTrees;
    ForestRegrowth regrowth() { return regrowth; }
    GlowstoneGuard glowstoneGuard() { return saplingListener == null ? null : saplingListener.glowstoneGuard(); }
    HerbariumFeature herbarium() { return herbarium; }
    PlantingHelper planting() { return planting; }
    private MasterTrees masters;
    /** Master trees (1.53.0); null before start. */
    MasterTrees masters() { return masters; }
    private TreeFireRegions fireRegions;
    /** Fire protection of big trees (1.53.0); null before start. */
    TreeFireRegions fireRegions() { return fireRegions; }
    TreeShaking.Options shakingOptions() { return shakingOptions; }
    WorldTreeGrowth worldTrees() { return worldTrees; }
    FruitTrees fruitTrees() { return fruitTrees; }
    WorldTreeSettings worldTreeSettings() { return worldTreeSettings; }
    TreeSettings treeSettings() { return currentSettings(); }
    private API core;
    TreeFlags treeFlags;

    static TreeFlags flags(CustomTreesPlugin plugin) {
        return plugin == null || plugin.treeFlags == null ? TreeFlags.NONE : plugin.treeFlags;
    }

    private Lang lang;
    private volatile ActiveTreeSettings activeSettings;
    /** Forest mix / ground cover entries reported at the last load (each problem is logged once). */
    private List<String> lastForestProblems = List.of(), lastFormProblems = List.of();
    private GeneratedTreeListener generatedTreeListener;
    private GiantSaplingListener saplingListener;
    private WildGrowth wildGrowth;

    /** Bone-meal growth of single mushrooms, fungi and azalea bushes into wild forms (second 1.52.0 run); null before start. */
    WildGrowth wildGrowth() { return wildGrowth; }
    private TreeSettingsEditor settingsEditor;
    private TreeFireGuard fireGuard;
    private GrowthPlanting plantings;
    private GardenTrees gardens;
    TreeFireGuard fireGuard() { return fireGuard; }
    GrowthPlanting plantings() { return plantings; }
    GardenTrees gardens() { return gardens; }
    Lang lang() { return lang; }
    /** Optional web page (Core 0.24.0+ with the web platform API), else null. */
    private TreesWeb web;
    /** Pages of the web tree guide that /customtrees guide [page] may open (sub-paths of /app/trees). */
    static final List<String> GUIDE_PAGES = List.of("guide", "species", "admin");
    /** Core menu id of the tutorial registered via registerTutorial (tutorial.yml). */
    static final String TUTORIAL_MENU = "customtrees:tutorial";
    static final String SETTINGS_SECTION = "customtrees:" + TreeSettingsEditor.SECTION_ID;
    private static final long TUTORIAL_HINT_COOLDOWN_MS = 10 * 60_000L;
    private final Map<UUID, Long> tutorialHints = new ConcurrentHashMap<>();
    /** Every feature switch as read in applySettings; null (= defaults) until then and in tests that mock the plugin. */
    private volatile Feature.Switches switches;
    /** The switches online players last got their command list for (null before the first registration). */
    private Feature.Switches commandSwitches;
    /** Whether Core currently has the tutorial menu registered. */
    private boolean tutorialRegistered;

    /** Whether a feature (and trees.enabled) is on; static so classes holding a mocked plugin read the real field. */
    static boolean enabled(CustomTreesPlugin plugin, Feature feature) {
        Feature.Switches current = plugin == null ? null : plugin.switches;
        return (current == null ? Feature.Switches.read(null) : current).on(feature);
    }

    boolean on(Feature feature) { return enabled(this, feature); }

    /** True (and the shared message sent) when the feature is off; names the needed switch when that one is off. */
    boolean off(CommandSender sender, Feature feature) {
        if (on(feature)) return false;
        Feature.Switches current = switches;
        Feature missing = current != null && !current.off().contains(feature) ? blocking(current, feature) : null;
        if (missing != null) lang.send(sender, "feature-needs", "switch", missing.path, "name", lang.plain(sender, missing.label()));
        else lang.send(sender, "feature-off");
        return true;
    }

    /** The switch that keeps an own-switched-on feature off (trees.enabled or the one it needs), or null. */
    private static Feature blocking(Feature.Switches current, Feature feature) {
        if (feature != Feature.TREES && !current.on(Feature.TREES)) return Feature.TREES;
        for (Feature needed = feature.needs; needed != null; needed = needed.needs)
            if (current.off().contains(needed)) return needed;
        return null;
    }

    /**
     * config.yml as the features see it: every switched-off feature (also everything while trees.enabled is off) reads
     * as false, so the existing option readers switch it off without knowing the switches. The file is not changed.
     */
    static org.bukkit.configuration.file.YamlConfiguration effective(org.bukkit.configuration.file.FileConfiguration config, Feature.Switches switches) {
        org.bukkit.configuration.file.YamlConfiguration copy = new org.bukkit.configuration.file.YamlConfiguration();
        try { copy.loadFromString(config.saveToString()); }
        catch (org.bukkit.configuration.InvalidConfigurationException impossible) { throw new IllegalStateException(impossible); }
        for (Feature feature : Feature.values()) if (!switches.on(feature)) copy.set(feature.path, false);
        return copy;
    }

    public void onEnable() {
        core = CoreApi.api().orElseThrow();
        DebugMessages.mid("[CustomTreesPlugin 40] Vystorm Core structure generator and inventory-use API connected");
        owner.saveDefaultConfig();
        String configProblem = YamlCheck.readConfig(owner, false);
        if (configProblem == null && ConfigUpdate.apply(getDataFolder().toPath(), owner.getResource("config.yml"), getLogger()))
            configProblem = YamlCheck.readConfig(owner, false);
        if (configProblem != null) {
            // No listeners, timers or persistent jobs start with fallback settings.
            org.bukkit.scheduler.BukkitTask[] retry = new org.bukkit.scheduler.BukkitTask[1];
            retry[0] = tasks().timer(100, 100, () -> {
                var file = new java.io.File(getDataFolder(), "config.yml");
                if (!file.isFile() || YamlCheck.problem(file) != null) return;
                if (retry[0] != null) retry[0].cancel();
                onEnable();
            });
            return;
        }
        core.admin().updates().spigot(owner, 139850);
        lang = core.lang().register(owner);
        treeFlags = TreeFlags.create(this, CoreApi.has(CoreApi.Capability.AREA_FLAGS));
        applyLanguage();
        if (PaperCompat.material("PALE_OAK_SAPLING") == null)
            getLogger().info(lang.text(Bukkit.getConsoleSender(), "compat.missing-pale-oak"));
        // poplar (Minecraft 26.3) needs Core 0.74.0 (capability tree-poplar); without it poplar is simply not offered
        if (PaperCompat.material("POPLAR_SAPLING") != null && !Poplar.available())
            getLogger().info(lang.text(Bukkit.getConsoleSender(), "compat.missing-poplar"));
        // Before the first settings load, which hands them their options.
        herbarium = new HerbariumFeature(this, lang);
        planting = new PlantingHelper(this, lang);
        masters = new MasterTrees(this, lang);
        fireRegions = new TreeFireRegions(getDataFolder(), getLogger()::warning, owner);
        fireRegions.tasks(tasks());
        try { fireRegions.regions(core.area().regions()); }
        catch (RuntimeException | LinkageError failure) { DebugMessages.mid("[CustomTrees] Core regions unavailable; big trees keep fire out without them: " + failure); }
        fireRegions.load();
        timber = new TimberFeature(this, lang);
        regrowth = new ForestRegrowth(this);
        spread = new ForestSpread(this);
        fruitTrees = new FruitTrees(this);
        settingsEditor = new TreeSettingsEditor(this::getConfig, this::saveCheckedConfig, this::applySettings, lang,
                (player, message) -> core.compat().platform().sendMessage(player, message.append(Component.text(" "))
                        .append(core.message().chat().settings(lang.ref("action.settings"), SETTINGS_SECTION))));
        String startupError = settingsEditor.load();
        if (startupError != null) {
            DebugMessages.high("[CustomTreesPlugin 40] CustomTrees cannot start: " + startupError);
            Bukkit.getPluginManager().disablePlugin(owner);
            return;
        }

        fireGuard = new TreeFireGuard(owner, () -> currentSettings().fireProtectTrunks(), () -> currentSettings().fireProtectCrowns());
        plantings = new GrowthPlanting(this);
        gardens = new GardenTrees(this);
        worldTrees = new WorldTreeGrowth(this);
        shaking = new TreeShaking(this);
        TreeShaking.registerLoot(core.loot(), owner);
        herbarium.start();
        // Core orders the handlers of the shared events; inside one stage they keep the order of these lines
        var stages = core.priority().stages();
        Bukkit.getPluginManager().registerEvents(planting, owner);
        planting.handleBlockEvents(owner, stages);
        registerPlayerMenus();
        Bukkit.getPluginManager().registerEvents(fireGuard, owner);
        fireGuard.handleBlockEvents(owner, stages);
        fireGuard.handleWorldEvents(owner, stages);
        plantings.handleBlockEvents(owner, stages);
        stages.handle(owner, org.bukkit.event.entity.ItemDespawnEvent.class, Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage.OBSERVE,
                (org.bukkit.event.entity.ItemDespawnEvent event) -> { if (spread != null) spread.despawn(event); });
        plantings.handleWorldEvents(owner, stages);
        Bukkit.getPluginManager().registerEvents(gardens, owner);
        gardens.handleBlockEvents(owner, stages);
        gardens.handleWorldEvents(owner, stages);
        generatedTreeListener = GeneratedTreeListener.withActiveSettings(this, () -> activeSettings);
        saplingListener = GiantSaplingListener.withActiveSettings(this, () -> activeSettings);
        Bukkit.getPluginManager().registerEvents(generatedTreeListener, owner);
        generatedTreeListener.handleBlockEvents(owner, stages);
        Bukkit.getPluginManager().registerEvents(saplingListener, owner);
        // second 1.52.0 run: bone-meal growth of huge mushrooms, fungi and azalea bushes uses the wild forms
        wildGrowth = new WildGrowth(this, () -> activeSettings);
        Bukkit.getPluginManager().registerEvents(wildGrowth, owner);
        saplingListener.glowstoneGuard().handleBlockEvents(owner, stages);
        saplingListener.glowstoneGuard().handleWorldEvents(owner, stages);
        timber.start();
        timber.handleBlockEvents(owner, stages);
        masters.handleEvents(owner, stages);
        fireRegions.handleEvents(owner, stages);
        masters.start();
        regrowth.start();
        fruitTrees.start();
        Bukkit.getPluginManager().registerEvents(fruitTrees, owner);
        fruitTrees.handleBlocks(owner, stages);
        registerGrowthClicks(owner, stages, fruitTrees, shaking, saplingListener);
        Bukkit.getPluginManager().registerEvents(this, owner);
        // Worlds are not loaded yet at STARTUP; check the names on the first tick.
        tasks().now(this::warnUnknownWorlds);
        try {
            core.settings().register(owner, settingsEditor.section());
        } catch (RuntimeException failure) {
            DebugMessages.mid("[CustomTreesPlugin 58] Core settings menu unavailable: " + failure);
        }
        try { registerPlaceholders(core.placeholders()); }
        catch (RuntimeException failure) { getLogger().log(Level.WARNING, "Placeholders not registered", failure); }
        rankingsReady = true;
        applyRankings();
        registerCommands();
        try {
            TreesConfigEditor.register(core.settings().config(), owner, lang, this::applyEditedConfig);
            declareSwitches();
        } catch (RuntimeException failure) {
            DebugMessages.high("[CustomTreesPlugin] Config editor registration failed: " + failure);
        }
        // Optional web page (guide.enabled); if it cannot be registered CustomTrees runs without it.
        if (on(Feature.GUIDE)) startWeb();
        DebugMessages.mid("[CustomTreesPlugin 49] Custom trees, four architecture variants, shrubs, hedges, glowstone/coal growth, protected 3x3/5x5 trees and one-time Iris chunk post-processing are ready.");
    }

    static void registerGrowthClicks(org.bukkit.plugin.Plugin owner,
            Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages stages,
            FruitTrees orchard, TreeShaking shaking, GiantSaplingListener growth) {
        orchard.handleInteract(owner, stages);
        shaking.handleInteract(owner, stages);
        growth.handleInteract(owner, stages);
    }

    /** Herbarium and planting helper in /vmenu; the herbarium also in Core's player menu. */
    private void registerPlayerMenus() {
        registerPanels();
        try {
            core.gui().registerMenu(owner, "herbarium", lang.ref("herbarium.menu-title"), Material.OAK_SAPLING,
                    p -> herbarium.enabled() && p.hasPermission("customtrees.herbarium"),
                    p -> herbarium.open(p, p.getUniqueId(), p.getName()),
                    MenuCategory.CHARACTER.group(), lang.ref("herbarium.menu-description"));
            core.gui().registerMenu(owner, "planting", lang.ref("planting.menu-title"), Material.DARK_OAK_SAPLING,
                    planting::usable, planting::openMenu, MenuCategory.BUILDING.group(), lang.ref("planting.menu-description"));
        } catch (RuntimeException failure) {
            DebugMessages.mid("[CustomTreesPlugin] Menu entries unavailable: " + failure);
        }
        try {
            HerbariumPlayerMenu.register(core.gui().playerMenu(), core.compat().platform(), owner, herbarium, lang);
        } catch (RuntimeException failure) {
            // No player menu entry; /customtrees herbarium <player> still works.
        }
    }

    /** Panels are optional; the chest menus stay if they cannot be registered. */
    private void registerPanels() {
        try {
            TreesPanels created = new TreesPanels(this);
            try {
                created.register();
                panels = created;
            } catch (RuntimeException failure) {
                created.close();
                throw failure;
            }
        } catch (RuntimeException failure) {
            DebugMessages.high("[CustomTrees] Panels unavailable; using chest menus: " + failure);
        }
    }

    boolean openHerbariumPanel(Player viewer, UUID target, String name) {
        if (panels != null) {
            try { return panels.openHerbarium(viewer, target, name); }
            catch (RuntimeException failure) {
                DebugMessages.high("[CustomTrees] Herbarium panel could not open: " + failure);
            }
        }
        return false;
    }

    /** The master tree page on its own (bone meal on a square); false when panels are unavailable. */
    boolean openMasterPanel(Player player) {
        if (panels != null) {
            try { return panels.openMaster(player); }
            catch (RuntimeException failure) { DebugMessages.high("[CustomTrees] Master panel could not open: " + failure); }
        }
        return false;
    }

    private Map<String, List<String>> featureWorlds = Map.of();
    boolean worldExcluded(String feature, String world) {
        return !WorldScope.allows(featureWorlds.getOrDefault(feature, List.of()), world);
    }

    private List<String> lastMasterProblems = List.of();

    /** masters.yml (1.53.0): read on start and reload; poplar only with Core's poplar, pale oak only where it exists. */
    private void loadMasterRecipes() {
        List<String> problems = new ArrayList<>();
        MasterRecipes read = MasterRecipes.load(getDataFolder(), problems::add, key -> !key.equals("poplar") || Poplar.available());
        if (!problems.equals(lastMasterProblems)) { lastMasterProblems = problems; for (String problem : problems) getLogger().warning(problem); }
        masters.recipes(read);
    }

    boolean openPlantingPanel(Player player) {
        if (panels != null) {
            try { return panels.openPlanting(player); }
            catch (RuntimeException failure) {
                DebugMessages.high("[CustomTrees] Planting panel could not open: " + failure);
            }
        }
        return false;
    }

    /** A validated configuration becomes active (start, reload, settings menu or web). */
    private void applySettings(TreeSettings loaded, BiomeGrowthProfiles profiles) {
        Feature.Switches current = Feature.Switches.read(getConfig());
        switches = current;
        // the switches as false values: the readers below and TreeSettings switch the features off by themselves
        org.bukkit.configuration.file.FileConfiguration config = current.off().isEmpty() ? getConfig() : effective(getConfig(), current);
        TreeSettings settings = config == getConfig() ? loaded : TreeSettings.load(config);
        WorldTreeSettings worldSettings = WorldTreeSettings.load(config);
        worldTreeSettings = worldSettings;
        featureWorlds = Map.of("shaking", WorldScope.worlds(config, "shaking"),
                "garden", WorldScope.worlds(config, "garden"), "planting-helper", WorldScope.worlds(config, "planting-helper"),
                "master-trees", WorldScope.worlds(config, "master-trees"));
        shakingOptions = TreeShaking.Options.read(config);
        if (herbarium != null) herbarium.apply(Herbarium.Options.read(config));
        if (planting != null) planting.apply(PlantingStencil.Options.read(config));
        if (masters != null) { masters.apply(MasterSettings.load(config)); loadMasterRecipes(); }
        if (fireRegions != null) fireRegions.enabled(current.on(Feature.BIG_TREE_FIRE));
        if (timber != null) timber.apply(TimberOptions.read(config));
        if (regrowth != null) regrowth.apply(config);
        if (spread != null) spread.apply(ForestSpread.Options.read(config));
        if (fruitTrees != null) fruitTrees.apply(config);
        ForestMix mix = ForestMix.load(config, BiomeGrowthProfiles::registeredBiome, current.on(Feature.FOREST_MIX));
        GroundCover cover = GroundCover.load(config, BiomeGrowthProfiles::registeredBiome, current.on(Feature.GROUND_COVER), current.on(Feature.GROUND_HEDGES));
        List<String> problems = new ArrayList<>(mix.problems());
        problems.addAll(cover.problems());
        if (!problems.equals(lastForestProblems)) {
            lastForestProblems = problems;
            for (String problem : problems) getLogger().warning("config.yml: " + problem + " (entry skipped or clamped)");
        }
        List<String> formProblems = new ArrayList<>();
        TreeForms forms = TreeForms.load(getDataFolder(), formProblems::add);
        if (!formProblems.equals(lastFormProblems)) {
            lastFormProblems = formProblems;
            for (String problem : formProblems) getLogger().warning(problem);
        }
        activeSettings = new ActiveTreeSettings(settings, current.on(Feature.BIOME_PROFILES) ? profiles : BiomeGrowthProfiles.EMPTY, mix, cover, forms);
        applySwitches();
        TreesWeb page = web;
        if (page != null) page.publishGuide();
    }

    /**
     * After a settings load: when a switch changed, online players get their command list again (the tree asks the
     * switches at every completion, so it is not registered again); the web guide is registered or removed.
     */
    private void applySwitches() {
        if (commandSwitches != null && !commandSwitches.equals(switches)) {
            commandSwitches = switches;
            try { core.command().refresh(); }
            catch (RuntimeException failure) { DebugMessages.high("[CustomTrees] command lists could not be sent again: " + failure); }
        }
        if (tutorialRegistered != on(Feature.TUTORIAL)) {
            if (on(Feature.TUTORIAL)) {
                core.registerTutorial(owner);
                tutorialRegistered = true;
            } else {
                try { core.gui().unregisterMenu(owner, "tutorial"); tutorialRegistered = false; }
                catch (NoSuchMethodError olderCore) { getLogger().fine("Core requires a restart to hide this tutorial."); }
            }
        }
        if (rankingsReady) applyRankings();   // rankings.enabled and herbarium.enabled apply without a restart
        if (commandSwitches == null) return; // still starting: onEnable registers the web page itself
        if (on(Feature.GUIDE) && web == null) startWeb();
        else if (!on(Feature.GUIDE) && web != null) { web.unregister(); web = null; }
    }

    /** Registers /customtrees once; the subcommands of switched-off features are hidden from help and tab completion. */
    private void registerCommands() {
        commandSwitches = switches == null ? Feature.Switches.read(null) : switches;
        core.command().register(owner, lang, commandSpec(this));
    }

    /** Optional web page; if it cannot be registered CustomTrees runs without it. */
    private void startWeb() {
        try {
            TreesWeb page = new TreesWeb(this, lang, this::currentSettings);
            web = page;
            page.register();
        } catch (RuntimeException failure) {
            web = null;
            DebugMessages.mid("[CustomTreesPlugin] Web page unavailable: " + failure);
        }
    }

    // ---- rankings trees:herbarium and trees:giants (1.48.0, Core 0.67.0) ----

    /** Set once the placeholders are registered at start; settings loads before that do not offer rankings yet. */
    private boolean rankingsReady, rankingsRefused;

    /** Offers or removes the rankings after the switches were read; nothing at all on a Core older than 0.67.0. */
    private void applyRankings() {
        if (core == null) return;
        Throwable refused = rankings(CoreApi.has("placeholder-rankings"), owner, core::placeholders,
                on(Feature.RANKINGS) && on(Feature.HERBARIUM), on(Feature.RANKINGS),
                () -> herbarium == null ? null : herbarium.data(), key -> lang == null ? key : lang.ref(key));
        if (refused != null && !rankingsRefused) {
            rankingsRefused = true;
            getLogger().warning("Rankings not offered: " + refused);
        }
    }

    /**
     * Declares (or removes) the rankings when Core has rankings. The class naming Core's ranking types is only loaded
     * inside this check. Returns the refusal (logged once by the caller), null when it worked or there was nothing to do.
     */
    static Throwable rankings(boolean coreHasRankings, org.bukkit.plugin.Plugin plugin,
                              java.util.function.Supplier<Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderInterface> registry,
                              boolean herbariumOn, boolean giantsOn, java.util.function.Supplier<Herbarium> data,
                              java.util.function.UnaryOperator<String> ref) {
        if (!coreHasRankings) return null;
        try {
            TreesRankings.apply(plugin, registry.get(), herbariumOn, giantsOn, data, ref);
            return null;
        } catch (RuntimeException | LinkageError refused) {
            return refused;
        }
    }

    /** The namespace {@code trees}: herbarium, breeding cooldown and grown counters (empty while switched off). */
    void registerPlaceholders(Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderInterface registry) {
        TreesPlaceholders.register(registry, owner, new TreesPlaceholders.Source() {
            @Override public boolean on(Feature feature) { return CustomTreesPlugin.this.on(feature); }
            @Override public Herbarium herbarium() { return herbarium == null ? null : herbarium.data(); }
            @Override public String rankName(Player viewer, Herbarium.Rank rank) { return herbarium.rankName(viewer, rank); }
            @Override public long breedCooldown(Player player) {
                Long ready = player.getPersistentDataContainer().get(SaplingBreeding.COOLDOWN, org.bukkit.persistence.PersistentDataType.LONG);
                return TreesPlaceholders.secondsLeft(ready == null ? 0L : ready, System.currentTimeMillis());
            }
            @Override public long[] grown() {
                GiantSaplingListener listener = saplingListener;
                return listener == null ? null : new long[] {listener.regularTreesGrown(), listener.giantTreesGrown(),
                        listener.colossalTreesGrown(), listener.shrubsGrown(), listener.hedgesGrown()};
            }
        }, key -> lang == null ? key : lang.ref(key));
    }

    /** Every switch in /vadmin features with its one-line description in the admin's language. */
    private void declareSwitches() { declareSwitches(core.settings().config(), owner, lang); }

    /** What Core receives for {@code /vadmin features}, after {@link TreesConfigEditor#register} (FeatureLabelsTest runs both). */
    static void declareSwitches(Vystorm.vystorm_core._uiMethods.settings.ConfigEditorInterface config, org.bukkit.plugin.Plugin plugin, Vystorm.vystorm_core.lang.Lang lang) {
        for (Feature feature : Feature.values()) {
            // A null label would also drop the label TreesConfigEditor set: every switch gets its own name (1.47.1).
            config.feature(plugin, feature.path, lang.ref(feature.label()), lang.ref(feature.description()));
        }
    }

    boolean hasWildForm(Herbarium.Plant plant) {
        return activeSettings != null && activeSettings.forms().has(plant.id());
    }

    private TreeSettings currentSettings() {
        ActiveTreeSettings active = activeSettings;
        return active == null ? null : active.settings();
    }

    private void applyLanguage() {
        lang.setLanguage(getConfig().getString("language", "auto"));
    }

    /** Localized action bar for a player (no-op before the language bundle exists, e.g. in unit tests). */
    void actionBar(Player player, String key, Object... placeholders) {
        if (lang != null && player != null) lang.actionBar(player, key, placeholders);
    }

    void message(Player player, String key, Object... placeholders) {
        if (lang != null && player != null) lang.send(player, key, placeholders);
    }

    String localized(Player player, String key) {
        return lang == null || player == null ? key : lang.plain(player, key);
    }

    public API core() {
        return Objects.requireNonNull(core, "Vystorm Core API is not bound");
    }

    public void onDisable() {
        if (panels != null) {
            try { panels.close(); }
            catch (RuntimeException failure) { DebugMessages.high("[CustomTrees] Panel cleanup failed: " + failure); }
            panels = null;
        }
        repair.stop();
        if (timber != null) timber.stop();
        if (regrowth != null) regrowth.stop();
        if (masters != null) masters.stop();
        if (worldTrees != null) worldTrees.close();
        if (fruitTrees != null) fruitTrees.stop();
        if (herbarium != null) herbarium.stop();
        if (saplingListener != null) saplingListener.clearPendingReservations();
        if (web != null) { web.unregister(); web = null; }
        if (core != null) { core.gui().unregisterMenus(owner); core.dialogs().removeAll(owner); }
        var group = tasks;
        if (group != null) { group.close(); tasks = null; }
        if (core != null) DebugMessages.mid("[CustomTreesPlugin 58] CustomTrees stopped");
    }

    @EventHandler
    public void onChunkUnload(org.bukkit.event.world.ChunkUnloadEvent event) {
        if (masters != null) masters.cleanArchivedMarkers(event.getChunk());
    }

    @EventHandler
    public void onWorldLoad(org.bukkit.event.world.WorldLoadEvent event) { if (masters != null) masters.nextResume(); }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        if (panels != null) panels.forget(event.getPlayer().getUniqueId());
        tutorialHints.remove(event.getPlayer().getUniqueId());
        if (saplingListener != null) saplingListener.onPlayerQuit(event.getPlayer());
        if (shaking != null) shaking.forget(event.getPlayer().getUniqueId());
        if (planting != null) planting.forget(event.getPlayer().getUniqueId());
        if (masters != null) masters.forget(event.getPlayer().getUniqueId());
    }

    private void warnUnknownWorlds() {
        TreeSettings current = currentSettings();
        if (current == null) {
            return;
        }
        for (String name : current.enabledWorlds()) {
            boolean known = Bukkit.getWorlds().stream().map(World::getName)
                    .anyMatch(world -> world.equalsIgnoreCase(name));
            if (!known) {
                DebugMessages.high("[CustomTreesPlugin] enabled-worlds contains unknown world '" + name + "'");
            }
        }
    }

    /** Throttled chat hint to the tutorial after a failed growth attempt (the action bar keeps the reason). */
    void tutorialHint(Player player) {
        if (!tutorialRegistered) return;
        if (!player.hasPermission("customtrees.grow")) return;
        long now = System.currentTimeMillis();
        Long last = tutorialHints.get(player.getUniqueId());
        if (last != null && now - last < TUTORIAL_HINT_COOLDOWN_MS) return;
        tutorialHints.put(player.getUniqueId(), now);
        var dismissed = new org.bukkit.NamespacedKey(owner, "tutorial_hint_dismissed");
        if (player.getPersistentDataContainer().has(dismissed)) return;
        Component hint = lang.component(player, "tutorial-hint")
                .append(Component.text(" ")).append(core.message().chat().button(lang.ref("qol.dismiss"), lang.ref("qol.dismiss"),
                        "customtrees.grow", p -> p.getPersistentDataContainer().set(dismissed, org.bukkit.persistence.PersistentDataType.BYTE, (byte) 1)))
                .append(core.message().chat().menu(lang.ref("action.tutorial"), TUTORIAL_MENU));
        if (web != null && web.available()) hint = hint.append(Component.text(" ")).append(guideButton(player, ""));
        core.compat().platform().sendMessage(player, hint);
    }

    /** Snapshot of what /customtrees status shows (command and web admin panel). Server thread. */
    TreesStatus status() {
        List<String> integrations = new ArrayList<>();
        for (String name : new String[] {"Iris", "CoreProtect", "SmoothTimber"}) {
            var other = Bukkit.getPluginManager().getPlugin(name);
            if (other != null && other.isEnabled()) integrations.add(name);
        }
        return new TreesStatus(owner.getDescription().getVersion(), currentSettings(),
                saplingListener.regularTreesGrown(), saplingListener.giantTreesGrown(),
                saplingListener.colossalTreesGrown(), saplingListener.shrubsGrown(), saplingListener.hedgesGrown(),
                saplingListener.glowstoneTreesGrown(), saplingListener.coalTreesGrown(),
                saplingListener.glowstoneBlocksPlaced(), saplingListener.coreProtectLoggedBlocks(),
                generatedTreeListener.inspectedChunks(), generatedTreeListener.replacedTrees(),
                generatedTreeListener.queuedTrees(), integrations, saplingListener.speciesTreesGrown());
    }

    /**
     * Re-reads config.yml and the language files (/customtrees reload and the web reload button). Returns null or the
     * validation error; on an error the previous settings stay active. Server thread.
     */
    String reload() {
        return reload(null);
    }

    /**
     * The settings menu saves through here: a config.yml with a YAML error is never saved over (the in-memory config
     * then holds only the jar defaults). The change stays active until the next restart and the error is reported.
     */
    void saveCheckedConfig() {
        String problem = YamlCheck.problem(new java.io.File(getDataFolder(), "config.yml"));
        if (problem == null) { owner.saveConfig(); return; }
        getLogger().severe("config.yml has a YAML error at " + problem + "; the change was not saved. Fix the file and reload.");
    }

    /** Config editor hook: {@code /customtrees reload}; a rejected value keeps the previous settings active. */
    private void applyEditedConfig() {
        String error = reload();
        if (error != null) throw new IllegalStateException(error);
    }

    String reload(String language) {
        // A config.yml with a YAML error is left as it is; the previous settings stay active (reported with line and column).
        String problem = YamlCheck.readConfig(owner, true);
        if (problem != null) return lang == null ? "config.yml: " + problem : lang.plain(language == null ? lang.language(null) : language, "config-error", "problem", problem);
        applyLanguage();
        lang.reload();
        if (herbarium != null) herbarium.recover();
        String error = settingsEditor.load(language == null ? lang.language(null) : language);
        if (error == null) {
            DebugMessages.mid("[CustomTreesPlugin 69] Configuration reloaded");
            warnUnknownWorlds();
            try {
                core.settings().changed(null);
            } catch (RuntimeException failure) {
                // The open settings pages are not refreshed.
            }
        } else {
            DebugMessages.mid("[CustomTreesPlugin 72] Configuration reload rejected: " + error);
        }
        return error;
    }

    // ---- command --------------------------------------------------------------------------------------------------

    /**
     * {@code /customtrees} as a Vystorm Core command tree (Core 0.45.0): names, aliases, usage and help come from
     * {@code commands.customtrees.*} in the language files ({@code /baumgarten setzling}, {@code /自定义树木 种植});
     * English always works. Without arguments it opens the tree guide like {@code guide}. {@code p} may be a mock or
     * {@code null} in tests that only look at names and help.
     */
    /**
     * Lists a subcommand in help and tab completion only while its switch (and trees.enabled) is on, asked at every
     * completion so a switch applies at once; while off it still answers the off message.
     */
    static CommandSpec.Builder gate(CommandSpec.Builder sub, CustomTreesPlugin p, Feature feature) {
        return p == null ? sub : sub.visibleWhen(() -> enabled(p, feature));
    }

    static CommandSpec commandSpec(CustomTreesPlugin p) {
        return CommandSpec.command("customtrees").aliases("vtrees")
                .executes(ctx -> { if (ctx.sender() instanceof Player player) p.commandHub(player); else p.commandGuide(ctx.sender(), null); })
                .sub("guide", s -> gate(s, p, Feature.GUIDE).aliases("web")
                        .arg(Arg.word("page").optional().suggests((ctx, prefix) -> {
                            List<String> pages = new ArrayList<>();
                            for (String page : GUIDE_PAGES)
                                if (!page.equals("admin") || ctx.sender().hasPermission(TreeSettingsEditor.PERMISSION)) pages.add(ctx.valueName(page));
                            return pages;
                        }))
                        .executes(ctx -> {
                            String input = ctx.get("page");
                            String page = input == null ? null : ctx.keyword(input, GUIDE_PAGES.toArray(String[]::new));
                            if (!p.off(ctx.sender(), Feature.GUIDE)) p.commandGuide(ctx.sender(), page != null ? page : input);
                        }))
                .sub("sapling", s -> gate(s, p, Feature.CROWN_CHOICE).permission("customtrees.grow").playerOnly()
                        .arg(Arg.word("form").optional().suggests((ctx, prefix) -> {
                            List<String> forms = new ArrayList<>();
                            forms.add("inspect");
                            for (var form : GrowthSapling.CrownForm.values()) forms.add(form.name().toLowerCase(Locale.ROOT));
                            return forms;
                        }))
                        .arg(Arg.word("size").optional().suggests((ctx, prefix) -> {
                            List<String> sizes = new ArrayList<>();
                            for (var size : GrowthSapling.GrowthClass.values()) sizes.add(size.name().toLowerCase(Locale.ROOT));
                            return sizes;
                        }))
                        .executes(ctx -> { if (!p.off(ctx.player(), Feature.CROWN_CHOICE)) p.commandSapling(ctx.player(), ctx.get("form"), ctx.get("size")); }))
                .sub("breed", s -> gate(s, p, Feature.BREEDING).permission("customtrees.breed").playerOnly().executes(ctx -> new SaplingBreeding(p).breed(ctx.player())))
                .sub("prune", s -> gate(s, p, Feature.GARDEN).permission("customtrees.garden").playerOnly().executes(ctx -> { if (!p.off(ctx.player(), Feature.GARDEN)) p.commandPrune(ctx.player()); }))
                .sub("plant", s -> gate(s, p, Feature.PLANTING).permission("customtrees.plant")
                        .arg(Arg.word("size").optional().suggests((ctx, prefix) -> {
                            List<String> sizes = new ArrayList<>();
                            if (ctx.sender() instanceof Player player && p.planting() != null) sizes.addAll(p.planting().sizeNames(player));
                            sizes.add("repeat");
                            sizes.add("retry");
                            sizes.add(ctx.valueName("off"));
                            sizes.add(ctx.valueName("status"));
                            return sizes;
                        }))
                        .executes(ctx -> {
                            String size = ctx.get("size");
                            String keyword = size == null ? null : ctx.keyword(size, "off", "status");
                            if (!p.off(ctx.sender(), Feature.PLANTING)) p.commandPlant(ctx.sender(), keyword == null ? size : keyword);
                        }))
                .sub("herbarium", s -> gate(s, p, Feature.HERBARIUM).permission("customtrees.herbarium")
                        .arg(Arg.word("player").optional().suggests((ctx, prefix) -> {
                            List<String> options = new ArrayList<>(List.of(ctx.valueName("top")));
                            if (Bukkit.getServer() != null) for (Player online : Bukkit.getOnlinePlayers()) options.add(online.getName());
                            if (p.herbarium() != null) for (var row : p.herbarium().data().savedPlayers())
                                if (!options.contains(row.name())) options.add(row.name());
                            return options;
                        }))
                        .executes(ctx -> {
                            String target = ctx.get("player");
                            if (!p.off(ctx.sender(), Feature.HERBARIUM)) p.commandHerbarium(ctx.sender(), target != null && ctx.keyword(target, "top") != null ? "top" : target);
                        }))
                .sub("next", s -> gate(s, p, Feature.HERBARIUM).permission("customtrees.herbarium").playerOnly()
                        .arg(Arg.word("plant").optional().suggests((ctx, prefix) ->
                                java.util.Arrays.stream(Herbarium.Plant.available()).map(Herbarium.Plant::id).toList()))
                        .executes(ctx -> { if (!p.off(ctx.player(), Feature.HERBARIUM)) p.commandNext(ctx.player(), ctx.get("plant")); }))
                .sub("timber", s -> gate(s, p, Feature.TIMBER).permission(TimberFeature.PERMISSION).playerOnly()
                        .arg(Arg.word("choice").optional().suggests((ctx, prefix) -> TimberFeature.PERSONAL_WORDS))
                        .executes(ctx -> { if (!p.off(ctx.player(), Feature.TIMBER) && p.timber() != null) p.timber().personalCommand(ctx.player(), ctx.get("choice")); }))
                .sub("master", s -> s.permission(MasterTrees.PERMISSION).visibleWhen(() -> p == null || p.masters() == null || p.masters().settings().enabled())
                        .arg(Arg.word("action").optional().suggests((ctx, prefix) -> List.of(ctx.valueName("remove"), ctx.valueName("list"))))
                        .arg(Arg.word("confirm").optional().suggests((ctx, prefix) -> ctx.keyword(ctx.get("action"), "remove") != null ? List.of(ctx.valueName("confirm")) : List.of()))
                        .executes(ctx -> {
                            String action = ctx.get("action"), confirm = ctx.get("confirm");
                            String word = action == null ? null : ctx.keyword(action, "remove", "list");
                            if (confirm != null && (!"remove".equals(word) || ctx.keyword(confirm, "confirm") == null)) {
                                p.lang().send(ctx.sender(), "master.usage");
                                return;
                            }
                            p.commandMaster(ctx.sender(), action == null ? "" : word == null ? "?" : word, confirm != null && ctx.keyword(confirm, "confirm") != null);
                        }))
                .sub("status", s -> s.permission(TreeSettingsEditor.PERMISSION)
                        .arg(Arg.word("view").optional().suggests((ctx, prefix) -> List.of("details")))
                        .executes(ctx -> {
                            // console and RCON keep the full status lines (released output, scripts and monitoring read them)
                            if ("details".equalsIgnoreCase(ctx.get("view")) || !(ctx.sender() instanceof org.bukkit.entity.Player))
                                p.commandDiagnostics(ctx.sender());
                            else p.commandStatus(ctx.sender());
                        }))
                .sub("reload", s -> s.permission(TreeSettingsEditor.PERMISSION).executes(ctx -> p.commandReload(ctx.sender())))
                .sub("repair", s -> s.permission(TreeSettingsEditor.PERMISSION)
                        .arg(Arg.word("scope").optional().suggests((ctx, prefix) -> List.of("64", "128", ctx.valueName("loaded"))))
                        .arg(Arg.word("apply").optional().suggests((ctx, prefix) -> List.of(ctx.valueName("apply"))))
                        .executes(ctx -> {
                            String scope = ctx.get("scope"), apply = ctx.get("apply");
                            if (scope != null && ctx.keyword(scope, "apply") != null) { apply = scope; scope = null; }
                            if (scope != null && ctx.keyword(scope, "loaded") != null) scope = "loaded";
                            boolean applying = apply != null && ctx.keyword(apply, "apply") != null;
                            if (apply != null && !applying) { p.lang().send(ctx.sender(), "repair.usage"); return; }
                            p.repair.command(ctx.sender(), scope, applying);
                        }))
                .build();
    }

    /** {@code /customtrees [guide|web] [page]}; {@code page} is an English page key, {@code null} or unknown input. */
    void commandHub(Player player) {
        try { if (panels != null && panels.openHub(player)) return; }
        catch (RuntimeException failure) { DebugMessages.high("[CustomTrees] Hub panel could not open: " + failure); }
        TreeMenus.hub(this, player);
    }

    void openSaplings(Player player) {
        try { if (panels != null && panels.openSaplings(player)) return; }
        catch (RuntimeException failure) { DebugMessages.high("[CustomTrees] Sapling panel could not open: " + failure); }
        planting.openSaplings(player);
    }

    void commandGuide(CommandSender sender, String page) {
        String key = page == null ? "" : page.toLowerCase(Locale.ROOT);
        if ("preview".equals(key)) { lang.send(sender, "growth.preview-note"); return; }
        if (!key.isEmpty() && !GUIDE_PAGES.contains(key)) { lang.send(sender, "command.usage"); return; }
        if (!(sender instanceof Player player)) { lang.send(sender, "command.players-only"); return; }
        openGuide(player, key.equals("guide") ? "" : key);
    }

    /** {@code /customtrees sapling <form> <size>}: turns the single held vanilla sapling into a tagged one. */
    void commandSapling(Player player, String form, String size) {
        if ("inspect".equalsIgnoreCase(form) && size == null) {
            var held = player.getInventory().getItemInMainHand();
            if (GrowthSapling.read(held).isEmpty()) lang.send(player, "garden.sapling-usage");
            else core.compat().platform().sendMessage(player, SaplingBreeding.Parents.describe(this, player, held));
            return;
        }
        makeSapling(player, form, size).send(this, player);
    }

    SaplingResult makeSapling(Player player, String form, String size) {
        if (!enabled(this, Feature.CROWN_CHOICE)) return new SaplingResult(false, "feature-off");
        if (!player.hasPermission("customtrees.grow")) return new SaplingResult(false, "command.no-permission");
        if (form == null || size == null) return new SaplingResult(false, "garden.sapling-usage");
        ItemStack held = player.getInventory().getItemInMainHand();
        var species = Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.TreeSpecies.fromSapling(held.getType());
        if (species == null || held.hasItemMeta()) return new SaplingResult(false, "garden.single-sapling");
        try {
            var crown = GrowthSapling.CrownForm.parseCommand(form);
            var growth = GrowthSapling.GrowthClass.valueOf(size.toUpperCase(Locale.ROOT));
            // Build the profile before consuming the single input.
            ItemStack tagged = GrowthSapling.create(core.compat().platform(), lang, lang.language(player), species, crown, growth);
            if (held.getAmount() == 1) player.getInventory().setItemInMainHand(tagged);
            else {
                if (!player.getInventory().addItem(tagged).isEmpty()) return new SaplingResult(false, "garden.inventory-full");
                held.setAmount(held.getAmount() - 1);
                player.getInventory().setItemInMainHand(held);
            }
            return new SaplingResult(true, "garden.sapling-ready");
        } catch (IllegalArgumentException bad) { return new SaplingResult(false, "garden.sapling-usage"); }
    }

    /** {@code /customtrees master [remove [confirm]|list]}: the menu, taking a master tree down, or the list. */
    void commandMaster(CommandSender sender, String action, boolean confirm) {
        if (masters == null || !masters.usable(sender)) { lang.send(sender, "command.no-permission"); return; }
        switch (action) {
            case "list" -> masters.list(sender);
            case "remove" -> { if (sender instanceof Player player) masters.remove(player, confirm); else lang.send(sender, "command.players-only"); }
            case "" -> { if (sender instanceof Player player) masters.openMenu(player); else lang.send(sender, "command.players-only"); }
            default -> lang.send(sender, "master.usage");
        }
    }

    void commandPrune(Player player) { gardens.prune(player); }

    void commandNext(Player player, String plant) { herbarium.suggest(player, plant); }

    /** {@code /customtrees plant [size|off]}; {@code size} {@code null} opens the menu. */
    void commandPlant(CommandSender sender, String size) {
        planting.command(sender, size == null ? new String[]{"plant"} : new String[]{"plant", size});
    }

    /** {@code /customtrees herbarium [player|top]}. */
    void commandHerbarium(CommandSender sender, String target) {
        herbarium.command(sender, target == null ? new String[]{"herbarium"} : new String[]{"herbarium", target});
    }

    void commandReload(CommandSender sender) {
        String error = reload(lang.language(sender));
        if (error == null) {
            lang.send(sender, "command.reloaded");
            return;
        }
        Component message = lang.component(sender, "command.reload-failed", "error", error);
        if (sender instanceof Player player) {
            core.compat().platform().sendMessage(player, message.append(Component.text(" "))
                    .append(core.message().chat().settings(lang.ref("action.settings"), SETTINGS_SECTION)));
        } else {
            core.compat().platform().sendMessage(sender, message);
        }
    }

    void commandStatus(CommandSender sender) {
        TreeSettings current = currentSettings();
        String worlds = current.enabledWorlds().isEmpty()
                ? lang.plain(sender, "command.all-worlds") : String.join(", ", current.enabledWorlds());
        List<String> paused = new ArrayList<>();
        if (regrowth != null && !regrowth.healthy()) paused.add("regrowth.yml");
        if (fruitTrees != null && !fruitTrees.healthy()) paused.add("fruittrees.yml");
        if (herbarium != null && !herbarium.healthy()) paused.add("herbarium.yml");
        lang.send(sender, "command.health", "version", owner.getDescription().getVersion(), "worlds", worlds);
        if (!paused.isEmpty()) lang.send(sender, "command.storage-paused", "files", String.join(", ", paused));
    }

    void commandDiagnostics(CommandSender sender) {
        TreeSettings current = currentSettings();
        String worlds = current.enabledWorlds().isEmpty()
                ? lang.plain(sender, "command.all-worlds") : String.join(", ", current.enabledWorlds());
        core.compat().platform().sendMessage(sender, status().commandLine(worlds));
        if (worldTrees != null) core.compat().platform().sendMessage(sender, String.format(Locale.ROOT, "CustomTrees world-trees: enabled=%s, height=%d, radius=%d, grown=%d, partial=%d, growing-now=%s",
                worldTreeSettings.enabled(), worldTreeSettings.treeHeight(), worldTreeSettings.treeRadius(), worldTrees.grownTotal(), worldTrees.partialTotal(), worldTrees.growing()));
        if (shaking != null && shakingOptions != null) core.compat().platform().sendMessage(sender, shaking.status(shakingOptions));
        if (herbarium != null) core.compat().platform().sendMessage(sender, herbarium.status());
        if (planting != null) core.compat().platform().sendMessage(sender, planting.status());
        if (timber != null) core.compat().platform().sendMessage(sender, timber.status());
        if (generatedTreeListener != null) core.compat().platform().sendMessage(sender, generatedTreeListener.status());
        if (regrowth != null) core.compat().platform().sendMessage(sender, "CustomTrees " + regrowth.status());
        if (fruitTrees != null) core.compat().platform().sendMessage(sender, "CustomTrees " + fruitTrees.status());
        if (gardens != null) core.compat().platform().sendMessage(sender, "CustomTrees " + gardens.status());
        if (sender instanceof Player player) {
            Component buttons = core.message().chat().settings(lang.ref("action.settings"), SETTINGS_SECTION)
                    .append(Component.text(" ")).append(core.message().chat().menu(lang.ref("action.tutorial"), TUTORIAL_MENU));
            if (web != null && web.available()) {
                buttons = buttons.append(Component.text(" ")).append(guideButton(player, "admin"));
            }
            core.compat().platform().sendMessage(player, buttons);
        }
    }

    /** Web guide in the overlay or as chat link; without the web platform the in-game tutorial. Server thread. */
    private void openGuide(Player player, String page) {
        Runnable tutorial = () -> {
            if (!core.gui().openMenu(player, TUTORIAL_MENU)) lang.send(player, "command.guide-unavailable");
        };
        TreesWeb current = web;
        if (current == null) {
            tutorial.run();
            return;
        }
        current.open(player, page, tutorial);
    }

    private Component guideButton(Player player, String page) {
        return lang.component(player, "action.web-guide")
                .clickEvent(ClickEvent.runCommand("/customtrees guide" + (page.isEmpty() ? "" : " " + page)));
    }
}
