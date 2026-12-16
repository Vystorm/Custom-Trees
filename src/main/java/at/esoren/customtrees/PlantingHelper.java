package at.esoren.customtrees;

import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructurePos;
import Vystorm.vystorm_core._uiMethods.autoGui.GuiCallbacks;
import Vystorm.vystorm_core.lang.Lang;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

/**
 * Planting helper: a player picks a square or hedge row (menu or {@code /customtrees plant 3x3}); the next sapling, propagule,
 * mushroom or fungus they place fills the selected formation from their inventory. Every spot must be free with fitting
 * ground, otherwise nothing is planted and the blocked spots are shown. Each plant fires a normal
 * {@link BlockPlaceEvent}, so protection plugins and CoreProtect see it; one refusal undoes the whole square.
 * Untagged plants only (tagged profile saplings stay one by one). Server thread.
 */
final class PlantingHelper implements Listener {
    static final String MENU = "customtrees:planting";
    private static final int[] SIZE_SLOTS = {10, 12, 14, 16};
    private static final int OFF_SLOT = 31;
    /** Master trees (1.53.0), only shown to admins. */
    private static final int MASTER_SLOT = 35;
    /** Fifth chest row (1.50.0), only while the sapling or breeding tiles are shown: form, size, make, breed. */
    private static final int FORM_SLOT = 37, GROWTH_SLOT = 39, MAKE_SLOT = 41, BREED_SLOT = 43;
    private final Map<UUID, Integer> hedgeLengths = new java.util.concurrent.ConcurrentHashMap<>();

    private record Armed(PlantingStencil.Pattern pattern, long expiresMillis) {}

    /** The crown form and growth size a player picked for "Make sapling" (screen and chest share it). */
    record SaplingChoice(GrowthSapling.CrownForm form, GrowthSapling.GrowthClass size) {
        static final SaplingChoice DEFAULT = new SaplingChoice(GrowthSapling.CrownForm.RANDOM, GrowthSapling.GrowthClass.NORMAL);

        SaplingChoice withForm(GrowthSapling.CrownForm next) { return new SaplingChoice(next, size); }
        SaplingChoice withSize(GrowthSapling.GrowthClass next) { return new SaplingChoice(form, next); }
        SaplingChoice nextForm(int step) { return withForm(cycle(GrowthSapling.CrownForm.values(), form, step)); }
        SaplingChoice nextSize(int step) { return withSize(cycle(GrowthSapling.GrowthClass.values(), size, step)); }

        /** The words {@code /customtrees sapling <form> <size>} takes. */
        String formWord() { return form.name().toLowerCase(java.util.Locale.ROOT); }
        String sizeWord() { return size.name().toLowerCase(java.util.Locale.ROOT); }

        private static <E extends Enum<E>> E cycle(E[] values, E current, int step) {
            return values[Math.floorMod(current.ordinal() + step, values.length)];
        }
    }

    private final CustomTreesPlugin plugin;
    private final Lang lang;
    private final Map<UUID, Armed> armed = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, SaplingChoice> saplingChoices = new java.util.concurrent.ConcurrentHashMap<>();
    private volatile PlantingStencil.Options options = PlantingStencil.Options.read(new org.bukkit.configuration.file.YamlConfiguration());
    private boolean firing;
    private long squares, plants;

    PlantingHelper(CustomTreesPlugin plugin, Lang lang) {
        this.plugin = plugin;
        this.lang = lang;
    }

    void apply(PlantingStencil.Options options) {
        this.options = options;
        if (!options.enabled()) armed.clear();
        else armed.values().removeIf(entry -> (entry.pattern().hedge() || entry.pattern().size() != MasterTrees.SIZE) && !entry.pattern().allowed(options));
    }

    boolean usable(Player player) { return options.enabled() && player.hasPermission("customtrees.plant"); }

    /** The 25x25 square of master trees (1.53.0) is only for admins with customtrees.master; the others follow max-size. */
    boolean allowed(Player player, PlantingStencil.Pattern pattern) {
        if (!pattern.hedge() && pattern.size() == MasterTrees.SIZE) return options.enabled() && plugin.masters() != null && plugin.masters().usable(player);
        return pattern.allowed(options);
    }

    /** Current selection, or null after expiry. */
    Armed selection(Player player) {
        Armed entry = armed.get(player.getUniqueId());
        if (entry == null) return null;
        if (System.currentTimeMillis() > entry.expiresMillis()) { armed.remove(player.getUniqueId()); return null; }
        return entry;
    }

    record Anchor(UUID world, StructurePos position, Material plant, BlockFace facing, Armed selection) {}
    private final Map<UUID, Anchor> anchors = new java.util.concurrent.ConcurrentHashMap<>();
    private boolean repeats(Player player) {
        var key = new org.bukkit.NamespacedKey("customtrees", "repeat_planting");
        var data = player.getPersistentDataContainer();
        return data == null || !data.has(key) ? options.keepActive() :
                data.getOrDefault(key, org.bukkit.persistence.PersistentDataType.BYTE, (byte) 0) != 0;
    }

    private void retry(Player player) {
        Anchor a = anchors.get(player.getUniqueId());
        World world = player.getWorld();
        if (a == null || !world.getUID().equals(a.world()) || selection(player) != a.selection()
                || !allowed(player, a.selection().pattern()) || !world.isChunkLoaded(a.position().x() >> 4, a.position().z() >> 4)
                || player.getLocation().distanceSquared(new org.bukkit.Location(world, a.position().x(), a.position().y(), a.position().z())) > 64
                || world.getBlockAt(a.position().x(), a.position().y(), a.position().z()).getType() != a.plant()) {
            lang.send(player, "planting.status-none");
            return;
        }
        fill(player, world, a.position(), a.plant(), a.facing(), a.selection().pattern());
    }

    void forget(UUID player) { anchors.remove(player); armed.remove(player); saplingChoices.remove(player); hedgeLengths.remove(player); }

    SaplingChoice saplingChoice(Player player) { return saplingChoices.getOrDefault(player.getUniqueId(), SaplingChoice.DEFAULT); }

    void saplingChoice(Player player, SaplingChoice choice) { saplingChoices.put(player.getUniqueId(), choice); }

    /** "Make sapling" is shown: the same switch and permission as {@code /customtrees sapling}. */
    boolean saplingUsable(Player player) {
        return CustomTreesPlugin.enabled(plugin, Feature.CROWN_CHOICE) && player.hasPermission("customtrees.grow");
    }

    /** "Breed saplings" is shown: the same switch and permission as {@code /customtrees breed}. */
    boolean breedUsable(Player player) {
        return CustomTreesPlugin.enabled(plugin, Feature.BREEDING) && player.hasPermission("customtrees.breed");
    }

    /** The menu button runs exactly what {@code /customtrees sapling <form> <size>} runs (held sapling, messages). */
    SaplingResult makeSapling(Player player) {
        SaplingChoice choice = saplingChoice(player);
        return plugin.makeSapling(player, choice.formWord(), choice.sizeWord());
    }

    SaplingResult breed(Player player, SaplingBreeding.Parents parents) {
        return new SaplingBreeding(plugin).breed(player, parents);
    }

    private void confirmBreed(Player player, Runnable back) {
        if (!breedUsable(player)) { lang.send(player, "breeding.unavailable"); return; }
        var parents = SaplingBreeding.Parents.held(player);
        TreeMenus.confirm(plugin, player, lang.plain(player, "planting.breed"), parents.description(plugin, player),
                () -> breed(player, parents).send(plugin, player), back, this::breedUsable);
    }

    String status() {
        long now = System.currentTimeMillis();
        int active = (int) armed.values().stream().filter(entry -> entry.expiresMillis() >= now).count();
        return PlantingStencil.statusLine(options, squares, plants, active);
    }

    /** {@code /customtrees plant [2x2|3x3|5x5|10x10|hedgeN|off]}; without an argument the menu. */
    void command(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) { lang.send(sender, "command.players-only"); return; }
        if (!options.enabled()) { lang.send(player, "feature-off"); return; }
        if (!player.hasPermission("customtrees.plant")) { lang.send(player, "command.no-permission"); return; }
        if (!CustomTreesPlugin.flags(plugin).allowedOrTell(TreeFlags.Key.TREE_GARDEN, player, player.getLocation())) return;
        if (args.length == 1) { openMenu(player); return; }
        if (args.length != 2) { lang.send(player, "planting.usage"); return; }
        if (args[1].equalsIgnoreCase("retry")) { retry(player); return; }
        if (args[1].equalsIgnoreCase("repeat")) {
            boolean repeat = !repeats(player);
            player.getPersistentDataContainer().set(new org.bukkit.NamespacedKey("customtrees", "repeat_planting"),
                    org.bukkit.persistence.PersistentDataType.BYTE, (byte) (repeat ? 1 : 0));
            lang.send(player, repeat ? "planting.status-repeat" : "planting.status-once");
            return;
        }
        if (args[1].equalsIgnoreCase("off")) { disarm(player); return; }
        if (args[1].equalsIgnoreCase("status")) {
            plugin.core().compat().platform().sendMessage(player, selectionStatus(player));
            return;
        }
        PlantingStencil.Pattern pattern = PlantingStencil.Pattern.parse(args[1]);
        if (pattern == null && args[1].replace("×", "x").equalsIgnoreCase("25x25")) pattern = new PlantingStencil.Pattern(MasterTrees.SIZE, false);
        if (pattern == null) { lang.send(player, "planting.usage"); return; }
        if (!allowed(player, pattern)) {
            String setting = pattern.hedge() ? "planting-helper.max-hedge-length" :
                    pattern.size() == MasterTrees.SIZE ? "master-trees.enabled / customtrees.master" : "planting-helper.max-size";
            lang.send(player, "qol.limit", "setting", setting);
            return;
        }
        arm(player, pattern);
    }

    String selectionStatus(Player player) {
        Armed current = selection(player);
        if (current == null) return lang.plain(player, "planting.status-none");
        var pattern = current.pattern();
        return lang.plain(player, "planting.status-selection", "pattern", lang.plain(player, pattern.key("size"), "size", pattern.size()),
                "count", pattern.hedge() ? pattern.size() : pattern.size() * pattern.size(),
                "seconds", Math.max(0, (current.expiresMillis() - System.currentTimeMillis() + 999) / 1000),
                "mode", lang.plain(player, repeats(player) ? "planting.status-repeat" : "planting.status-once"));
    }

    private void retryButton(Player player) {
        plugin.core().compat().platform().sendMessage(player, plugin.core().message().chat().button(
                lang.ref("planting.retry"), lang.ref("planting.retry"), "customtrees.plant",
                p -> { if (usable(p)) retry(p); }));
    }

    int hedgeLength(Player player) {
        return Math.min(options.maxHedgeLength(), hedgeLengths.getOrDefault(player.getUniqueId(), 4));
    }

    void hedgeLength(Player player, int size) {
        if (size >= 4 && size <= options.maxHedgeLength()) hedgeLengths.put(player.getUniqueId(), size);
    }

    void arm(Player player, int size) { arm(player, new PlantingStencil.Pattern(size, false)); }

    void arm(Player player, PlantingStencil.Pattern pattern) {
        if (!usable(player) || !allowed(player, pattern)) { lang.send(player, "planting.disabled"); return; }
        if (!CustomTreesPlugin.flags(plugin).allowedOrTell(TreeFlags.Key.TREE_GARDEN, player, player.getLocation())) return;
        armed.put(player.getUniqueId(), new Armed(pattern, System.currentTimeMillis() + options.timeoutMillis()));
        plugin.core().compat().platform().sendMessage(player, lang.component(player, pattern.key("armed"), "size", pattern.size()).append(Component.text(" "))
                .append(plugin.core().message().chat().button(lang.ref("planting.off-button"), lang.ref("planting.off"),
                        "customtrees.plant", this::disarm)).append(Component.space())
                .append(plugin.core().message().chat().button(lang.ref("planting.repeat-choice"), lang.ref("planting.repeat-choice"),
                        "customtrees.plant", p -> command(p, new String[]{"plant", "repeat"}))));
    }

    void disarm(Player player) {
        armed.remove(player.getUniqueId());
        lang.send(player, "planting.disarmed");
    }

    void openMenu(Player player) {
        if (!usable(player)) { lang.send(player, "planting.disabled"); return; }
        if (!plugin.openPlantingPanel(player)) openChest(player);
    }

    PlantingStencil.Options options() { return options; }

    PlantingStencil.Pattern activePattern(Player player) {
        Armed current = selection(player);
        return current == null ? null : current.pattern();
    }

    List<PlantingStencil.Pattern> menuPatterns() {
        List<PlantingStencil.Pattern> patterns = new ArrayList<>();
        for (int size : options.sizes()) patterns.add(new PlantingStencil.Pattern(size, false));
        for (int length = 4; length <= options.maxHedgeLength(); length++) patterns.add(new PlantingStencil.Pattern(length, true));
        return List.copyOf(patterns);
    }

    /** Original chest, used when Core Panels cannot open. */
    void openChest(Player player) { openChest(player, null); }

    void openChest(Player player, Runnable back) {
        if (!usable(player)) { lang.send(player, "planting.disabled"); return; }
        List<Integer> sizes = options.sizes();
        boolean sapling = saplingUsable(player), breeding = breedUsable(player);
        int length = hedgeLength(player);
        Inventory inventory = plugin.core().gui().createInventory(plugin.owner(), null, player.getUniqueId(), sapling || breeding ? 45 : 36,
                lang.text(player, "planting.title"), new GuiCallbacks() {
                    @Override public void click(InventoryClickEvent event) {
                        event.setCancelled(true);
                        if (event.getClickedInventory() != plugin.core().compat().inventory().top(event.getView())) return;
                        int slot = event.getRawSlot();
                        Runnable action = null;
                        for (int i = 0; i < sizes.size(); i++) {
                            int size = sizes.get(i);
                            if (SIZE_SLOTS[i] == slot) action = () -> arm(player, size);
                        }
                        if (slot == 22 && options.maxHedgeLength() >= 4)
                            action = () -> arm(player, new PlantingStencil.Pattern(length, true));
                        if ((slot == 20 || slot == 24) && options.maxHedgeLength() >= 4) {
                            hedgeLength(player, hedgeLength(player) + (slot == 20 ? -1 : 1));
                            action = () -> openChest(player, back);
                        }
                        if (slot == 27) action = back;
                        if (slot == 28) action = () -> plugin.commandHub(player);
                        if (slot == OFF_SLOT) action = () -> disarm(player);
                        if (slot == MASTER_SLOT && plugin.masters() != null && plugin.masters().usable(player)) action = () -> MasterChest.open(plugin, plugin.masters(), lang, player, () -> openChest(player, back));
                        if (sapling && (slot == FORM_SLOT || slot == GROWTH_SLOT)) {
                            int step = event.isRightClick() ? -1 : 1;
                            Inventory top = event.getInventory();
                            CustomTreesPlugin.tasks(plugin).entity(player, () -> {
                                SaplingChoice choice = saplingChoice(player);
                                saplingChoice(player, slot == FORM_SLOT ? choice.nextForm(step) : choice.nextSize(step));
                                saplingTiles(player, top);
                            });
                            return;
                        }
                        if (sapling && slot == MAKE_SLOT) action = () -> makeSapling(player).send(plugin, player);
                        if (breeding && slot == BREED_SLOT) action = () -> confirmBreed(player, () -> openChest(player, back));
                        if (action == null) return;
                        Runnable chosen = action;
                        CustomTreesPlugin.tasks(plugin).entity(player, () -> { player.closeInventory(); chosen.run(); });
                    }
                });
        Armed active = selection(player);
        for (int i = 0; i < sizes.size(); i++) {
            int size = sizes.get(i);
            List<Component> lore = new ArrayList<>();
            lore.add(line(player, "planting.size-count", "count", size * size));
            lore.add(line(player, "planting.size-grows", "result", lang.plain(player, "planting.result." + size + "x" + size)));
            if (active != null && active.pattern().equals(new PlantingStencil.Pattern(size, false))) lore.add(line(player, "planting.size-active"));
            ItemStack icon = HerbariumFeature.item(plugin.core().compat().platform(), icon(size), lang.component(player, "planting.size", "size", size), lore, active != null && active.pattern().equals(new PlantingStencil.Pattern(size, false)));
            icon.setAmount(size);
            inventory.setItem(SIZE_SLOTS[i], icon);
        }
        if (options.maxHedgeLength() >= 4) {
            TreeMenus.tile(plugin, player, inventory, 22, Material.OAK_LEAVES, "qol.plant", "count", length);
            if (length > 4) TreeMenus.tile(plugin, player, inventory, 20, Material.ARROW, "planting.hedge-size", "size", length - 1);
            if (length < options.maxHedgeLength()) TreeMenus.tile(plugin, player, inventory, 24, Material.ARROW, "planting.hedge-size", "size", length + 1);
        }
        if (back != null) TreeMenus.tile(plugin, player, inventory, 27, Material.ARROW, "qol.back");
        TreeMenus.tile(plugin, player, inventory, 28, Material.COMPASS, "qol.hub");
        inventory.setItem(OFF_SLOT, HerbariumFeature.item(plugin.core().compat().platform(), Material.BARRIER, lang.component(player, "planting.off"),
                List.of(Component.text(selectionStatus(player))), false));
        if (plugin.masters() != null && plugin.masters().usable(player))
            inventory.setItem(MASTER_SLOT, HerbariumFeature.item(plugin.core().compat().platform(), Material.OAK_SAPLING, lang.component(player, "master.menu-title"),
                    List.of(line(player, "master.menu-description")), true));
        if (sapling) saplingTiles(player, inventory);
        if (breeding) inventory.setItem(BREED_SLOT, HerbariumFeature.item(plugin.core().compat().platform(), Material.FLOWERING_AZALEA,
                lang.component(player, "planting.breed"), List.of(line(player, "planting.breed-how")), false));
        player.openInventory(inventory);
    }

    void openSaplings(Player player) {
        boolean make = saplingUsable(player), breed = breedUsable(player);
        if (!make && !breed) { lang.send(player, "command.no-permission"); return; }
        var buttons = new TreeMenus.Buttons(plugin, player, "planting.sapling-tab");
        if (make) {
            var choice = saplingChoice(player);
            buttons.add(Material.OAK_LEAVES, lang.plain(player, "growth-sapling.form", "form", lang.plain(player, "growth-sapling.crown." + choice.formWord())),
                    () -> { saplingChoice(player, choice.nextForm(1)); openSaplings(player); });
            buttons.add(Material.OAK_LOG, lang.plain(player, "growth-sapling.size", "growthClass", lang.plain(player, "growth-sapling.class." + choice.sizeWord())),
                    () -> { saplingChoice(player, choice.nextSize(1)); openSaplings(player); });
            buttons.key(Material.OAK_SAPLING, "planting.sapling-make", () -> makeSapling(player).send(plugin, player));
        }
        if (breed) buttons.key(Material.FLOWERING_AZALEA, "planting.breed", () -> confirmBreed(player, () -> openSaplings(player)));
        buttons.key(Material.COMPASS, "qol.hub", () -> plugin.commandHub(player));
        buttons.open();
    }

    /** Fifth row of the chest: crown form, growth size (click cycles, right-click goes back) and "Make sapling". */
    private void saplingTiles(Player player, Inventory inventory) {
        SaplingChoice choice = saplingChoice(player);
        String language = lang.language(player);
        List<Component> cycle = List.of(line(player, "planting.choice-hint"));
        inventory.setItem(FORM_SLOT, HerbariumFeature.item(plugin.core().compat().platform(), Material.OAK_LEAVES,
                lang.component(player, "growth-sapling.form", "form", lang.plain(language, "growth-sapling.crown." + choice.formWord())), cycle, false));
        inventory.setItem(GROWTH_SLOT, HerbariumFeature.item(plugin.core().compat().platform(), Material.OAK_LOG,
                lang.component(player, "growth-sapling.size", "growthClass", lang.plain(language, "growth-sapling.class." + choice.sizeWord())), cycle, false));
        inventory.setItem(MAKE_SLOT, HerbariumFeature.item(plugin.core().compat().platform(), Material.OAK_SAPLING,
                lang.component(player, "planting.sapling-make"), List.of(line(player, "planting.sapling-how")), false));
    }

    static Material icon(int size) {
        return switch (size) {
            case 2 -> Material.BIRCH_SAPLING;
            case 3 -> Material.SPRUCE_SAPLING;
            case 5 -> Material.DARK_OAK_SAPLING;
            default -> Material.OAK_SAPLING;
        };
    }

    private Component line(Player player, String key, Object... placeholders) {
        return lang.component(player, key, placeholders).decoration(TextDecoration.ITALIC, false);
    }

    /**
     * Block break and place go through Core's stages, so Core decides when they run among all Vystorm plugins.
     * The stencil fills the rest of the square one tick after a placement that really happened and never touches
     * the event: OBSERVE, the final outcome, never a cancelled event.
     */
    void handleBlockEvents(org.bukkit.plugin.Plugin owner, Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages stages) {
        stages.handle(owner, BlockPlaceEvent.class, Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage.OBSERVE, this::placed);
    }

    /** Stage OBSERVE, registered in {@link #handleBlockEvents}. */
    public void placed(BlockPlaceEvent event) {
        if (firing || event instanceof TimberReplantEvent || !options.enabled() || event.getHand() != EquipmentSlot.HAND) return;
        Player player = event.getPlayer();
        Armed selected = selection(player);
        Block block = event.getBlock();
        Material plant = block.getType();
        if (selected == null || !selected.pattern().accepts(plant) || event.getItemInHand().getType() != plant) return;
        if (!player.hasPermission("customtrees.plant")) return;
        if (!CustomTreesPlugin.flags(plugin).allowedOrTell(TreeFlags.Key.TREE_GARDEN, player, block.getLocation())) return;
        if (plugin.worldExcluded("planting-helper", block.getWorld().getName())) return;
        if (event.getItemInHand().hasItemMeta()) { plugin.actionBar(player, "planting.tagged"); return; }
        BlockFace facing = player.getFacing();
        StructurePos origin = new StructurePos(block.getX(), block.getY(), block.getZ());
        World world = block.getWorld();
        // Next tick: the placed plant is final and the hand item already used up.
        CustomTreesPlugin.tasks(plugin).entity(player, () -> {
            if (player.isOnline() && player.getWorld().equals(world) && selection(player) == selected && usable(player) && allowed(player, selected.pattern())
                    && world.isChunkLoaded(origin.x() >> 4, origin.z() >> 4)
                    && world.getBlockAt(origin.x(), origin.y(), origin.z()).getType() == plant) {
                anchors.put(player.getUniqueId(), new Anchor(world.getUID(), origin, plant, facing, selected));
                fill(player, world, origin, plant, facing, selected.pattern());
            }
        });
    }

    private void fill(Player player, World world, StructurePos origin, Material plant, BlockFace facing, PlantingStencil.Pattern pattern) {
        if (plugin.worldExcluded("planting-helper", world.getName())) { lang.send(player, "planting.disabled"); return; }
        int size = pattern.size();
        BlockData data = plant.createBlockData();
        List<StructurePos> cells = pattern.cells(origin, facing.getModX(), facing.getModZ());
        PlantingStencil.Plan plan = PlantingStencil.plan(cells, cell -> state(world, cell, plant, data));
        if (!plan.ready()) {
            retryButton(player);
            lang.send(player, pattern.key("blocked"), "count", plan.blocked().size(), "size", size);
            for (StructurePos cell : plan.blocked()) {
                if (!world.isChunkLoaded(cell.x() >> 4, cell.z() >> 4)) continue;
                player.spawnParticle(Particle.DUST, cell.x() + .5, cell.y() + .3, cell.z() + .5, 6, .25, .2, .25, 0,
                        new Particle.DustOptions(org.bukkit.Color.RED, 1.2f));
            }
            return;
        }
        for (StructurePos cell : cells) {
            if (!CustomTreesPlugin.flags(plugin).allowedOrTell(TreeFlags.Key.TREE_GARDEN, player,
                    new org.bukkit.Location(world, cell.x(), cell.y(), cell.z()))) return;
        }
        boolean free = player.getGameMode() == GameMode.CREATIVE;
        int needed = plan.free().size();
        int available = free ? needed : count(player.getInventory(), plant);
        if (available < needed) {
            retryButton(player);
            lang.send(player, pattern.key("missing"), "missing", needed - available, "size", size);
            return;
        }
        List<BlockState> placed = new ArrayList<>();
        firing = true;
        try {
            for (StructurePos cell : plan.free()) {
                Block block = world.getBlockAt(cell.x(), cell.y(), cell.z());
                BlockState before = block.getState();
                block.setBlockData(data, false);
                placed.add(before);
                BlockPlaceEvent event = new BlockPlaceEvent(block, before, block.getRelative(BlockFace.DOWN),
                        new ItemStack(plant), player, true, EquipmentSlot.HAND);
                Bukkit.getPluginManager().callEvent(event);
                if (event.isCancelled() || !event.canBuild()) {
                    for (int i = placed.size() - 1; i >= 0; i--) placed.get(i).update(true, false);
                    lang.send(player, "planting.not-allowed");
                    return;
                }
            }
        } finally {
            firing = false;
        }
        if (!free) take(player.getInventory(), plant, needed);
        if (!pattern.hedge()) squares++;
        plants += needed;
        world.playSound(player.getLocation(), "minecraft:item.bone_meal.use", 0.8f, 1.1f);
        lang.send(player, pattern.key("done"), "size", size, "count", needed);
        anchors.remove(player.getUniqueId());
        if (!repeats(player)) armed.remove(player.getUniqueId());
    }

    private PlantingStencil.Cell state(World world, StructurePos cell, Material plant, BlockData data) {
        if (cell.y() <= world.getMinHeight() || cell.y() >= world.getMaxHeight()
                || !world.isChunkLoaded(cell.x() >> 4, cell.z() >> 4)) return PlantingStencil.Cell.BLOCKED;
        Block block = world.getBlockAt(cell.x(), cell.y(), cell.z());
        if (block.getType() == plant) return PlantingStencil.Cell.SAME;
        boolean empty = block.getType().isAir() || (plugin.core().compat().gameplay().isReplaceable(block) && !block.isLiquid());
        return empty && data.isSupported(block) ? PlantingStencil.Cell.FREE : PlantingStencil.Cell.BLOCKED;
    }

    /** Plain (untagged) items of {@code plant} in the inventory. */
    private static int count(PlayerInventory inventory, Material plant) {
        int count = 0;
        for (ItemStack item : inventory.getStorageContents()) {
            if (item != null && item.getType() == plant && !item.hasItemMeta()) count += item.getAmount();
        }
        return count;
    }

    private static void take(PlayerInventory inventory, Material plant, int amount) {
        ItemStack[] contents = inventory.getStorageContents();
        for (int slot = 0; slot < contents.length && amount > 0; slot++) {
            ItemStack item = contents[slot];
            if (item == null || item.getType() != plant || item.hasItemMeta()) continue;
            int used = Math.min(amount, item.getAmount());
            amount -= used;
            if (used == item.getAmount()) { inventory.setItem(slot, null); continue; }
            item.setAmount(item.getAmount() - used);
            inventory.setItem(slot, item);
        }
    }

    /** Arguments of {@code /customtrees plant} for tab completion. */
    List<String> sizeNames(Player player) {
        if (!usable(player)) return List.of();
        List<String> names = new ArrayList<>();
        for (var pattern : menuPatterns()) names.add(PlantingPanel.key(pattern));
        if (allowed(player, new PlantingStencil.Pattern(MasterTrees.SIZE, false))) names.add("25x25");
        return names;
    }
}
