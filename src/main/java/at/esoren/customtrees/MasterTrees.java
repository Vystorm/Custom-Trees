package at.esoren.customtrees;

import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructurePos;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.region.Region;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.TreeType;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.StructureGrowEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.scheduler.BukkitTask;

/**
 * Master trees (1.53.0): a 25x25 square of one plant grows a tree from the planted ground to the build height. Only
 * players with {@value #PERMISSION} may plant one (operators by default; a set permission decides for operators too);
 * for everybody else the feature does not exist: no menu, no message, the square behaves as before.
 *
 * <p>Flow: an admin right-clicks a complete square with bone meal (or picks it in the planting menu); the menu shows the
 * species, the rune choices and a preview line; "Grow" plans the tree asynchronously (deterministic from the world seed
 * and the square's position), checks the crown rule, the limits, the world border and Core's protected regions over
 * the whole footprint, then places it chunk by chunk with a block, leaf and time budget per tick. One growth or removal
 * runs at a time. Progress is saved every few seconds and on shutdown, and an interrupted growth resumes on the next
 * start. {@code /customtrees master remove} takes a tree down again and restores what it replaced.
 */
final class MasterTrees {
    static final String PERMISSION = "customtrees.master";
    static final int SIZE = 25, HALF = 12;

    enum Facing { PLAYER, NORTH, EAST, SOUTH, WEST;
        String id() { return name().toLowerCase(Locale.ROOT); }
        static Facing of(String id) { for (Facing f : values()) if (f.id().equalsIgnoreCase(id)) return f; return null; }
    }

    /** The planting choices of one admin; {@code runes} null = the species' default rune, {@code rings} null = automatic. */
    record Choices(List<String> runes, Boolean rings, MasterRunes.RingStyle ringStyle, boolean veins, Facing facing) {
        static final Choices DEFAULT = new Choices(null, null, MasterRunes.RingStyle.ROUGH, false, Facing.PLAYER);
        List<String> effectiveRunes(MasterRecipe r) { return runes == null ? List.of(r == null ? "othala" : r.rune()) : runes; }
        boolean effectiveRings(MasterRecipe r) { return rings != null ? rings : effectiveRunes(r).size() > 1; }
        Choices withRunes(List<String> v) { return new Choices(v, rings, ringStyle, veins, facing); }
        Choices withRings(Boolean v) { return new Choices(runes, v, ringStyle, veins, facing); }
        Choices withStyle(MasterRunes.RingStyle v) { return new Choices(runes, rings, v, veins, facing); }
        Choices withVeins(boolean v) { return new Choices(runes, rings, ringStyle, v, facing); }
        Choices withFacing(Facing v) { return new Choices(runes, rings, ringStyle, veins, v); }

        /** Click on a rune in the picker: adds it (up to four), clicks again remove it. */
        Choices toggle(String rune, MasterRecipe r) {
            List<String> list = new ArrayList<>(effectiveRunes(r));
            if (list.contains(rune)) { if (list.size() > 1) list.remove(rune); }
            else if (list.size() < 4) list.add(rune);
            return withRunes(List.copyOf(list));
        }
    }

    /** A complete square: min corner, plant and the master it grows. */
    record Formation(World world, StructurePos origin, Material plant, MasterRecipe recipe) {
        int cx() { return origin.x() + HALF; }
        int cz() { return origin.z() + HALF; }
    }

    private final CustomTreesPlugin plugin;
    private final Lang lang;
    private final MasterRegistry registry;
    private volatile MasterSettings settings = MasterSettings.DEFAULTS;
    private volatile MasterRecipes recipes = MasterRecipes.EMPTY;
    private final Map<UUID, Choices> choices = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, Formation> pending = new java.util.concurrent.ConcurrentHashMap<>();
    record Removal(String id, UUID world, long asked) {
        boolean matches(String target, UUID dimension, long now) {
            return id.equals(target) && world.equals(dimension) && now - asked <= 30_000;
        }
    }

    private final Map<UUID, Removal> removeConfirm = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.ConcurrentLinkedDeque<MasterRegistry.Entry> resumeQueue = new java.util.concurrent.ConcurrentLinkedDeque<>();
    // One job at a time; on Folia it runs on the region of its current chunk, commands come from players' threads.
    private volatile Job job;
    private volatile boolean planning;
    private CoreProtectBridge coreProtect;
    /** Facts of the last finished job, for /customtrees master status and the proof runs. */
    private String lastReport = "";

    MasterTrees(CustomTreesPlugin plugin, Lang lang) {
        this.plugin = plugin;
        this.lang = lang;
        this.registry = new MasterRegistry(plugin.getDataFolder(), plugin.getLogger()::warning);
    }

    // ------------------------------------------------------------------ settings and life cycle
    void apply(MasterSettings s) { settings = s; }
    void recipes(MasterRecipes r) { recipes = r; }
    MasterRecipes recipes() { return recipes; }
    MasterSettings settings() { return settings; }
    MasterRegistry registry() { return registry; }
    String lastReport() { return lastReport; }
    boolean busy() { return job != null || planning; }

    /** Whether this player may see and use master trees (switch on and the permission). */
    boolean usable(Player player) { return settings.enabled() && player != null && player.hasPermission(PERMISSION); }
    boolean usable(CommandSender sender) { return settings.enabled() && sender.hasPermission(PERMISSION); }

    void start() {
        coreProtect = new CoreProtectBridge(plugin);
        registry.load();
        if (plugin.fireRegions() != null) for (MasterRegistry.Entry e : registry.all()) plugin.fireRegions().master(e);
        List<MasterRegistry.Entry> interrupted = registry.growing();
        CustomTreesPlugin.tasks(plugin).later(40, () -> {
            resumeQueue.addAll(interrupted);
            nextResume();
        });
    }

    void stop() {
        if (job != null) job.pause();
        registry.closeFiles();
    }

    void forget(UUID player) { pending.remove(player); removeConfirm.remove(player); }

    void setPending(Player p, Formation f) { pending.put(p.getUniqueId(), f); }

    Choices choices(Player p) { return choices.getOrDefault(p.getUniqueId(), Choices.DEFAULT); }
    void choices(Player p, Choices c) { choices.put(p.getUniqueId(), c); }
    Formation pending(Player p) {
        Formation f = pending.get(p.getUniqueId());
        if (f != null && (!f.world().equals(p.getWorld()) || !complete(f))) { pending.remove(p.getUniqueId()); return null; }
        return f;
    }

    // ------------------------------------------------------------------ squares
    /** A complete 25x25 square of one master plant containing {@code member}, or null. Reads at most 49 x 49 blocks. */
    Formation find(Block member) {
        MasterRecipe recipe = recipes.forPlant(member.getType());
        if (recipe == null) return null;
        World world = member.getWorld();
        int w = 2 * SIZE - 1, y = member.getY(), x0 = member.getX() - (SIZE - 1), z0 = member.getZ() - (SIZE - 1);
        int[][] sum = new int[w + 1][w + 1];
        for (int i = 0; i < w; i++) for (int j = 0; j < w; j++) {
            int x = x0 + i, z = z0 + j;
            boolean ok = world.isChunkLoaded(x >> 4, z >> 4) && recipe.plant(world.getBlockAt(x, y, z).getType());
            sum[i + 1][j + 1] = (ok ? 1 : 0) + sum[i][j + 1] + sum[i + 1][j] - sum[i][j];
        }
        for (int i = 0; i < SIZE; i++) for (int j = 0; j < SIZE; j++) {
            int cells = sum[i + SIZE][j + SIZE] - sum[i][j + SIZE] - sum[i + SIZE][j] + sum[i][j];
            if (cells == SIZE * SIZE) return new Formation(world, new StructurePos(x0 + i, y, z0 + j), member.getType(), recipe);
        }
        return null;
    }

    /** Looks for a square under or right around the player. */
    Formation findNear(Player p) {
        Block feet = p.getLocation().getBlock();
        for (int dy = 0; dy >= -1; dy--) for (int r = 0; r <= 3; r++) for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++) {
            if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
            Block b = feet.getRelative(dx, dy, dz);
            if (recipes.forPlant(b.getType()) == null) continue;
            Formation f = find(b);
            if (f != null) return f;
        }
        Block target = p.getTargetBlockExact(8);
        return target == null ? null : find(target);
    }

    boolean complete(Formation f) {
        for (int i = 0; i < SIZE; i++) for (int j = 0; j < SIZE; j++) {
            int x = f.origin().x() + i, z = f.origin().z() + j;
            if (!f.world().isChunkLoaded(x >> 4, z >> 4) || !f.recipe().plant(f.world().getBlockAt(x, f.origin().y(), z).getType())) return false;
        }
        return true;
    }

    private static final Set<Material> SOILS = EnumSet.of(Material.GRASS_BLOCK, Material.DIRT, Material.COARSE_DIRT, Material.PODZOL,
            Material.ROOTED_DIRT, Material.MYCELIUM, Material.MOSS_BLOCK, Material.MUD, Material.MUDDY_MANGROVE_ROOTS, Material.CLAY,
            Material.FARMLAND, Material.DIRT_PATH);

    boolean soil(Formation f) {
        boolean fungus = f.plant() == Material.CRIMSON_FUNGUS || f.plant() == Material.WARPED_FUNGUS;
        Material pale = PaperCompat.material("PALE_MOSS_BLOCK");
        for (int i = 0; i < SIZE; i++) for (int j = 0; j < SIZE; j++) {
            Material s = f.world().getBlockAt(f.origin().x() + i, f.origin().y() - 1, f.origin().z() + j).getType();
            boolean ok = fungus ? s == Material.CRIMSON_NYLIUM || s == Material.WARPED_NYLIUM
                    : SOILS.contains(s) || s == pale || GeneratedTreeScanner.SOILS.contains(s);
            if (!ok) return false;
        }
        return true;
    }

    /** Rune face angle (radians, x = cos, z = sin): towards the player or a compass face. */
    static double faceAngle(Facing facing, BlockFace looking) {
        return switch (facing) {
            case NORTH -> Math.PI * 1.5;
            case EAST -> 0;
            case SOUTH -> Math.PI / 2;
            case WEST -> Math.PI;
            case PLAYER -> switch (looking) {   // the rune looks back at the player
                case NORTH -> Math.PI / 2;
                case SOUTH -> Math.PI * 1.5;
                case EAST -> Math.PI;
                default -> 0;
            };
        };
    }

    static String faceName(double angle) {
        int k = Math.floorMod((int) Math.round(angle / (Math.PI / 2)), 4);
        return new String[]{"east", "south", "west", "north"}[k];
    }

    // ------------------------------------------------------------------ bone meal on a square
    /** An admin's bone meal on a complete square opens the master menu for it; everyone else keeps the old behaviour. */
    boolean interact(PlayerInteractEvent event) {
        Block block = event.getClickedBlock();
        if (block == null || event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND) return false;
        Player player = event.getPlayer();
        if (!usable(player) || event.getItem() == null || event.getItem().getType() != Material.BONE_MEAL) return false;
        if (plugin.worldExcluded("master-trees", block.getWorld().getName()) || recipes.forPlant(block.getType()) == null) return false;
        Formation f = find(block);
        if (f == null) return false;
        if (!CustomTreesPlugin.flags(plugin).allowed(TreeFlags.Key.TREE_GROWTH, block.getLocation())) return true;
        event.setCancelled(true); event.setUseItemInHand(Event.Result.DENY); event.setUseInteractedBlock(Event.Result.DENY);
        pending.put(player.getUniqueId(), f);
        lang.send(player, "master.square-found", "species", speciesName(player, f.recipe().key()), "x", f.cx(), "y", f.origin().y(), "z", f.cz());
        CustomTreesPlugin.tasks(plugin).entity(player, () -> openMenu(player));
        return true;
    }

    void openMenu(Player player) {
        if (!usable(player)) return;
        if (!plugin.openMasterPanel(player)) openChest(player);
    }

    String speciesName(CommandSender s, String key) { return lang.plain(s instanceof Player p ? lang.language(p) : lang.language(null), "master.species." + key); }

    /** The preview line: species, runes, rings, veins, faces, estimated blocks and time. */
    String preview(Player p, Formation f, Choices c) {
        String language = lang.language(p);
        MasterRecipe r = f == null ? null : f.recipe();
        List<String> names = new ArrayList<>();
        for (String rune : c.effectiveRunes(r)) names.add(lang.plain(language, "master.rune." + rune + ".name"));
        double angle = faceAngle(c.facing(), p.getFacing());
        int estimate = r == null ? 0 : estimate(r.key());
        int seconds = estimate == 0 ? 0 : Math.max(1, estimate / Math.max(1, settings.blocksPerTick()) / 20);
        return lang.plain(language, "master.preview", "species", r == null ? lang.plain(language, "master.no-square-short") : speciesName(p, r.key()),
                "runes", String.join(", ", names),
                "rings", c.effectiveRings(r) ? lang.plain(language, "master.ring-style." + c.ringStyle().id()) : lang.plain(language, "master.state-off"),
                "veins", lang.plain(language, c.veins() ? "master.state-on" : "master.state-off"),
                "face", lang.plain(language, "master.face." + faceName(angle)),
                "blocks", String.format(Locale.ROOT, "%,d", estimate), "seconds", seconds);
    }

    /** Rough block count of a master at full height (the last planned count of that species on this server, else the shipped figure). */
    private final Map<String, Integer> lastCounts = new java.util.concurrent.ConcurrentHashMap<>();
    int estimate(String key) {
        Integer known = lastCounts.get(key);
        if (known != null) return known;
        return switch (key) {
            case "oak" -> 460_000; case "dark_oak" -> 580_000; case "cherry" -> 460_000; case "jungle" -> 270_000; case "mangrove" -> 260_000;
            case "brown_mushroom" -> 200_000; case "acacia", "azalea" -> 190_000; case "red_mushroom", "warped_fungus", "spruce" -> 155_000;
            case "pale_oak", "crimson_fungus" -> 120_000; default -> 90_000;
        };
    }

    // ------------------------------------------------------------------ growing
    /** "Grow" in the menu: the player's pending square with their choices. */
    String grow(Player player) {
        if (!usable(player)) return lang.plain(player, "command.no-permission");
        Formation f = pending(player);
        if (f == null) f = findNear(player);
        if (f == null) return lang.plain(player, "master.no-square");
        return start(player, f, choices(player), faceAngle(choices(player).facing(), player.getFacing()));
    }

    /**
     * Starts a growth for {@code actor} (an admin; also the console or a probe stand-in). Returns null when planning
     * began, else the refusal text. Every refusal is final before a single block is placed.
     */
    String start(CommandSender actor, Formation f, Choices c, double facing) {
        if (!usable(actor)) return lang.plain(actor, "command.no-permission");
        if (busy()) return lang.plain(actor, "master.busy");
        if (plugin.worldExcluded("master-trees", f.world().getName())) return lang.plain(actor, "feature-off");
        if (!complete(f)) return lang.plain(actor, "master.no-square");
        if (!soil(f)) return lang.plain(actor, "master.refused-soil");
        World world = f.world();
        int top = WorldTreeGrowth.topLimit(world, f.origin().y()), room = top - f.origin().y();
        int depth = Math.max(0, Math.min(14, f.origin().y() - world.getMinHeight() - 2));
        MasterRecipe recipe = f.recipe();
        MasterRunes.Burn burn = new MasterRunes.Burn(c.effectiveRunes(recipe), c.effectiveRings(recipe), c.ringStyle(), c.veins(), facing);
        long seed = world.getSeed() ^ (31L * f.origin().x() + 0x9E3779B97F4A7C15L * f.origin().z() + 1_000_003L * f.origin().y()) ^ recipe.key().hashCode();
        MasterPlan.Limits limits = settings.limits();
        planning = true;
        planningSquare = f;
        holdSquare(f, true);
        lang.send(actor, "master.planning", "species", speciesName(actor, recipe.key()));
        long t0 = System.nanoTime();
        CustomTreesPlugin.tasks(plugin).async(() -> {
            MasterPlan.Outcome outcome;
            try { outcome = MasterPlan.plan(recipe, seed, room, depth, burn, limits); }
            catch (RuntimeException | OutOfMemoryError failure) {
                plugin.getLogger().log(Level.WARNING, "Master tree planning failed", failure);
                outcome = new MasterPlan.Outcome(null, new MasterPlan.Refusal("master.refused-error", "error", String.valueOf(failure.getMessage())));
            }
            MasterPlan.Outcome done = outcome;
            // the placement order (a sort of every block) is made here, off the server thread
            MasterPlan.Order order = done.plan() == null ? null : done.plan().ordered(f.cx(), f.cz());
            // The square's blocks belong to its region: check and start there.
            if (plugin.isEnabled()) CustomTreesPlugin.tasks(plugin).region(new Location(f.world(), f.cx(), f.origin().y(), f.cz()),
                    () -> planned(actor, f, burn, seed, room, depth, done, order, (System.nanoTime() - t0) / 1_000_000));
        });
        return null;
    }

    private void planned(CommandSender actor, Formation f, MasterRunes.Burn burn, long seed, int room, int depth, MasterPlan.Outcome o, MasterPlan.Order order, long planMs) {
        planning = false;
        planningSquare = null;
        holdSquare(f, false);
        if (o.plan() == null) { refuse(actor, o.refusal().key(), o.refusal().args()); return; }
        MasterPlan plan = o.plan();
        lastCounts.put(f.recipe().key(), plan.size());
        World world = f.world();
        if (!complete(f)) { refuse(actor, "master.no-square"); return; }
        int ext = plan.extent(), cx = f.cx(), cz = f.cz();
        int minX = cx - ext, maxX = cx + ext, minZ = cz - ext, maxZ = cz + ext;
        int minY = f.origin().y() - plan.depth, maxY = f.origin().y() + plan.height - 1;
        // the whole footprint must lie inside the world border ...
        var border = world.getWorldBorder();
        for (int[] c : new int[][]{{minX, minZ}, {maxX, minZ}, {minX, maxZ}, {maxX, maxZ}})
            if (!border.isInside(new Location(world, c[0] + .5, f.origin().y(), c[1] + .5))) { refuse(actor, "master.refused-border"); return; }
        // ... and outside every protected region (claims, plots, spawn, structures ...), over the full height
        String region = protectedRegion(world, minX, minY, minZ, maxX, maxY, maxZ);
        if (region != null) { refuse(actor, "master.refused-region", "region", region); return; }
        // other plugins may veto the planting spot itself
        List<BlockState> square = new ArrayList<>();
        for (int i = 0; i < SIZE; i++) for (int j = 0; j < SIZE; j++) {
            BlockState state = world.getBlockAt(f.origin().x() + i, f.origin().y(), f.origin().z() + j).getState();
            state.setType(f.recipe().palette().get("log"));
            square.add(state);
        }
        StructureGrowEvent event = new StructureGrowEvent(new Location(world, cx, f.origin().y(), cz), TreeType.BIG_TREE, false,
                actor instanceof Player p ? p : null, square);
        firing = true;
        try { Bukkit.getPluginManager().callEvent(event); } finally { firing = false; }
        if (event.isCancelled()) { refuse(actor, "master.refused-event"); return; }
        String id = f.recipe().key() + "-" + Long.toString(System.currentTimeMillis(), 36);
        MasterRegistry.Entry e = new MasterRegistry.Entry(id, world.getUID(), world.getName(), f.recipe().key(), f.recipe().source(), cx, f.origin().y(), cz,
                room, depth, seed, burn.facing(), burn.runes(), burn.rings(), burn.ringStyle().id(), burn.veins(), actor.getName());
        e.minX = minX; e.maxX = maxX; e.minY = minY; e.maxY = maxY; e.minZ = minZ; e.maxZ = maxZ;
        if (actor instanceof Player p && p.hasPermission("customtrees.herbarium")) e.collector = p.getUniqueId();
        e.originalRows = 0;
        e.status = MasterRegistry.Status.GROWING; e.created = System.currentTimeMillis();
        for (long b : plan.blocks) if (MasterGrid.decoration((byte) MasterPlan.kind(b)))
            e.decoration.add(MasterRegistry.pos(cx + MasterPlan.x(b), f.origin().y() + MasterPlan.y(b), cz + MasterPlan.z(b)));
        registry.add(e);
        if (plugin.fireRegions() != null) plugin.fireRegions().master(e);
        if (actor instanceof Player p) pending.remove(p.getUniqueId());
        lang.send(actor, "master.growing", "species", speciesName(actor, f.recipe().key()), "blocks", String.format(Locale.ROOT, "%,d", plan.size()),
                "seconds", Math.max(1, plan.size() / settings.blocksPerTick() / 20));
        plugin.getLogger().info(String.format(Locale.ROOT, "Master tree %s: planned %,d blocks in %d ms (wood %,d, leaves %,d, decoration %,d, other %,d; crown %.0f, roots %.0f, ratio %.2f%s; footprint %d x %d, height %d)",
                id, plan.size(), planMs, plan.wood, plan.leaves, plan.decoration, plan.other, plan.crownRadius, plan.rootReach, plan.ratio(),
                plan.rootFactor < 1 ? ", roots shortened to " + Math.round(plan.rootFactor * 100) + " %" : "", maxX - minX + 1, maxZ - minZ + 1, plan.height));
        job = new Job(e, world, plan, order, actor, false);
        job.begin();
    }

    private boolean firing;
    boolean ownsEvent() { return firing; }

    /** The square being planned (between "Grow" and the first placed block). */
    private volatile Formation planningSquare;

    /**
     * A square an admin has chosen in the menu, or that is being planned or grown, does not grow by itself: random ticks
     * would otherwise let vanilla or the giant growth of 2x2, 3x3 and 5x5 formations eat parts of it while the admin
     * still picks the runes. Squares nobody chose behave as before.
     */
    boolean reserved(Block b) {
        if (pending.isEmpty() && planningSquare == null && job == null) return false;
        for (Formation f : pending.values()) if (inSquare(f.world(), f.origin().x(), f.origin().y(), f.origin().z(), b)) return true;
        Formation p = planningSquare;
        if (p != null && inSquare(p.world(), p.origin().x(), p.origin().y(), p.origin().z(), b)) return true;
        Job j = job;
        return j != null && !j.removing && inSquare(j.world, j.entry.cx - HALF, j.entry.y, j.entry.cz - HALF, b);
    }

    /** The square's chunks stay loaded while it is planned (a plugin ticket, released afterwards). */
    private void holdSquare(Formation f, boolean hold) {
        for (int cx = f.origin().x() >> 4; cx <= (f.origin().x() + SIZE - 1) >> 4; cx++)
            for (int cz = f.origin().z() >> 4; cz <= (f.origin().z() + SIZE - 1) >> 4; cz++) {
                try { if (hold) f.world().addPluginChunkTicket(cx, cz, plugin.owner()); else f.world().removePluginChunkTicket(cx, cz, plugin.owner()); }
                catch (RuntimeException ignored) { /* world unloaded */ }
            }
    }

    private static boolean inSquare(World w, int ox, int oy, int oz, Block b) {
        return b.getY() == oy && b.getX() >= ox && b.getX() < ox + SIZE && b.getZ() >= oz && b.getZ() < oz + SIZE && b.getWorld().equals(w);
    }

    private void refuse(CommandSender actor, String key, Object... args) {
        lang.send(actor, key, args);
        plugin.getLogger().info("Master tree refused for " + actor.getName() + ": " + lang.plain(lang.language(null), key, args));
        nextResume();
    }

    /** Name of the first protected Core region that the box touches, or null. */
    String protectedRegion(World world, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        for (Region region : plugin.core().area().regions().intersecting(world.getUID(), minX, minZ, maxX, maxZ)) {
            if (!ProtectedRegions.isProtected(region)) continue;
            var shape = region.shape();
            if (shape.maxY() < minY || shape.minY() > maxY) continue;
            int x0 = Math.max(minX, shape.minX()), x1 = Math.min(maxX, shape.maxX()), z0 = Math.max(minZ, shape.minZ()), z1 = Math.min(maxZ, shape.maxZ());
            for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++)
                if (shape.containsColumn(x, z)) return region.kind() + " " + region.id();
        }
        return null;
    }

    // ------------------------------------------------------------------ removing
    /** {@code /customtrees master remove [confirm]} at the tree. */
    void remove(Player player, boolean confirm) {
        remove(player, confirm, null, false);
    }

    MasterRegistry.Entry nearby(Player player) {
        Location l = player.getLocation();
        return registry.near(player.getWorld().getUID(), l.getBlockX(), l.getBlockY(), l.getBlockZ(), 8);
    }

    void reviewRemoval(Player player, MasterRegistry.Entry selected) {
        if (nearby(player) != selected) { lang.send(player, "master.remove-none"); return; }
        remove(player, false, null, true);
    }

    private void remove(Player player, boolean confirm, Removal button, boolean dialog) {
        if (!usable(player)) { lang.send(player, "command.no-permission"); return; }
        MasterRegistry.Entry e = nearby(player);
        if (e == null) { removeConfirm.remove(player.getUniqueId()); lang.send(player, "master.remove-none"); return; }
        if (busy()) { lang.send(player, "master.busy"); return; }
        Removal asked = removeConfirm.get(player.getUniqueId());
        long now = System.currentTimeMillis();
        if (!confirm || asked == null || !asked.matches(e.id, e.world, now) || (button != null && button != asked)) {
            Removal preview = new Removal(e.id, e.world, now);
            removeConfirm.put(player.getUniqueId(), preview);
            Object[] details = {"species", speciesName(player, e.species), "x", e.cx, "z", e.cz,
                    "blocks", String.format(Locale.ROOT, "%,d", e.placed)};
            if (dialog) {
                TreeMenus.confirm(plugin, player, lang.plain(player, "master.remove-button"),
                        lang.plain(player, "master.remove-confirm", details), () -> remove(player, true, preview, true),
                        () -> removeConfirm.remove(player.getUniqueId(), preview), this::usable);
                return;
            }
            plugin.core().compat().platform().sendMessage(player, lang.component(player, "master.remove-confirm", details).append(net.kyori.adventure.text.Component.text(" "))
                    .append(plugin.core().message().chat().button(lang.ref("master.remove-button"), lang.ref("master.remove-button-hint"),
                            PERMISSION, p -> remove(p, true, preview, false))));
            return;
        }
        removeConfirm.remove(player.getUniqueId());
        startRemoval(player, e);
    }

    /** Takes a tree down (also used by probes); null when started, else the refusal text. */
    String startRemoval(CommandSender actor, MasterRegistry.Entry e) {
        if (busy()) return lang.plain(actor, "master.busy");
        World world = Bukkit.getWorld(e.world);
        if (world == null) return lang.plain(actor, "master.world-missing", "world", e.worldName);
        e.status = MasterRegistry.Status.REMOVING;
        registry.save(e);
        lang.send(actor, "master.removing", "species", speciesName(actor, e.species));
        replan(actor, e, world, true);
        return null;
    }

    /** Plans a recorded tree again (resume or removal): same recipe copy, seed and choices give the same blocks. */
    private void replan(CommandSender actor, MasterRegistry.Entry e, World world, boolean removing) {
        planning = true;
        CustomTreesPlugin.tasks(plugin).async(() -> {
            MasterPlan plan = null; MasterPlan.Order order = null; String error = null;
            Map<Long, String> restored = null;
            int counted = e.originalRows;
            boolean journalReady = false;
            try {
                if (removing) {
                    restored = registry.originals(e);
                    if (restored == null) throw new IllegalStateException("Restore masters/" + e.id + ".orig from backup and retry removal.");
                }
                if (!removing) counted = registry.resumeRows(e);
                journalReady = true;
                MasterRecipe recipe = MasterRecipe.fromSource(e.species, e.recipeYaml);
                var o = MasterPlan.plan(recipe, e.seed, e.room, e.depth, e.burn(), new MasterPlan.Limits(Integer.MAX_VALUE, Integer.MAX_VALUE, 1));
                plan = o.plan();
                if (plan == null) error = o.refusal().key();
                else { order = plan.ordered(e.cx, e.cz); if (removing) order = reversed(order); }
            } catch (Exception | OutOfMemoryError failure) { error = String.valueOf(failure.getMessage()); }
            Set<String> restoredStates = new HashSet<>();
            if (restored != null) restoredStates.addAll(restored.values());
            int journalCount = counted;
            boolean validJournal = journalReady;
            Map<Long, String> originals = restored;
            MasterPlan done = plan; MasterPlan.Order ordered = order; String err = error;
            if (plugin.isEnabled()) CustomTreesPlugin.tasks(plugin).region(new Location(world, e.cx, e.y, e.cz), () -> {
                planning = false;
                if (!validJournal) {
                    reportJournalProblem(actor, e);
                    nextResume();
                    return;
                }
                if (done == null || ordered == null) {
                    plugin.getLogger().warning("Master tree " + e.id + " could not be planned again (" + err + "); it stays as it is.");
                    lang.send(actor, "master.refused-error", "error", err);
                    nextResume();
                    return;
                }
                if (removing) {
                    try {
                        for (String state : restoredStates) Bukkit.createBlockData(state);
                    } catch (IllegalArgumentException invalid) {
                        reportJournalProblem(actor, e);
                        nextResume();
                        return;
                    }
                }
                e.originalRows = journalCount;
                job = new Job(e, world, done, ordered, actor, removing);
                job.originals = originals;
                job.begin();
            });
        });
    }

    private void reportJournalProblem(CommandSender actor, MasterRegistry.Entry tree) {
        plugin.getLogger().warning("Master tree " + tree.id + " paused. Restore masters/" + tree.id + ".orig from backup.");
        lang.send(actor, "master.restore-journal", "id", tree.id);
    }

    synchronized void nextResume() {
        if (busy()) return;
        for (int remaining = resumeQueue.size(); remaining > 0; remaining--) {
            MasterRegistry.Entry e = resumeQueue.poll();
            if (registry.get(e.id) != e || e.status == MasterRegistry.Status.GROWN) continue;
            World world = Bukkit.getWorld(e.world);
            if (world == null) { resumeQueue.addLast(e); continue; }
            boolean removing = e.status == MasterRegistry.Status.REMOVING;
            plugin.getLogger().info("Master tree " + e.id + ": " + (removing ? "removal" : "growth")
                    + " continues at block " + (removing ? e.removalIndex : e.index) + ".");
            replan(Bukkit.getConsoleSender(), e, world, removing);
            return;
        }
    }

    // ------------------------------------------------------------------ the job
    /** One growth or removal in slices; holds the ordered plan (8 bytes a block), block states by kind and the chunk window. */
    final class Job {
        final MasterRegistry.Entry entry;
        final World world;
        final MasterPlan plan;
        final MasterPlan.Order order;
        final CommandSender actor;
        final boolean removing;
        final Material[] palette;
        final Map<Integer, BlockData> states = new HashMap<>();
        // The chunk loads complete on the chunks' own threads (Folia): concurrent sets.
        final Set<Long> requested = java.util.concurrent.ConcurrentHashMap.newKeySet(), held = java.util.concurrent.ConcurrentHashMap.newKeySet();
        Map<Long, String> originals;
        volatile BukkitTask task;
        /** Set by pause and finish: the next slice is not scheduled any more. */
        volatile boolean stopped;
        int index, chunk = -1, peakChunks, ticks, removed, kept, logged;
        long workNanos, worstNanos, startNanos, lastSave;
        final List<StructurePos> woodBatch = new ArrayList<>();

        Job(MasterRegistry.Entry entry, World world, MasterPlan plan, MasterPlan.Order order, CommandSender actor, boolean removing) {
            this.entry = entry; this.world = world; this.plan = plan; this.actor = actor; this.removing = removing;
            this.order = order;
            this.palette = MasterPalette.materials(plan.recipe);
            this.index = Math.clamp(removing ? entry.removalIndex : entry.index, 0, order.blocks().length);
            this.logged = entry.logged;
        }

        void begin() {
            startNanos = System.nanoTime(); lastSave = System.currentTimeMillis();
            schedule();
        }

        /**
         * The next slice, one tick later, on the thread of the region that owns the chunk being built (Paper: the main
         * thread, every tick as before).
         */
        private void schedule() {
            long[] blocks = order.blocks();
            Location at;
            if (blocks.length == 0 || order.chunks().length == 0) at = new Location(world, entry.cx, entry.y, entry.cz);
            else {
                long key = order.chunks()[order.chunkOf(Math.clamp(index, 0, blocks.length - 1))];
                at = new Location(world, (MasterPlan.chunkX(key) << 4) + 8, entry.y, (MasterPlan.chunkZ(key) << 4) + 8);
            }
            task = CustomTreesPlugin.tasks(plugin).regionLater(at, 1, () -> {
                if (stopped || job != this) return;
                tick();
                if (!stopped && job == this) schedule();
            });
        }

        private boolean owned(long key) {
            return Vystorm.vystorm_core.schedule.TaskGroup.owns(new Location(world, (MasterPlan.chunkX(key) << 4) + 8, entry.y, (MasterPlan.chunkZ(key) << 4) + 8));
        }

        private void tick() {
            long t0 = System.nanoTime();
            try { step(t0); }
            catch (RuntimeException failure) {
                plugin.getLogger().log(Level.WARNING, "Master tree " + entry.id + " stopped", failure);
                try { pause(); } finally { job = null; nextResume(); }
                return;
            }
            long spent = System.nanoTime() - t0;
            workNanos += spent; worstNanos = Math.max(worstNanos, spent); ticks++;
        }

        private void step(long t0) {
            MasterSettings s = settings;
            long budget = s.maxMillisPerTick() * 1_000_000L;
            int done = 0, leaves = 0;
            long[] blocks = order.blocks();
            while (index < blocks.length) {
                int c = order.chunkOf(index);
                // Folia: a chunk of another region waits for the next slice, which runs on that region's thread.
                if (c != chunk && chunk >= 0 && !owned(order.chunks()[c])) break;
                if (c != chunk) { if (chunk >= 0) leaveChunk(chunk); chunk = c; }
                long key = order.chunks()[c];
                if (!ready(key)) {
                    if (held.remove(key)) {
                        chunkFailed(key, MasterPlan.chunkX(key), MasterPlan.chunkZ(key));
                        if (job != this) return;
                    }
                    request(c, s.chunksAhead());
                    return;
                }
                request(c, s.chunksAhead());
                if (job != this) return;
                long b = blocks[index];
                int kind = MasterPlan.kind(b);
                if (!removing && MasterGrid.leaves((byte) kind)) { if (leaves >= s.leavesPerTick()) break; leaves++; }
                if (removing) removeBlock(b); else placeBlock(b, kind);
                index++;
                if (++done >= s.blocksPerTick() || (done & 7) == 0 && System.nanoTime() - t0 > budget) break;
            }
            if (removing) entry.removalIndex = index; else entry.index = index;
            if (index >= blocks.length) { finish(); return; }
            if (System.currentTimeMillis() - lastSave > s.saveSeconds() * 1000L) save();
        }

        private boolean ready(long key) {
            return held.contains(key) && world.isChunkLoaded(MasterPlan.chunkX(key), MasterPlan.chunkZ(key));
        }

        /** Loads the current chunk and the next {@code ahead} asynchronously, each held by a plugin ticket until done. */
        private final Map<Long, Integer> chunkFailures = new java.util.concurrent.ConcurrentHashMap<>();

        private void request(int from, int ahead) {
            for (int i = from; i < Math.min(order.chunks().length, from + ahead + 1); i++) {
                long key = order.chunks()[i];
                if (job != this) return;
                if (!requested.add(key)) continue;
                int x = MasterPlan.chunkX(key), z = MasterPlan.chunkZ(key);
                CompletableFuture<org.bukkit.Chunk> f;
                try { f = plugin.core().compat().platform().getChunkAtAsync(world, x, z, true); }
                catch (RuntimeException | LinkageError failure) { f = CompletableFuture.failedFuture(failure); }
                if (f == null) f = CompletableFuture.failedFuture(new IllegalStateException("no chunk future"));
                f.orTimeout(60, java.util.concurrent.TimeUnit.SECONDS).whenComplete((chunk, failure) -> {
                    Runnable hold = () -> {
                        if (job != this) return;
                        if (failure != null || chunk == null) { chunkFailed(key, x, z); return; }
                        try { world.addPluginChunkTicket(x, z, plugin.owner()); }
                        catch (RuntimeException unavailable) { chunkFailed(key, x, z); return; }
                        held.add(key);
                        peakChunks = Math.max(peakChunks, held.size());
                    };
                    if (owned(key)) hold.run(); else if (plugin.isEnabled()) CustomTreesPlugin.tasks(plugin).region(world, x, z, hold);
                });
            }
        }

        private void chunkFailed(long key, int x, int z) {
            requested.remove(key);
            if (chunkFailures.merge(key, 1, Integer::sum) < 3) return;
            plugin.getLogger().warning("Master tree " + entry.id + " paused at chunk " + x + ", " + z + " in " + entry.worldName);
            try { pause(); } finally { job = null; nextResume(); }
        }

        private void leaveChunk(int c) {
            long key = order.chunks()[c];
            logWood();
            if (held.remove(key)) {
                try { world.removePluginChunkTicket(MasterPlan.chunkX(key), MasterPlan.chunkZ(key), plugin.owner()); }
                catch (RuntimeException ignored) { /* world gone */ }
            }
            requested.remove(key);
        }

        private void logWood() {
            if (woodBatch.isEmpty()) return;
            int cap = settings.coreProtectMax();
            if (logged < cap) {
                List<StructurePos> batch = woodBatch.size() > cap - logged ? woodBatch.subList(0, cap - logged) : woodBatch;
                logged += coreProtect.logPlacements(world, batch);
            }
            woodBatch.clear();
        }

        private void placeBlock(long b, int kind) {
            int x = entry.cx + MasterPlan.x(b), y = entry.y + MasterPlan.y(b), z = entry.cz + MasterPlan.z(b);
            if (y < world.getMinHeight() || y >= world.getMaxHeight()) { entry.skipped++; return; }
            Block block = world.getBlockAt(x, y, z);
            Material planned = kind == MasterGrid.EMPTY ? Material.AIR : palette[kind];
            Material old = block.getType();
            if (old == planned && planned != Material.AIR) { entry.skipped++; return; } // Existing wood or a write replayed after a restart.
            boolean member = MasterPlan.y(b) == 0 && Math.abs(MasterPlan.x(b)) <= HALF && Math.abs(MasterPlan.z(b)) <= HALF;
            BlockData current = block.getBlockData();
            boolean waterlogged = current instanceof Waterlogged w && w.isWaterlogged();
            boolean root = MasterPlan.y(b) <= 1 && WorldTreeGrowth.woodLike(planned);
            boolean plantHere = member && plan.recipe.plant(old);
            if (!plantHere && WorldTreeGrowth.fit(old, waterlogged, false, old, root, plugin.worldTreeSettings() != null && plugin.worldTreeSettings().replaceStone()) == WorldTreeGrowth.Fit.SKIP) {
                entry.skipped++; return;
            }
            BlockData data = data(planned, kind, MasterPlan.extra(b));
            if (data == null) { entry.skipped++; return; }
            if (current.equals(data)) return;
            block.getChunk().getPersistentDataContainer().remove(editKey(block, entry));
            if (entry.originalRows >= 0 || !old.isAir()) registry.original(entry, x, y, z, current.getAsString());
            block.setBlockData(data, false);
            if (plantHere && plugin.fruitTrees() != null) plugin.fruitTrees().returnMark(block);
            entry.placed++;
            if (WorldTreeGrowth.woodLike(planned)) woodBatch.add(new StructurePos(x, y, z));
        }

        private BlockData data(Material m, int kind, int extra) {
            int key = kind << 8 | extra;
            if (states.containsKey(key)) return states.get(key);
            BlockData d;
            if (m == Material.AIR) d = Material.AIR.createBlockData();
            else {
                String state = MasterPalette.state(m, kind, extra);
                if (state == null && m == Material.VINE) d = null;
                else {
                    try { d = state == null ? m.createBlockData() : Bukkit.createBlockData(state); }
                    catch (IllegalArgumentException unknown) { d = m.createBlockData(); }
                }
            }
            states.put(key, d);
            return d;
        }

        private void removeBlock(long b) {
            int x = entry.cx + MasterPlan.x(b), y = entry.y + MasterPlan.y(b), z = entry.cz + MasterPlan.z(b);
            if (y < world.getMinHeight() || y >= world.getMaxHeight()) return;
            int kind = MasterPlan.kind(b);
            Block block = world.getBlockAt(x, y, z);
            Material planned = kind == MasterGrid.EMPTY ? Material.AIR : palette[kind];
            Material now = block.getType();
            boolean ours = now == planned || planned.name().endsWith("_VINES_PLANT") && now.name().endsWith("_VINES")
                    || planned == Material.CAVE_VINES && now == Material.CAVE_VINES_PLANT;
            String original = originals == null ? null : originals.get(MasterRegistry.pos(x, y, z));
            if (entry.originalRows >= 0 && original == null) { kept++; return; }
            var tags = block.getChunk().getPersistentDataContainer();
            var edit = editKey(block, entry);
            if (tags.has(edit)) { kept++; return; }
            if (!ours && !(planned == Material.AIR && now == Material.AIR && original != null)) { kept++; return; }
            BlockData back;
            try { back = original == null ? Material.AIR.createBlockData() : Bukkit.createBlockData(original); }
            catch (IllegalArgumentException unknown) { throw new IllegalStateException("Restore masters/" + entry.id + ".orig from backup.", unknown); }
            block.setBlockData(back, false);
            removed++;
        }

        private void save() {
            lastSave = System.currentTimeMillis();
            entry.logged = logged;
            registry.flush(entry);
            registry.save(entry);
        }

        /** Server stop or error: progress is kept, tickets go; the next start continues from the record. */
        void pause() {
            stopped = true;
            if (task != null) task.cancel();
            if (removing) entry.removalIndex = index; else entry.index = index;
            try { save(); } finally { releaseAll(); }
        }

        private void releaseAll() {
            logWood();
            for (long key : held) {
                try { world.removePluginChunkTicket(MasterPlan.chunkX(key), MasterPlan.chunkZ(key), plugin.owner()); }
                catch (RuntimeException ignored) { }
            }
            held.clear(); requested.clear();
        }

        private void finish() {
            stopped = true;
            if (task != null) task.cancel();
            releaseAll();
            job = null;
            double seconds = (System.nanoTime() - startNanos) / 1e9;
            String report = String.format(Locale.ROOT, "%s %s: %s %,d blocks%s in %.1f s over %d ticks; own work per tick avg %.2f ms, worst %.2f ms; chunks held at most %d; CoreProtect entries %,d (cap %,d)",
                    removing ? "Removed" : "Grew", entry.id, removing ? "removed" : "placed", removing ? removed : entry.placed,
                    removing ? ", " + kept + " changed blocks kept" : ", " + entry.skipped + " skipped (obstacles)",
                    seconds, ticks, ticks == 0 ? 0 : workNanos / 1e6 / ticks, worstNanos / 1e6, peakChunks, logged, settings.coreProtectMax());
            lastReport = report;
            plugin.getLogger().info("Master tree " + report);
            if (removing) {
                registry.forget(entry);
                if (plugin.fireRegions() != null) plugin.fireRegions().remove("master-" + entry.id);
                lang.send(actor, "master.removed", "species", speciesName(actor, entry.species), "blocks", String.format(Locale.ROOT, "%,d", removed), "kept", kept);
            } else {
                entry.status = MasterRegistry.Status.GROWN;
                entry.index = index;
                save();
                lang.send(actor, "master.grown", "species", speciesName(actor, entry.species), "blocks", String.format(Locale.ROOT, "%,d", entry.placed),
                        "skipped", entry.skipped, "seconds", Math.round(seconds));
                if (entry.collector != null && (!(actor instanceof Player player) || !player.isOnline()) && plugin.herbarium() != null)
                    plugin.herbarium().offlineMaster(entry.collector, entry.planter, entry.species);
                if (actor instanceof Player p && p.isOnline() && plugin.herbarium() != null) {
                    try { plugin.herbarium().masterGrown(p, entry.species); }
                    catch (RuntimeException failure) { plugin.getLogger().fine("Herbarium master entry failed: " + failure); }
                }
            }
            nextResume();
        }
    }

    private static MasterPlan.Order reversed(MasterPlan.Order o) {
        long[] b = o.blocks(), out = new long[b.length];
        long[] chunks = new long[o.chunks().length];
        int[] starts = new int[o.starts().length];
        int pos = 0;
        // chunks from the outside in, every chunk top-down
        for (int c = o.chunks().length - 1, k = 0; c >= 0; c--, k++) {
            chunks[k] = o.chunks()[c];
            starts[k] = pos;
            for (int i = o.starts()[c + 1] - 1; i >= o.starts()[c]; i--) out[pos++] = b[i];
        }
        starts[chunks.length] = pos;
        return new MasterPlan.Order(out, chunks, starts);
    }

    Job job() { return job; }

    // ------------------------------------------------------------------ the tree as a block owner
    /** Whether a position belongs to a recorded master tree's box (timber leaves those trees alone). */
    boolean covers(World world, int x, int y, int z) {
        return !registry.all().isEmpty() && registry.at(world.getUID(), x, y, z) != null;
    }

    /** Rune, ring and vein blocks drop nothing (master-trees.decoration-drops: true lets them drop). Stage ADJUST. */
    void onBreak(BlockBreakEvent event) {
        if (settings.decorationDrops() || registry.all().isEmpty()) return;
        Block b = event.getBlock();
        if (registry.decoration(b.getWorld().getUID(), b.getX(), b.getY(), b.getZ())) event.setDropItems(false);
    }

    void onExplode(List<Block> blocks) {
        if (settings.decorationDrops() || registry.all().isEmpty()) return;
        blocks.removeIf(b -> {
            if (!registry.decoration(b.getWorld().getUID(), b.getX(), b.getY(), b.getZ())) return false;
            b.setType(Material.AIR, false);
            return true;
        });
    }

    private org.bukkit.NamespacedKey editKey(Block block, MasterRegistry.Entry tree) {
        return new org.bukkit.NamespacedKey(plugin.owner(), "master_edit/" + tree.id + "/" +
                TreeFireGuard.pack(block.getX(), block.getY(), block.getZ()));
    }

    private static final org.bukkit.NamespacedKey EDITS_PRESENT = new org.bukkit.NamespacedKey("customtrees", "master_edits_present");

    void cleanArchivedMarkers(org.bukkit.Chunk chunk) {
        var tags = chunk.getPersistentDataContainer();
        if (!tags.has(EDITS_PRESENT)) return;
        Map<String, Boolean> archived = new HashMap<>();
        for (var key : tags.getKeys()) {
            if (!key.getNamespace().equals("customtrees") || !key.getKey().startsWith("master_edit/")) continue;
            String[] parts = key.getKey().split("/");
            if (parts.length == 3 && archived.computeIfAbsent(parts[1], registry::archived)) tags.remove(key);
        }
        if (!archived.containsValue(false)) tags.remove(EDITS_PRESENT);
    }

    private void playerPlaced(Block block) {
        for (var tree : registry.all()) {
            if (tree.contains(block.getWorld().getUID(), block.getX(), block.getY(), block.getZ())) {
                var tags = block.getChunk().getPersistentDataContainer();
                tags.set(EDITS_PRESENT, org.bukkit.persistence.PersistentDataType.BYTE, (byte) 1);
                tags.set(editKey(block, tree), org.bukkit.persistence.PersistentDataType.BYTE, (byte) 1);
            }
        }
    }

    void handleEvents(org.bukkit.plugin.Plugin owner, Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages stages) {
        stages.handle(owner, org.bukkit.event.block.BlockPlaceEvent.class,
                Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage.OBSERVE, event -> playerPlaced(event.getBlock()));
        var adjust = Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage.ADJUST;
        stages.handle(owner, BlockBreakEvent.class, adjust, this::onBreak);
        stages.handle(owner, EntityExplodeEvent.class, adjust, e -> onExplode(e.blockList()));
        stages.handle(owner, BlockExplodeEvent.class, adjust, e -> onExplode(e.blockList()));
    }

    // ------------------------------------------------------------------ chest fallback
    void openChest(Player player) { MasterChest.open(plugin, this, lang, player); }

    /** {@code /customtrees master list}. */
    void list(CommandSender sender) {
        if (!usable(sender)) { lang.send(sender, "command.no-permission"); return; }
        if (sender instanceof Player p) { TreeMenus.registry(plugin, p, null, 0); return; }
        if (registry.all().isEmpty()) { lang.send(sender, "master.list-empty"); return; }
        for (MasterRegistry.Entry e : registry.all())
            lang.send(sender, "master.list-line", "id", e.id, "species", speciesName(sender, e.species), "world", e.worldName, "x", e.cx, "y", e.y, "z", e.cz,
                    "status", lang.plain(sender instanceof Player p ? lang.language(p) : lang.language(null), "master.status." + e.status.name().toLowerCase(Locale.ROOT)),
                    "blocks", String.format(Locale.ROOT, "%,d", e.placed));
    }
}
