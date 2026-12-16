package at.esoren.customtrees;

import Vystorm.vystorm_core.compat.PlatformCompatInterface;
import Vystorm.vystorm_core._parsersDebuggerEtc.debugger.DebugMessages;
import Vystorm.vystorm_core._uiMethods.autoGui.GuiCallbacks;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.schedule.TaskGroup;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

/**
 * Plugin side of the {@link Herbarium}: records forms grown by players, tells them about new forms and ranks, runs
 * optional rank commands, shows the chest menu and stores {@code herbarium.yml} (atomic writes, at most once a minute
 * and on shutdown). A broken file is moved aside, never overwritten. Server thread.
 */
final class HerbariumFeature {
    static final String FILE = "herbarium.yml";
    static final String MENU = "customtrees:herbarium";
    private static final int SUMMARY_SLOT = 4, TOP_SLOT = 45, PLANTING_SLOT = 53;
    /** Menu slots of the 13 plants: trees in the second and third row, fungi in the fourth. */
    /** Trees in the first two rows (room for twelve), the four fungi below. */
    private static final int[] TREE_SLOTS = {10, 11, 12, 13, 14, 15, 16, 20, 21, 22, 23, 24}, FUNGUS_SLOTS = {29, 30, 32, 33};

    /** Chest slot of every available plant, in the order of {@link Herbarium.Plant#available()}. */
    static int[] plantSlots(Herbarium.Plant[] plants) {
        int[] out = new int[plants.length];
        int trees = 0, fungi = 0;
        for (int i = 0; i < plants.length; i++) out[i] = plants[i].fungus() ? FUNGUS_SLOTS[fungi++] : TREE_SLOTS[trees++];
        return out;
    }

    private final CustomTreesPlugin plugin;
    private final Lang lang;
    private final Path file;
    private Herbarium data = new Herbarium();
    /** Remains read-only until a restored file is loaded. */
    private boolean broken;
    private volatile Herbarium.Options options = Herbarium.Options.read(new YamlConfiguration());
    private TaskGroup tasks;

    HerbariumFeature(CustomTreesPlugin plugin, Lang lang) {
        this.plugin = plugin;
        this.lang = lang;
        this.file = plugin.getDataFolder().toPath().resolve(FILE);
    }

    void start() {
        load();
        try {
            plugin.core().settings().register(plugin.owner(), Vystorm.vystorm_core._uiMethods.settings.SettingsSection.player(
                    "herbarium-notices", lang.ref("herbarium.menu-title"), lang.ref("herbarium.menu-description"),
                    List.of(noticeSetting("personal-notices"), noticeSetting("server-notices"))));
        } catch (RuntimeException unavailable) { DebugMessages.mid("[CustomTrees] Herbarium preferences unavailable: " + unavailable); }
        tasks = plugin.core().tasks().of(plugin.owner(), "herbarium");
        tasks.timer(1200L, 1200L, this::save);
    }

    private Vystorm.vystorm_core._uiMethods.settings.Setting noticeSetting(String key) {
        String label = lang.ref("herbarium." + key);
        return Vystorm.vystorm_core._uiMethods.settings.Setting.toggle(key, label, label,
                player -> notices(player, key), (player, value) -> {
                    plugin.core().settings().prefs().setBool(plugin.owner(), player, key, value);
                    return null;
                });
    }

    private boolean notices(Player player, String key) {
        return plugin.core().settings().prefs().bool(plugin.owner(), player, key, true);
    }

    void stop() {
        if (tasks != null) tasks.close();
        save();
    }

    void recover() { if (broken && Files.isRegularFile(file)) load(); }

    void apply(Herbarium.Options options) { this.options = options; }
    Herbarium.Options options() { return options; }
    boolean healthy() { return !broken; }
    boolean enabled() { return options.enabled(); }
    Herbarium data() { return data; }

    private void load() {
        Herbarium loaded = read(file, plugin.getLogger());
        broken = loaded == null;
        data = loaded == null ? new Herbarium() : loaded;
    }

    /**
     * Reads {@code file}; a missing file is an empty herbarium. An unreadable file is moved aside as
     * {@code herbarium.yml.broken-<date-time>} and null is returned: the caller then never saves (read-only until restart),
     * so the collection is never overwritten with an empty one, even when the move fails.
     */
    static Herbarium read(Path file, java.util.logging.Logger logger) {
        if (Files.notExists(file)) {
            Path folder = file.toAbsolutePath().getParent();
            if (Files.notExists(folder)) return new Herbarium();
            try (var backups = Files.newDirectoryStream(folder, file.getFileName() + ".broken-*")) {
                if (!backups.iterator().hasNext()) return new Herbarium();
                logger.severe("The Herbarium is paused. Restore herbarium.yml from its backup and reload CustomTrees.");
            } catch (IOException | java.nio.file.DirectoryIteratorException unreadable) {
                logger.severe("Cannot check the Herbarium recovery files: " + unreadable);
            }
            return null;
        }
        if (!Files.isRegularFile(file)) { logger.severe("Cannot open herbarium.yml as a regular file. Restore it and reload."); return null; }
        try {
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.loadFromString(Files.readString(file, StandardCharsets.UTF_8));
            return Herbarium.fromYaml(yaml);
        } catch (IOException | InvalidConfigurationException | RuntimeException broken) {
            Path aside = file.resolveSibling(file.getFileName() + ".broken-"
                    + java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")));
            String kept = file.getFileName().toString();
            try { Files.move(file, aside); kept = aside.getFileName().toString(); } catch (IOException ignored) { /* stays in place */ }
            logger.severe(file.getFileName() + " could not be read (" + broken + "). It was kept as " + kept
                    + ". Restore " + file.getFileName() + " and reload CustomTrees to resume awards.");
            return null;
        }
    }

    /** Writes herbarium.yml if something changed. */
    void save() {
        if (broken || !data.dirty()) return;
        try {
            Files.createDirectories(file.getParent());
            plugin.core().data().files().write(file, data.toYaml().saveToString().getBytes(StandardCharsets.UTF_8));
            data.saved();
        } catch (IOException | RuntimeException failure) {
            DebugMessages.high("[CustomTrees] herbarium.yml could not be saved: " + failure);
        }
    }

    /** A sapling formation grew for {@code player}; {@code luminous} also records the luminous form. */
    void grown(Player player, Herbarium.Plant plant, Herbarium.Stage stage, boolean luminous) {
        if (player == null || plant == null || stage == null) return;
        if (broken) { lang.send(player, "herbarium.storage-paused"); return; }
        record(player, plant, luminous ? List.of(stage, Herbarium.Stage.LUMINOUS) : List.of(stage));
    }

    void offlineGrowth(UUID owner, String name, Herbarium.Plant plant, Herbarium.Stage stage) {
        if (!broken && options.enabled()) data.record(owner, name, plant, stage);
    }

    void offlineMaster(UUID owner, String name, String species) {
        if (!broken && options.enabled()) data.recordMaster(owner, name, species);
    }

    /** A world tree or fungus of {@code width} grew (completely or partly) for {@code player}. */
    void worldGrown(Player player, Material plantMaterial, int width) {
        Herbarium.Plant plant = Herbarium.Plant.of(plantMaterial);
        if (player == null || plant == null) return;
        if (broken) { lang.send(player, "herbarium.storage-paused"); return; }
        var stage = plant.fungus() ? Herbarium.Stage.fungus(width) : width == 10 ? Herbarium.Stage.WORLD : null;
        if (stage != null) record(player, plant, List.of(stage));
    }

    /**
     * A giant (3x3) or colossal (5x5) tree from saplings, or a 10x10 world tree, grew for {@code player}: counted for the
     * ranking trees:giants (1.48.0), whatever the herbarium switch says; saved with herbarium.yml.
     */
    void giantGrown(Player player) {
        if (player == null || broken) return;
        data.giantGrown(player.getUniqueId(), player.getName());
    }

    /** A master tree grew for an admin (1.53.0): an entry only admins see; it does not count for forms or ranks. */
    void masterGrown(Player player, String species) {
        if (player == null || !options.enabled() || !player.hasPermission("customtrees.herbarium") || !player.hasPermission(MasterTrees.PERMISSION)) return;
        if (broken) { lang.send(player, "herbarium.storage-paused"); return; }
        if (data.recordMaster(player.getUniqueId(), player.getName(), species))
            lang.send(player, "master.herbarium-entry", "species", lang.plain(player, "master.species." + species));
    }

    /** Whether a growth of this class or world formation counts as a giant tree (trees only, no fungi). */
    static boolean countsAsGiant(Herbarium.Plant plant, Herbarium.Stage stage) {
        return plant != null && !plant.fungus()
                && (stage == Herbarium.Stage.GIANT || stage == Herbarium.Stage.COLOSSAL || stage == Herbarium.Stage.WORLD);
    }

    private void record(Player player, Herbarium.Plant plant, List<Herbarium.Stage> stages) {
        Herbarium.Options current = options;
        if (!current.enabled() || !player.hasPermission("customtrees.herbarium")) return;
        List<String> discoveries = new ArrayList<>();
        Herbarium.Rank rank = null;
        for (var stage : stages) {
            var recorded = data.record(player.getUniqueId(), player.getName(), plant, stage);
            if (!recorded.added()) continue;
            discoveries.add(stageName(player, stage));
            if (recorded.rankUp() != null) rank = recorded.rankUp();
        }
        if (discoveries.isEmpty()) return;
        if (notices(player, "personal-notices")) {
            plugin.core().compat().platform().sendMessage(player, lang.component(player, "herbarium.new-entry", "plant", plantName(player, plant),
                    "stage", String.join(", ", discoveries), "count", data.found(player.getUniqueId()), "total", Herbarium.TOTAL)
                    .append(Component.space()).append(lang.component(player, "herbarium.open")
                            .clickEvent(ClickEvent.runCommand("/customtrees herbarium"))));
            if (rank != null) {
                lang.send(player, "herbarium.rank-up", "rank", rankName(player, rank));
                player.playSound(player.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.7f, 1.2f);
            }
        }
        if (rank == null) return;
        if (current.announceRanks() && !current.announceRanksInChat()) rankCue(player);
        else if (current.announceRanks()) {
            for (Player other : Bukkit.getOnlinePlayers()) {
                if (other != player && notices(other, "server-notices")) lang.send(other, "herbarium.rank-broadcast", "player", player.getName(), "rank", rankName(other, rank));
            }
        }
        for (String command : current.rankCommands().getOrDefault(rank, List.of())) {
            // Console commands run on the global thread (Folia refuses them from a player's thread).
            try {
                CustomTreesPlugin.tasks(plugin).console(command.replace("{player}", player.getName())).exceptionally(failure -> {
                    DebugMessages.high("[CustomTrees] Herbarium rank command failed (" + command + "): " + failure);
                    return false;
                });
            } catch (RuntimeException failure) {
                DebugMessages.high("[CustomTrees] Herbarium rank command failed (" + command + "): " + failure);
            }
        }
    }

    /**
     * A new herbarium rank shows itself in the world (T-326): green sparks and a vanilla chime at the player for
     * everyone nearby, no chat line to other players unless herbarium.announce-ranks-in-chat is on.
     */
    private static void rankCue(Player player) {
        org.bukkit.Location at = player.getLocation().add(0, 1.0, 0);
        try { player.getWorld().spawnParticle(org.bukkit.Particle.HAPPY_VILLAGER, at, 30, 0.5, 0.7, 0.5, 0.0); }
        catch (RuntimeException | LinkageError ignored) { }
        try { player.getWorld().playSound(at, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.0f, 1.2f); }
        catch (RuntimeException | LinkageError ignored) { }
    }

    String plantName(CommandSender viewer, Herbarium.Plant plant) { return lang.plain(viewer, "herbarium.plant." + plant.id()); }
    String stageName(CommandSender viewer, Herbarium.Stage stage) { return lang.plain(viewer, "herbarium.stage." + stage.id); }
    String rankName(CommandSender viewer, Herbarium.Rank rank) { return lang.plain(viewer, "herbarium.rank." + rank.id()); }

    /** {@code /customtrees herbarium [player|top]}. */
    void command(CommandSender sender, String[] args) {
        if (!enabled()) { lang.send(sender, "feature-off"); return; }
        if (!sender.hasPermission("customtrees.herbarium")) { lang.send(sender, "command.no-permission"); return; }
        if (args.length > 2) { lang.send(sender, "herbarium.usage"); return; }
        if (args.length == 2 && args[1].equalsIgnoreCase("top")) { sendTop(sender); return; }
        if (!(sender instanceof Player player)) {
            if (args.length == 1) { lang.send(sender, "herbarium.usage"); return; }
            sendSummary(sender, args[1]);
            return;
        }
        if (args.length == 1) { open(player, player.getUniqueId(), player.getName()); return; }
        Player online = Bukkit.getPlayerExact(args[1]);
        UUID target = online != null ? online.getUniqueId() : data.find(args[1]);
        if (target == null) { lang.send(sender, "herbarium.unknown-player", "player", args[1]); return; }
        open(player, target, online != null ? online.getName() : data.name(target));
    }

    private void sendSummary(CommandSender sender, String name) {
        UUID target = data.find(name);
        if (target == null) { lang.send(sender, "herbarium.unknown-player", "player", name); return; }
        int found = data.found(target);
        lang.send(sender, "herbarium.summary", "player", data.name(target), "rank", rankName(sender, Herbarium.Rank.of(found)));
        lang.send(sender, "herbarium.summary-progress", "count", found, "total", Herbarium.TOTAL);
    }

    void sendTop(CommandSender sender) {
        if (sender instanceof Player p) {
            TreeMenus.collectors(plugin, p, null, 0, () -> open(p, p.getUniqueId(), p.getName()));
            return;
        }
        List<Herbarium.Standing> top = data.top(10);
        if (top.isEmpty()) { lang.send(sender, "herbarium.top-empty"); return; }
        lang.send(sender, "herbarium.top-header", "total", Herbarium.TOTAL);
        for (int i = 0; i < top.size(); i++) {
            Herbarium.Standing standing = top.get(i);
            lang.send(sender, "herbarium.top-line", "place", i + 1, "player", standing.name(), "count", standing.found(),
                    "rank", rankName(sender, Herbarium.Rank.of(standing.found())));
        }
    }

    void suggest(Player player, String input) {
        if (!player.hasPermission("customtrees.herbarium")) { lang.send(player, "command.no-permission"); return; }
        if (!enabled()) { lang.send(player, "feature-off"); return; }
        Herbarium.Plant plant = null;
        if (input != null) {
            for (Herbarium.Plant candidate : Herbarium.Plant.available())
                if (candidate.id().equalsIgnoreCase(input)) plant = candidate;
            if (plant == null) { lang.send(player, "herbarium.next-unknown", "plant", input); return; }
        }
        boolean singles = CustomTreesPlugin.enabled(plugin, Feature.CUSTOM_GROWTH);
        boolean worlds = CustomTreesPlugin.enabled(plugin, Feature.WORLD_TREES);
        Herbarium.Suggestion next = data.next(player.getUniqueId(), plant, (species, stage) -> switch (stage) {
            case SINGLE -> singles && (species != Herbarium.Plant.AZALEA || plugin.hasWildForm(species));
            case MEDIUM -> singles;
            case LUMINOUS -> singles && CustomTreesPlugin.enabled(plugin, Feature.GLOWSTONE);
            case GIANT -> CustomTreesPlugin.enabled(plugin, Feature.GIANT_BONEMEAL);
            case COLOSSAL -> CustomTreesPlugin.enabled(plugin, Feature.COLOSSAL_BONEMEAL);
            case HEDGE -> singles && CustomTreesPlugin.enabled(plugin, Feature.SHRUBS_HEDGES);
            case FUNGUS_1 -> worlds || singles && plugin.hasWildForm(species);
            case WORLD, FUNGUS_2, FUNGUS_3, FUNGUS_5, FUNGUS_10 -> worlds;
        });
        if (next == null) {
            lang.send(player, data.next(player.getUniqueId(), plant) == null
                    ? "herbarium.next-complete" : "herbarium.next-unavailable");
            return;
        }
        lang.send(player, "herbarium.next-form", "plant", plantName(player, next.plant()),
                "stage", stageName(player, next.stage()));
        lang.send(player, "herbarium.recipe." + next.recipe(), "count", next.plants(), "width", next.width());
        lang.send(player, "herbarium.next-rules");
    }

    boolean usable(Player player) { return enabled() && player.hasPermission("customtrees.herbarium"); }

    /** Opens the collection through Panels, with the original read-only chest as fallback. */
    void open(Player viewer, UUID target, String targetName) {
        if (!usable(viewer)) { lang.send(viewer, enabled() ? "command.no-permission" : "feature-off"); return; }
        if (!plugin.openHerbariumPanel(viewer, target, targetName)) openChest(viewer, target, targetName);
    }

    void openChest(Player viewer, UUID target, String targetName) {
        if (!usable(viewer)) { lang.send(viewer, enabled() ? "command.no-permission" : "feature-off"); return; }
        String name = targetName == null ? viewer.getName() : targetName;
        Inventory inventory = plugin.core().gui().createInventory(plugin.owner(), null, viewer.getUniqueId(), 54,
                lang.text(viewer, "herbarium.title", "player", name), new GuiCallbacks() {
                    @Override public void click(InventoryClickEvent event) {
                        event.setCancelled(true);
                        if (event.getClickedInventory() != plugin.core().compat().inventory().top(event.getView())) return;
                        int slot = event.getRawSlot();
                        int[] slots = plantSlots(Herbarium.Plant.available());
                        for (int i = 0; i < slots.length; i++) {
                            if (slot != slots[i]) continue;
                            String plant = Herbarium.Plant.available()[i].id();
                            CustomTreesPlugin.tasks(plugin).entity(viewer, () -> { viewer.closeInventory(); suggest(viewer, plant); });
                            return;
                        }
                        if (slot == 49) CustomTreesPlugin.tasks(plugin).entity(viewer, () -> plugin.commandHub(viewer));
                        if (slot == TOP_SLOT) CustomTreesPlugin.tasks(plugin).entity(viewer, () -> TreeMenus.collectors(plugin, viewer, null, 0, () -> openChest(viewer, target, targetName)));
                        else if (slot == PLANTING_SLOT && plugin.planting() != null && plugin.planting().usable(viewer))
                            CustomTreesPlugin.tasks(plugin).entity(viewer, () -> plugin.planting().openChest(viewer, () -> openChest(viewer, target, targetName)));
                    }
                });
        int found = data.found(target);
        Herbarium.Rank rank = Herbarium.Rank.of(found);
        List<Component> summary = new ArrayList<>();
        summary.add(line(viewer, "herbarium.summary-progress", "count", found, "total", Herbarium.TOTAL));
        Herbarium.Rank next = rank.next();
        summary.add(next == null ? line(viewer, "herbarium.summary-max")
                : line(viewer, "herbarium.summary-next", "rank", rankName(viewer, next), "needed", next.needed()));
        TreeMenus.tile(plugin, viewer, inventory, 49, Material.COMPASS, "qol.hub");
        inventory.setItem(SUMMARY_SLOT, item(plugin.core().compat().platform(), Material.BOOK, lang.component(viewer, "herbarium.summary", "player", name,
                "rank", rankName(viewer, rank)), summary, rank == Herbarium.Rank.KEEPER));
        Herbarium.Plant[] plants = Herbarium.Plant.available();
        for (int i = 0; i < plants.length; i++) {
            Herbarium.Plant plant = plants[i];
            List<Component> lore = new ArrayList<>();
            int plantFound = data.found(target, plant);
            lore.add(line(viewer, "herbarium.plant-progress", "count", plantFound, "total", plant.stages().size()));
            lore.add(line(viewer, "herbarium.next-click"));
            for (Herbarium.Stage stage : plant.stages()) {
                lore.add(line(viewer, data.has(target, plant, stage) ? "herbarium.found" : "herbarium.missing",
                        "stage", stageName(viewer, stage)));
            }
            ItemStack icon = item(plugin.core().compat().platform(), plant.icon, Component.text(plantName(viewer, plant)), lore, plantFound == plant.stages().size());
            icon.setAmount(Math.max(1, plantFound));
            inventory.setItem(plantSlots(plants)[i], icon);
        }
        List<Component> topLore = new ArrayList<>();
        List<Herbarium.Standing> top = data.top(5);
        for (int i = 0; i < top.size(); i++) {
            topLore.add(line(viewer, "herbarium.top-line", "place", i + 1, "player", top.get(i).name(),
                    "count", top.get(i).found(), "rank", rankName(viewer, Herbarium.Rank.of(top.get(i).found()))));
        }
        if (top.isEmpty()) topLore.add(line(viewer, "herbarium.top-empty"));
        inventory.setItem(TOP_SLOT, item(plugin.core().compat().platform(), Material.GOLDEN_HOE, lang.component(viewer, "herbarium.top-button"), topLore, false));
        if (plugin.planting() != null && plugin.planting().usable(viewer)) {
            inventory.setItem(PLANTING_SLOT, item(plugin.core().compat().platform(), Material.OAK_SAPLING, lang.component(viewer, "herbarium.planting-button"),
                    List.of(line(viewer, "planting.menu-description")), false));
        }
        viewer.openInventory(inventory);
    }

    private Component line(Player viewer, String key, Object... placeholders) {
        return lang.component(viewer, key, placeholders).decoration(TextDecoration.ITALIC, false);
    }

    static ItemStack item(PlatformCompatInterface platform, Material material, Component name, List<Component> lore, boolean glint) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return item;
        platform.displayName(meta, name.decoration(TextDecoration.ITALIC, false));
        platform.lore(meta, lore);
        if (glint) meta.setEnchantmentGlintOverride(true);
        item.setItemMeta(meta);
        return item;
    }

    /** Status line of {@code /customtrees status}. */
    static String statusLine(Herbarium.Options options, int collectors, int keepers) {
        return String.format(Locale.ROOT, "CustomTrees herbarium: enabled=%s, forms=%d, collectors=%d, all-forms=%d, announce-ranks=%s, rank-commands=%d",
                options.enabled(), Herbarium.TOTAL, collectors, keepers, options.announceRanks(),
                options.rankCommands().values().stream().mapToInt(List::size).sum());
    }

    String status() { return statusLine(options, data.collectors(), data.keepers()); }
}
