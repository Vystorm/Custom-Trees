package at.esoren.customtrees;

import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.TreeSpecies;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.StructureGrowEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

/**
 * Fruit trees ({@code fruit-trees.*}): right-click a sapling with a fruit (apple, sweet berries, glow berries, cocoa
 * beans) and the tree that grows from it bears that fruit. Ripe fruit hangs visibly under the leaves (item displays,
 * never saved with the world) and is picked by right-clicking the tree's leaves with an empty hand. Trees and marked
 * saplings are kept in {@code fruittrees.yml}. Server thread.
 */
final class FruitTrees implements Listener {
    static final int MAX_LEAVES = 64, MAX_TREES = 5000;

    /** One fruit tree: root log, fruit, sampled leaf positions, ripe fruit and when the next one grows. */
    static final class Tree {
        final UUID world; final int x, y, z; final Material fruit; final List<Long> leaves;
        int ripe; long nextGrowth;
        final List<UUID> displays = new ArrayList<>();
        Tree(UUID world, int x, int y, int z, Material fruit, List<Long> leaves, int ripe, long nextGrowth) {
            this.world = world; this.x = x; this.y = y; this.z = z; this.fruit = fruit; this.leaves = leaves; this.ripe = ripe; this.nextGrowth = nextGrowth;
        }
    }

    record Options(boolean enabled, long growMillis, int maxFruit, Set<Material> fruits) {
        static Options read(org.bukkit.configuration.file.FileConfiguration c) {
            Set<Material> fruits = new LinkedHashSet<>();
            for (String name : c.getStringList("fruit-trees.fruits")) { Material m = Material.matchMaterial(name); if (m != null && m.isItem()) fruits.add(m); }
            if (fruits.isEmpty()) fruits.addAll(List.of(Material.APPLE, Material.SWEET_BERRIES, Material.GLOW_BERRIES, Material.COCOA_BEANS));
            return new Options(c.getBoolean("fruit-trees.enabled", true), Math.clamp(c.getInt("fruit-trees.grow-minutes", 15), 1, 1440) * 60_000L,
                    Math.clamp(c.getInt("fruit-trees.max-fruit", 6), 1, 16), fruits);
        }
    }

    private final CustomTreesPlugin plugin;
    private final Path file;
    // Written from block events of several regions (Folia) and from the timer: concurrent collections.
    private final Map<UUID, Map<Long, Material>> markedWorlds = new java.util.concurrent.ConcurrentHashMap<>();
    private final List<Tree> trees = new java.util.concurrent.CopyOnWriteArrayList<>();
    /** Trees handed to their region's thread by the timer and not done yet (Folia). */
    private final Set<Tree> inFlight = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private record OrchardBlock(UUID world, long position) {}
    private final Map<OrchardBlock, Tree> byLeaf = new java.util.concurrent.ConcurrentHashMap<>();
    private Options options;
    private List<String> worlds;
    private BukkitTask task;
    private boolean healthy = true;

    FruitTrees(CustomTreesPlugin plugin) {
        this.plugin = plugin;
        this.file = plugin.getDataFolder().toPath().resolve("fruittrees.yml");
        this.options = Options.read(plugin.getConfig());
        worlds = WorldScope.worlds(plugin.getConfig(), "fruit-trees");
        load();
    }

    void start() {
        task = CustomTreesPlugin.tasks(plugin).timer(100L, 200L, () -> {
            tick();
            if (dirty) persist(false);
        });
    }

    void stop() {
        if (task != null) task.cancel();
        // Folia: the displays are not saved with the chunk (not persistent), and the regions no longer tick here.
        if (CustomTreesPlugin.folia()) for (Tree t : trees) t.displays.clear();
        else for (Tree t : trees) removeDisplays(t);
        persist(true);
    }

    void apply(org.bukkit.configuration.file.FileConfiguration config) {
        options = Options.read(config);
        worlds = WorldScope.worlds(config, "fruit-trees");
        for (Tree tree : trees) {
            World world = Bukkit.getWorld(tree.world);
            if (!options.enabled() || world != null && !WorldScope.allows(worlds, world.getName())) {
                if (world == null) removeDisplays(tree);
                else CustomTreesPlugin.at(plugin, new Location(world, tree.x, tree.y, tree.z), () -> removeDisplays(tree));
            }
        }
    }

    boolean healthy() { return healthy; }

    String status() { return "fruit-trees: enabled=" + options.enabled() + ", trees=" + trees.size() + ", marked-saplings=" + markedWorlds.values().stream().mapToInt(Map::size).sum(); }

    static long key(int x, int y, int z) { return TimberScanner.pack(x, y, z); }

    private Map<Long, Material> marks(UUID world) { return markedWorlds.computeIfAbsent(world, w -> new java.util.concurrent.ConcurrentHashMap<>()); }

    boolean marked(Block block) {
        var marks = markedWorlds.get(block.getWorld().getUID());
        return marks != null && marks.containsKey(key(block.getX(), block.getY(), block.getZ()));
    }

    // ---- marking a sapling ----

    /**
     * Marking a sapling and picking fruit go through Core's stages: ACT, the feature consumes the click. Both also
     * receive cancelled events, as before, and decide by their own checks.
     */
    void handleInteract(org.bukkit.plugin.Plugin owner, Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages stages) {
        stages.handle(owner, PlayerInteractEvent.class, Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage.ACT, true, this::mark);
        stages.handle(owner, PlayerInteractEvent.class, Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage.ACT, true, this::harvest);
    }
    /* Stage ACT, registered in handleInteract */
    public void mark(PlayerInteractEvent event) {
        if (!options.enabled() || !healthy || event.useInteractedBlock() == org.bukkit.event.Event.Result.DENY
                || event.useItemInHand() == org.bukkit.event.Event.Result.DENY || event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND || event.getClickedBlock() == null) return;
        Block block = event.getClickedBlock();
        if (!WorldScope.allows(worlds, block.getWorld().getName())) return;
        if (!Tag.SAPLINGS.isTagged(block.getType())) return;
        ItemStack hand = event.getPlayer().getInventory().getItemInMainHand();
        if (hand == null || !options.fruits().contains(hand.getType())) return;
        Player player = event.getPlayer();
        if (!player.hasPermission("customtrees.fruit")) return;
        if (!CustomTreesPlugin.flags(plugin).allowedOrTell(TreeFlags.Key.FRUIT_TREES, player, block.getLocation())) return;
        event.setCancelled(true);
        Map<Long, Material> marks = marks(block.getWorld().getUID());
        long k = key(block.getX(), block.getY(), block.getZ());
        Material fruit = hand.getType();
        if (!marks.containsKey(k) && trees.size() + markedWorlds.values().stream().mapToInt(Map::size).sum() >= MAX_TREES) {
            plugin.actionBar(player, "fruit.capacity");
            return;
        }
        if (fruit.equals(marks.get(k))) { plugin.actionBar(player, "fruit.already"); return; }
        if (player.getGameMode() != GameMode.CREATIVE) hand.setAmount(hand.getAmount() - 1);
        marks.put(k, fruit);
        block.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, block.getLocation().add(0.5, 0.6, 0.5), 8, 0.3, 0.3, 0.3, 0);
        plugin.actionBar(player, "fruit.marked");
        save();
    }

    private Set<Long> plantedMarks(StructureGrowEvent event, Map<Long, Material> marks) {
        Set<Long> used = new HashSet<>();
        for (BlockState state : event.getBlocks()) {
            if (!state.getWorld().equals(event.getWorld()) || !state.getWorld().isChunkLoaded(state.getX() >> 4, state.getZ() >> 4)) continue;
            long position = key(state.getX(), state.getY(), state.getZ());
            if (marks.containsKey(position) && Tag.SAPLINGS.isTagged(state.getBlock().getType())
                    && !Tag.SAPLINGS.isTagged(state.getType())) used.add(position);
        }
        return used;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void validateFruit(StructureGrowEvent event) {
        if (!options.enabled() || !WorldScope.allows(worlds, event.getWorld().getName())) return;
        if (plugin.masters() != null && plugin.masters().ownsEvent()) return;
        var marks = markedWorlds.get(event.getWorld().getUID());
        if (marks == null || marks.isEmpty()) return;
        var used = plantedMarks(event, marks);
        if (used.isEmpty()) return;
        boolean conflict = used.stream().map(marks::get).distinct().limit(2).count() > 1;
        if (conflict || trees.size() >= MAX_TREES) {
            event.setCancelled(true);
            plugin.actionBar(event.getPlayer(), conflict ? "fruit.conflict" : "fruit.capacity");
        }
    }

    private static final NamespacedKey FRUIT_ITEM = new NamespacedKey("customtrees", "orchard_fruit");
    private final Map<Location, Material> harvestedMarks = new java.util.concurrent.ConcurrentHashMap<>();

    private Material itemFruit(ItemStack stack) {
        if (!stack.hasItemMeta()) return null;
        String id = stack.getItemMeta().getPersistentDataContainer().get(FRUIT_ITEM, org.bukkit.persistence.PersistentDataType.STRING);
        return id == null ? null : Material.matchMaterial(id);
    }

    void handleBlocks(org.bukkit.plugin.Plugin owner, Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages stages) {
        var observe = Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage.OBSERVE;
        var adjust = Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage.ADJUST;
        stages.handle(owner, org.bukkit.event.block.BlockPlaceEvent.class, adjust, event -> {
            if (itemFruit(event.getItemInHand()) == null) return;
            if (!healthy || !options.enabled() || !WorldScope.allows(worlds, event.getBlock().getWorld().getName()) || trees.size() + markedWorlds.values().stream().mapToInt(Map::size).sum() >= MAX_TREES
                    || !event.getPlayer().hasPermission("customtrees.fruit")
                    || !CustomTreesPlugin.flags(plugin).allowed(TreeFlags.Key.FRUIT_TREES, event.getBlock().getLocation())) {
                event.setCancelled(true);
            }
        });
        stages.handle(owner, org.bukkit.event.block.BlockPlaceEvent.class, observe, event -> {
            Block block = event.getBlock();
            Material fruit = itemFruit(event.getItemInHand());
            var marks = markedWorlds.get(block.getWorld().getUID());
            long pos = key(block.getX(), block.getY(), block.getZ());
            if (marks != null && marks.remove(pos) != null) save();
            if (fruit != null && Tag.SAPLINGS.isTagged(block.getType())) {
                marks(block.getWorld().getUID()).put(pos, fruit);
                save();
            }
        });
        stages.handle(owner, org.bukkit.event.block.BlockBreakEvent.class, observe, event -> {
            Block block = event.getBlock();
            var marks = markedWorlds.get(block.getWorld().getUID());
            if (marks == null) return;
            Material fruit = marks.remove(key(block.getX(), block.getY(), block.getZ()));
            if (fruit == null) return;
            save();
            if (!event.isDropItems() || event.getPlayer().getGameMode() == GameMode.CREATIVE) return;
            var at = block.getLocation();
            harvestedMarks.put(at, fruit);
            CustomTreesPlugin.tasks(plugin).region(at, () -> harvestedMarks.remove(at, fruit));
        });
        stages.handle(owner, org.bukkit.event.block.BlockDropItemEvent.class, adjust, event -> {
            Material fruit = harvestedMarks.remove(event.getBlock().getLocation());
            if (fruit == null) return;
            for (var drop : event.getItems()) {
                var item = drop.getItemStack();
                if (item.getType() != event.getBlockState().getType() || item.getAmount() != 1) continue;
                var meta = item.getItemMeta();
                meta.getPersistentDataContainer().set(FRUIT_ITEM, org.bukkit.persistence.PersistentDataType.STRING, fruit.name());
                item.setItemMeta(meta);
                drop.setItemStack(item);
                break;
            }
        });
    }

    // ---- growing ----

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void grow(StructureGrowEvent event) {
        if (plugin.masters() != null && plugin.masters().ownsEvent()
                || plugin.worldTrees() != null && plugin.worldTrees().ownsEvent()) return;
        Runnable commit = afterGrowth(event);
        if (commit != null) CustomTreesPlugin.tasks(plugin).region(event.getLocation(), () -> {
            if (!event.isCancelled()) commit.run();
        });
    }

    /** Snapshot the paid marks while the original saplings are still present. */
    Runnable afterGrowth(StructureGrowEvent event) {
        World world = event.getWorld();
        if (!healthy || !options.enabled() || !WorldScope.allows(worlds, world.getName())) return null;
        Map<Long, Material> marks = markedWorlds.get(world.getUID());
        if (marks == null || marks.isEmpty()) return null;
        Map<Long, Material> used = new HashMap<>();
        for (long pos : plantedMarks(event, marks)) used.put(pos, marks.get(pos));
        if (used.isEmpty()) return null;

        Location at = event.getLocation();
        List<Long> leaves = new ArrayList<>();
        BlockState root = null;
        for (BlockState state : event.getBlocks()) {
            if (!world.equals(state.getWorld())) continue;
            if (state.getType().name().endsWith("LEAVES")) leaves.add(key(state.getX(), state.getY(), state.getZ()));
            if (state.getY() == at.getBlockY() && TreeSpecies.isLog(state.getType())
                    && (root == null || state.getX() == at.getBlockX() && state.getZ() == at.getBlockZ())) root = state;
        }
        Collections.shuffle(leaves);
        List<Long> sample = List.copyOf(leaves.subList(0, Math.min(MAX_LEAVES, leaves.size())));
        Location trunk = root == null ? null : root.getLocation();
        return () -> {
            Map<Long, Material> consumed = new HashMap<>();
            used.forEach((pos, fruit) -> {
                int x = TimberScanner.x(pos), z = TimberScanner.z(pos);
                if (world.isChunkLoaded(x >> 4, z >> 4) && !Tag.SAPLINGS.isTagged(world.getBlockAt(x, TimberScanner.y(pos), z).getType())
                        && marks.remove(pos, fruit)) consumed.put(pos, fruit);
            });
            if (consumed.isEmpty()) return;
            if (trunk == null || !world.isChunkLoaded(trunk.getBlockX() >> 4, trunk.getBlockZ() >> 4)
                    || !TreeSpecies.isLog(trunk.getBlock().getType()) || sample.isEmpty() || trees.size() >= MAX_TREES
                    || consumed.values().stream().distinct().count() > 1) {
                consumed.forEach((pos, fruit) -> world.dropItemNaturally(new Location(world,
                        TimberScanner.x(pos) + .5, TimberScanner.y(pos), TimberScanner.z(pos) + .5), new ItemStack(fruit)));
            } else {
                Tree tree = new Tree(world.getUID(), trunk.getBlockX(), trunk.getBlockY(), trunk.getBlockZ(),
                        consumed.values().iterator().next(), sample, 0, System.currentTimeMillis() + options.growMillis());
                trees.add(tree);
                index(tree);
            }
            save();
        };
    }

    /** Master trees have no orchard crown. Return each mark when placement actually replaces its sapling. */
    void returnMark(Block block) {
        var marks = markedWorlds.get(block.getWorld().getUID());
        if (marks == null) return;
        Material fruit = marks.remove(key(block.getX(), block.getY(), block.getZ()));
        if (fruit != null) {
            save();
            block.getWorld().dropItemNaturally(block.getLocation(), new ItemStack(fruit));
        }
    }

    private void index(Tree tree) {
        byLeaf.put(new OrchardBlock(tree.world, key(tree.x, tree.y, tree.z)), tree);
        for (long leaf : tree.leaves) byLeaf.put(new OrchardBlock(tree.world, leaf), tree);
    }

    private Tree treeAt(UUID world, long position) { return byLeaf.get(new OrchardBlock(world, position)); }

    // ---- ripening and display ----

    private void tick() {
        if (!options.enabled() || trees.isEmpty()) return;
        long now = System.currentTimeMillis();
        boolean folia = CustomTreesPlugin.folia();
        for (Tree t : trees) {
            World world = Bukkit.getWorld(t.world);
            if (world == null || !world.isChunkLoaded(t.x >> 4, t.z >> 4)) {
                // Folia: the displays went with the chunk (not persistent); nobody may touch that chunk from here.
                if (folia) t.displays.clear();
                else removeDisplays(t);
                continue;
            }
            if (!WorldScope.allows(worlds, world.getName())) continue;
            if (!inFlight.add(t)) continue;
            // The tree's blocks and displays belong to its region: ripen there (Paper: at once on the main thread).
            try { CustomTreesPlugin.at(plugin, new Location(world, t.x, t.y, t.z), () -> { try { ripenTree(world, t, now); } finally { inFlight.remove(t); } }); }
            catch (RuntimeException closed) { inFlight.remove(t); return; }
        }
    }

    private void ripenTree(World world, Tree t, long now) {
        if (!trees.contains(t)) return;
        Block root = world.getBlockAt(t.x, t.y, t.z);
        if (!root.getType().name().endsWith("_LOG") && !root.getType().name().endsWith("_WOOD") && !root.getType().name().endsWith("_STEM")) {
            removeDisplays(t);
            byLeaf.remove(new OrchardBlock(t.world, key(t.x, t.y, t.z)), t);
            for (long l : t.leaves) byLeaf.remove(new OrchardBlock(t.world, l), t);
            trees.remove(t);
            save();
            return;
        }
        int grown = ripen(t.ripe, t.nextGrowth, now, options.growMillis(), options.maxFruit());
        if (grown != t.ripe) {
            t.nextGrowth += Math.max(0, grown - t.ripe) * options.growMillis();
            t.ripe = grown;
            save();
        }
        showDisplays(world, t);
    }

    /** Counts all elapsed ripening intervals up to the configured cap. */
    static int ripen(int ripe, long nextGrowth, long now, long growMillis, int max) {
        if (ripe >= max || now < nextGrowth) return Math.min(ripe, max);
        return ripe + 1 + (int) Math.min(max - ripe - 1L, (now - nextGrowth) / growMillis);
    }

    private void showDisplays(World world, Tree t) {
        t.displays.removeIf(id -> { Entity e = Bukkit.getEntity(id); return e == null || !e.isValid(); });
        while (t.displays.size() > t.ripe) { Entity e = Bukkit.getEntity(t.displays.removeLast()); if (e != null) e.remove(); }
        int i = t.displays.size();
        while (t.displays.size() < t.ripe && i < t.leaves.size()) {
            long leaf = t.leaves.get(i++);
            if (!world.isChunkLoaded(TimberScanner.x(leaf) >> 4, TimberScanner.z(leaf) >> 4)) continue;
            Block block = world.getBlockAt(TimberScanner.x(leaf), TimberScanner.y(leaf), TimberScanner.z(leaf));
            if (!block.getType().name().endsWith("LEAVES") || !block.getRelative(0, -1, 0).getType().isAir()) continue;
            try {
                ItemDisplay display = world.spawn(block.getLocation().add(0.5, -0.25, 0.5), ItemDisplay.class, d -> {
                    d.setPersistent(false);
                    d.setItemStack(new ItemStack(t.fruit));
                    d.setBillboard(org.bukkit.entity.Display.Billboard.CENTER);
                });
                t.displays.add(display.getUniqueId());
            } catch (RuntimeException | LinkageError unsupported) { return; }
        }
    }

    private void removeDisplays(Tree t) {
        for (UUID id : t.displays) { Entity e = Bukkit.getEntity(id); if (e != null) e.remove(); }
        t.displays.clear();
    }

    // ---- harvesting ----

    /* Stage ACT, registered in handleInteract */
    public void harvest(PlayerInteractEvent event) {
        if (!options.enabled() || !healthy || event.useInteractedBlock() == org.bukkit.event.Event.Result.DENY
                || event.useItemInHand() == org.bukkit.event.Event.Result.DENY || event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND || event.getClickedBlock() == null) return;
        Block block = event.getClickedBlock();
        if (!WorldScope.allows(worlds, block.getWorld().getName())) return;
        String type = block.getType().name();
        if (!type.endsWith("LEAVES") && !type.endsWith("_LOG") && !type.endsWith("_WOOD") && !type.endsWith("_STEM")) return;
        Player player = event.getPlayer();
        ItemStack hand = player.getInventory().getItemInMainHand();
        if (hand != null && !hand.getType().isAir()) return;
        Tree t = treeAt(block.getWorld().getUID(), key(block.getX(), block.getY(), block.getZ()));
        if (t == null) return;
        if (!CustomTreesPlugin.flags(plugin).allowedOrTell(TreeFlags.Key.FRUIT_TREES, player, block.getLocation())) return;
        event.setCancelled(true);
        long now = System.currentTimeMillis();
        int amount = ripen(t.ripe, t.nextGrowth, now, options.growMillis(), options.maxFruit());
        if (amount <= 0) {
            plugin.actionBar(player, "fruit.unripe", "seconds", Math.max(0, t.nextGrowth - now + 999) / 1000);
            return;
        }
        t.ripe = 0;
        t.nextGrowth = now + options.growMillis();
        removeDisplays(t);
        for (ItemStack rest : player.getInventory().addItem(new ItemStack(t.fruit, amount)).values())
            player.getWorld().dropItemNaturally(player.getLocation(), rest);
        player.playSound(player.getLocation(), "minecraft:block.sweet_berry_bush.pick_berries", 0.8f, 1.1f);
        plugin.actionBar(player, "fruit.harvested", "amount", amount);
        if (Vystorm.vystorm_core.CoreApi.has("gather-event")) GatherLink.picked(plugin, player, t.fruit, amount);
        save();
    }

    // ---- storage ----

    private void load() {
        if (Files.notExists(file)) return;
        YamlConfiguration yaml = CustomTreesPlugin.loadData(plugin.core().data().yaml(), file, java.util.logging.Logger.getLogger("CustomTrees"));
        if (yaml == null) { healthy = false; return; }
        for (Map<?, ?> m : yaml.getMapList("trees")) {
            try {
                Material fruit = Material.matchMaterial(String.valueOf(m.get("fruit")));
                List<Long> leaves = new ArrayList<>();
                if (m.get("leaves") instanceof List<?> list) for (Object o : list) leaves.add(Long.parseLong(String.valueOf(o)));
                if (fruit == null || leaves.isEmpty()) continue;
                Tree t = new Tree(UUID.fromString(String.valueOf(m.get("world"))), num(m, "x"), num(m, "y"), num(m, "z"), fruit, List.copyOf(leaves),
                        num(m, "ripe"), Long.parseLong(String.valueOf(m.get("next"))));
                trees.add(t);
                index(t);
            } catch (RuntimeException skipped) { plugin.debug().mid("[CustomTrees/Fruit] Skipped a broken fruit tree: " + skipped); }
        }
        for (Map<?, ?> m : yaml.getMapList("marked")) {
            try {
                Material fruit = Material.matchMaterial(String.valueOf(m.get("fruit")));
                if (fruit != null) marks(UUID.fromString(String.valueOf(m.get("world")))).put(Long.parseLong(String.valueOf(m.get("at"))), fruit);
            } catch (RuntimeException skipped) { /* broken mark */ }
        }
    }

    private static int num(Map<?, ?> m, String k) { return Integer.parseInt(String.valueOf(m.get(k))); }

    private record SavedTree(UUID world, int x, int y, int z, Material fruit, List<Long> leaves, int ripe, long nextGrowth) {}

    private static YamlConfiguration snapshot(List<SavedTree> trees, Map<UUID, Map<Long, Material>> markedWorlds) {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.options().setHeader(List.of("Fruit trees and marked saplings (fruit-trees in config.yml). Written by CustomTrees."));
        List<Map<String, Object>> records = new ArrayList<>();
        for (SavedTree t : trees) {
            records.add(Map.of("world", t.world.toString(), "x", t.x, "y", t.y, "z", t.z,
                    "fruit", t.fruit.name(), "ripe", t.ripe, "next", t.nextGrowth,
                    "leaves", t.leaves.stream().map(String::valueOf).toList()));
        }
        yaml.set("trees", records);
        List<Map<String, Object>> marks = new ArrayList<>();
        markedWorlds.forEach((world, positions) -> positions.forEach((pos, fruit) ->
                marks.add(Map.of("world", world.toString(), "at", String.valueOf(pos), "fruit", fruit.name()))));
        yaml.set("marked", marks);
        return yaml;
    }

    private volatile boolean dirty;
    private long revision;
    private long written;
    private final Object writeLock = new Object();

    private void save() { dirty = true; }

    private void persist(boolean synchronous) {
        if (!healthy) return;
        dirty = false;
        long number = ++revision;
        List<SavedTree> copy = trees.stream().map(t -> new SavedTree(t.world, t.x, t.y, t.z, t.fruit, t.leaves, t.ripe, t.nextGrowth)).toList();
        Map<UUID, Map<Long, Material>> marked = new HashMap<>();
        markedWorlds.forEach((world, marks) -> marked.put(world, Map.copyOf(marks)));
        Runnable write = () -> {
            synchronized (writeLock) {
                if (number <= written) return;
                try {
                    Files.createDirectories(file.getParent());
                    plugin.core().data().files().write(file, snapshot(copy, marked));
                    written = number;
                } catch (IOException | RuntimeException failure) {
                    plugin.debug().high("[CustomTrees/Fruit] fruittrees.yml not saved: " + failure);
                    if (!synchronous && plugin.isEnabled()) CustomTreesPlugin.tasks(plugin).now(this::save);
                }
            }
        };
        if (synchronous) write.run();
        else CustomTreesPlugin.tasks(plugin).async(write);
    }
}
