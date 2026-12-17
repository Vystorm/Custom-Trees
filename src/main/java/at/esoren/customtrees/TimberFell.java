package at.esoren.customtrees;

import Vystorm.vystorm_core.region.Region;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

final class TimberFell {
    private final TimberFeature feature;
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
    final List<TimberFeature.Approved> approved = new ArrayList<>();
    final List<Block> unmark = new ArrayList<>();
    final Map<Long, List<ItemStack>> drops = new HashMap<>();
    /** Loot of each log block state of this tree (asked once per state, copied per block below). */
    final Map<BlockData, Collection<ItemStack>> logDrops = new HashMap<>();
    final int leafEvery;
    TimberFeature.Phase phase = TimberFeature.Phase.CHECK;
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

    TimberFell(TimberFeature feature, Player player, ItemStack tool, World world, TimberScanner.Result plan, List<Long> crown, List<Long> attachments,
            TimberOptions.Mode mode, boolean slot, boolean creative, TimberOptions o) {
        this.feature = feature;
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
        batched = crown.size() > TimberFeature.PER_BLOCK_CHECK_LIMIT;
        leafEvery = Math.max(1, (int) Math.ceil(crown.size() / (double) TimberFeature.LEAF_DROP_SAMPLE));
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (long p : order) {
            minX = Math.min(minX, TimberScanner.x(p)); maxX = Math.max(maxX, TimberScanner.x(p));
            minZ = Math.min(minZ, TimberScanner.z(p)); maxZ = Math.max(maxZ, TimberScanner.z(p));
        }
        List<Region> found;
        try { found = order.isEmpty() ? List.of() : feature.plugin.core().area().regions().intersecting(world.getUID(), minX, minZ, maxX, maxZ); }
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
        while (index < order.size() && budgets[0] > 0 && visits-- > 0 && !(((++work) & 15) == 0 && TimberFeature.overTime(feature))) {
            int i = index++;
            long p = order.get(i);
            int part = part(i), x = TimberScanner.x(p), y = TimberScanner.y(p), z = TimberScanner.z(p);
            if (!world.isChunkLoaded(x >> 4, z >> 4)) continue;
            Block block = world.getBlockAt(x, y, z);
            if (!matches(part, block.getType())) continue;
            if (regionDenied(x, y, z)) {
                if (part == 0) { feature.plugin.actionBar(player, "timber.protected"); abort(); return; }
                continue;
            }
            long cell = TimberScanner.pack(x >> 2, y >> 2, z >> 2);
            Boolean decided = batched && part == 1 ? cellDecision.get(cell) : null;
            if (decided != null) {
                if (decided) approved.add(new TimberFeature.Approved(p, block.getBlockData(), part, true, true));
                continue;
            }
            budgets[0]--;
            BlockData data = block.getBlockData();
            TimberBreakEvent event = feature.gatherLink ? GatherLink.probe(block, player) : new TimberBreakEvent(block, player);
            Bukkit.getPluginManager().callEvent(event);
            boolean allowed = !event.isCancelled() && block.getType() == data.getMaterial();
            if (batched && part == 1) cellDecision.put(cell, allowed);
            if (!allowed) {
                if (part == 0) { feature.plugin.actionBar(player, "timber.protected"); abort(); return; }
                continue;
            }
            approved.add(new TimberFeature.Approved(p, data, part, event.isDropItems(), false));
        }
        if (index < order.size()) return;
        if (approved.stream().noneMatch(a -> a.part() == 0)) { abort(); return; }
        // Blocks a protection refused stay in the world and are free for other fells again.
        List<Long> kept = new ArrayList<>(approved.size());
        for (TimberFeature.Approved a : approved) kept.add(a.pos());
        feature.claims.shrink(this, world.getUID(), kept);
        index = 0;
        if (mode == TimberOptions.Mode.DROP) {
            approved.sort((a, b) -> Integer.compare(TimberScanner.y(a.pos()), TimberScanner.y(b.pos())));
            phase = TimberFeature.Phase.REMOVE;
        } else phase = TimberFeature.Phase.SPAWN;
    }

    /** Fall: obstacle check, displays in place of the tree, then the real blocks go. */
    void spawn() {
        TimberMath.Blocked blocked = blockedCheck();
        double[] direction = TimberMath.fallDirection(player.isOnline() ? player.getLocation().getX() : pivotX,
                player.isOnline() ? player.getLocation().getZ() : pivotZ,
                player.isOnline() ? player.getLocation().getYaw() : 0f, pivotX, pivotZ);
        axis = TimberMath.axis(direction);
        List<double[]> points = new ArrayList<>();
        for (TimberFeature.Approved a : TimberMath.sample(approved, TimberFeature.OBSTACLE_SAMPLE))
            points.add(new double[] {TimberScanner.x(a.pos()) + 0.5 - pivotX, TimberScanner.y(a.pos()) + 0.5 - pivotY,
                    TimberScanner.z(a.pos()) + 0.5 - pivotZ});
        finalAngle = TimberMath.stopAngle(points, new double[] {pivotX, pivotY, pivotZ}, axis, 90, 5, blocked);
        int top = 0;
        for (TimberFeature.Approved a : approved) top = Math.max(top, TimberScanner.y(a.pos()) - (int) pivotY + 1);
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
        List<TimberFeature.Approved> fixed = List.copyOf(approved);
        int total = fallTotal, budget = o.maxDisplays();
        double angle = finalAngle, reach = radius, px = pivotX, py = pivotY, pz = pivotZ;
        Runnable work = () -> {
            long start = System.nanoTime();
            TimberFeature.FallPlan made;
            try { made = TimberFeature.FallPlan.make(fixed, total, angle, reach, px, py, pz, budget); }
            catch (RuntimeException failure) {
                feature.plugin.debug().high("[CustomTrees/Timber] Fall plan failed: " + failure);
                made = null;
            }
            TimberFeature.FallPlan done = made;
            long spent = System.nanoTime() - start;
            if (!feature.plugin.isEnabled()) return;
            CustomTreesPlugin.tasks(feature.plugin).region(at(), () -> planned(done, spent));
        };
        try { CustomTreesPlugin.tasks(feature.plugin).async(work); }
        catch (RuntimeException | LinkageError noScheduler) { work.run(); }
    }

    /** Server thread: takes the worker's plan; the pieces then appear in {@link #removeFalling}. */
    void planned(TimberFeature.FallPlan made, long workerNanos) {
        long mainStart = System.nanoTime();
        try { take(made, workerNanos); }
        finally { if (phase != TimberFeature.Phase.DONE) stats.chop(TimberFeature.Phase.SPAWN.ordinal(), System.nanoTime() - mainStart); }
    }

    private void take(TimberFeature.FallPlan made, long workerNanos) {
        planning = false;
        if (phase != TimberFeature.Phase.SPAWN || !feature.fells.contains(this)) return;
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
        phase = TimberFeature.Phase.REMOVE;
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
            feature.displaysSpawned++;
            stats.displays++;
            stats.spawnUpdates++;
            for (Player viewer : viewers) if (viewer.isOnline()) viewer.showEntity(feature.plugin.owner(), display);
        } catch (RuntimeException failure) {
            feature.plugin.debug().mid("[CustomTrees/Timber] Display not spawned: " + failure);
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
        while (!(((++work) & 15) == 0 && TimberFeature.overTime(feature))) {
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
        if (pieceCursor >= pieces.size() && removeCursor >= removal.length) { phase = TimberFeature.Phase.ANIMATE; fallTick = 0; report(); }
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
        for (TimberFeature.Approved a : approved) own.add(a.pos());
        int minY = world.getMinHeight(), maxY = world.getMaxHeight();
        UUID worldId = world.getUID();
        return (x, y, z) -> {
            if (y < minY) return true;
            long p = TimberScanner.pack(x, y, z);
            // Own blocks, and blocks of a neighbour that is coming down at the same time, do not stop the fall.
            if (y >= maxY || own.contains(p) || feature.claims.claimed(worldId, p)) return false;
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
        while (index < approved.size() && removedNow < perTick && !(((++work) & 15) == 0 && TimberFeature.overTime(feature))) {
            TimberFeature.Approved a = approved.get(index++);
            if (removeOne(a)) removedNow++;
            if (mode == TimberOptions.Mode.DROP && removedNow % 12 == 1) {
                Location at = new Location(world, TimberScanner.x(a.pos()) + 0.5, TimberScanner.y(a.pos()) + 0.5, TimberScanner.z(a.pos()) + 0.5);
                world.spawnParticle(Particle.BLOCK, at, 6, .3, .3, .3, 0, a.data());
            }
        }
        budgets[1] -= removedNow;
        flushUnmark();
        if (mode == TimberOptions.Mode.DROP && removedNow > 0 && ThreadLocalRandom.current().nextInt(3) == 0) {
            TimberFeature.Approved a = approved.get(Math.max(0, index - 1));
            world.playSound(new Location(world, TimberScanner.x(a.pos()), TimberScanner.y(a.pos()), TimberScanner.z(a.pos())),
                    a.part() == 0 ? Sound.BLOCK_WOOD_BREAK : Sound.BLOCK_AZALEA_LEAVES_BREAK, 0.8f, 0.8f);
        }
        if (index < approved.size()) return;
        if (mode == TimberOptions.Mode.FALL) { phase = TimberFeature.Phase.ANIMATE; fallTick = 0; }
        else finish();
    }

    boolean removeOne(TimberFeature.Approved a) {
        int x = TimberScanner.x(a.pos()), y = TimberScanner.y(a.pos()), z = TimberScanner.z(a.pos());
        if (!world.isChunkLoaded(x >> 4, z >> 4)) return false;
        Block block = world.getBlockAt(x, y, z);
        if (block.getType() != a.data().getMaterial()) return false;
        collectDrops(block, a);
        block.setType(TimberFeature.leftBehind(block.getBlockData()), false);
        if (feature.gatherLink) gone.computeIfAbsent(a.data().getMaterial(), m -> new ArrayList<>()).add(block.getLocation());
        snowCleared += TimberFeature.clearSnowAbove(block);
        if (a.logToCoreProtect()) feature.coreProtect.logRemoval(playerName, block, a.data());
        unmark.add(block);
        if (a.part() == 0) logsRemoved++;
        feature.blocksRemoved++;
        return true;
    }

    /** Blocks this fell removed and has not reported yet (only with {@link #gatherLink}). */
    final Map<Material, List<Location>> gone = new LinkedHashMap<>();

    /** Tells skill and quest plugins once what this fell really removed. */
    void report() {
        if (gone.isEmpty()) return;
        Map<Material, List<Location>> done = new LinkedHashMap<>(gone);
        gone.clear();
        try { GatherLink.felled(feature.plugin, player, done); }
        catch (RuntimeException | LinkageError failure) { feature.plugin.debug().mid("[CustomTrees/Timber] Felled tree not reported: " + failure); }
    }

    /** Snow layers this fell took off removed blocks (they would have floated). */
    int snowCleared;

    /**
     * After the landing: no snow layer may stay in the air where this tree stood (snow another plugin laid on a
     * block after its own check, or on blocks the removal reached before the snow's turn).
     */
    void sweepSnow() {
        for (TimberFeature.Approved a : approved) {
            int x = TimberScanner.x(a.pos()), y = TimberScanner.y(a.pos()), z = TimberScanner.z(a.pos());
            if (!world.isChunkLoaded(x >> 4, z >> 4)) continue;
            Block block = world.getBlockAt(x, y, z);
            if (block.getType().isAir()) snowCleared += TimberFeature.clearSnowAbove(block);
        }
    }

    void flushUnmark() {
        if (unmark.isEmpty()) return;
        if (feature.plugin.fireGuard() != null) feature.plugin.fireGuard().unmarkAll(unmark);
        unmark.clear();
    }

    void collectDrops(Block block, TimberFeature.Approved a) {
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
                ? TimberScanner.pack(Math.floorDiv(block.getX(), TimberFeature.DROP_CELL), 0, Math.floorDiv(block.getZ(), TimberFeature.DROP_CELL)) : 0L;
        List<ItemStack> list = drops.computeIfAbsent(bucket, ignored -> new ArrayList<>());
        for (ItemStack item : items) {
            if (item == null || item.getType().isAir() || item.getAmount() <= 0) continue;
            ItemStack copy = item.clone();
            if (scale > 1) copy.setAmount(item.getAmount() * scale);
            list.add(copy);
        }
        if (list.size() > TimberFeature.MERGE_AT) {
            List<ItemStack> merged = TimberFeature.merge(list);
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
        if (phase == TimberFeature.Phase.DONE) return;
        long landingStart = System.nanoTime();
        try { land(); }
        finally {
            report();
            landing = System.nanoTime() - landingStart;
            stats.landingNanos = landing;
            stats.mode = mode.id();
            if (stats.blocks == 0) stats.blocks = approved.size();
            feature.cost.finished(stats);
        }
    }

    private void land() {
        phase = TimberFeature.Phase.DONE;
        feature.fells.remove(this);
        releaseSlots();
        feature.felled++;
        // Every display goes, also one that is not "valid" right now (its chunk left the tracked state): skipped,
        // it would come back frozen in mid-fall when the chunk is tracked again.
        for (BlockDisplay display : displays) { display.remove(); stats.removeUpdates++; }
        displays.clear();
        flushUnmark();
        sweepSnow();
        // 1.53.0: a felled big tree gives up its fire region once none of its base blocks is wood any more
        TreeFireRegions fire = feature.plugin.fireRegions();
        if (fire != null && !approved.isEmpty()) {
            java.util.Set<Long> seen = new java.util.HashSet<>();
            for (TimberFeature.Approved a : approved) {
                int ax = TimberScanner.x(a.pos()), az = TimberScanner.z(a.pos());
                if (seen.add(MasterPlan.chunkKey(ax, az))) fire.check(world.getUID(), ax, az, p -> TreeFireRegions.wood(world, p));
            }
        }
        feature.snowRemoved += snowCleared;
        BlockData logData = approved.isEmpty() ? Material.OAK_LOG.createBlockData() : approved.getFirst().data();
        long t0 = System.nanoTime();
        boolean replantedByPlayer = o.replant() && plan.size() == TimberOptions.SizeClass.SMALL && !approved.isEmpty() && replant(approved.getFirst().data().getMaterial());
        ForestRegrowth regrowth = feature.plugin.regrowth();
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
            deliver(TimberFeature.merge(all), spots);
        } else {
            for (Map.Entry<Long, List<ItemStack>> bucket : drops.entrySet()) {
                double x = (TimberScanner.x(bucket.getKey()) + 0.5) * TimberFeature.DROP_CELL, z = (TimberScanner.z(bucket.getKey()) + 0.5) * TimberFeature.DROP_CELL;
                deliver(TimberFeature.merge(bucket.getValue()), List.of(new double[] {x, groundY(x, z), z}));
            }
        }
        drops.clear();
        stats.landParts[1] += System.nanoTime() - t1;
        int damage = TimberDrops.damage(Math.max(0, logsRemoved), o.durabilityPerLog());
        if (!creative && damage > 0 && player.isOnline()) {
            int slot = TimberFeature.axeSlot(player, TimberFeature.axeId(tool));
            if (slot >= 0) {
                var inventory = player.getInventory();
                try {
                    if (slot == inventory.getHeldItemSlot())
                        feature.plugin.core().compat().gameplay().damageItemStack(player, EquipmentSlot.HAND, damage);
                    else {
                        ItemStack axe = inventory.getItem(slot);
                        feature.plugin.core().compat().gameplay().damage(axe, damage, player);
                        if (TimberFeature.axeId(tool).equals(TimberFeature.axeId(inventory.getItem(slot)))) inventory.setItem(slot, axe);
                    }
                } catch (RuntimeException | LinkageError failure) { feature.plugin.debug().mid("[CustomTrees/Timber] Tool wear failed: " + failure); }
            } else if (TimberFeature.axeId(tool) == null && !TimberBlocks.axe(tool.getType()) && tool.isSimilar(player.getInventory().getItemInMainHand())) {
                feature.plugin.core().compat().gameplay().damageItemStack(player, EquipmentSlot.HAND, damage);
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
            for (TimberFeature.Approved a : approved) if (a.part() != 0) crown.merge(a.data().getMaterial(), 1, Integer::sum);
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
        feature.replanted++;
        world.playSound(blocks.getFirst().getLocation().add(0.5, 0.5, 0.5), Sound.BLOCK_GRASS_PLACE, 0.8f, 1.0f);
        return true;
    }

    int countSaplings(Material sapling) {
        int count = 0;
        for (List<ItemStack> list : drops.values())
            for (ItemStack item : list) if (item.getType() == sapling && !item.hasItemMeta()) count += item.getAmount();
        if (!TimberFeature.inventorySaplings(feature, player)) return count;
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
        if (phase == TimberFeature.Phase.DONE) return;
        phase = TimberFeature.Phase.DONE;
        feature.fells.remove(this);
        releaseSlots();
        feature.refused++;
        report();
        for (BlockDisplay display : displays) display.remove();
        displays.clear();
    }

    /** Gives back the animated-fall slot and this fell's blocks. */
    void releaseSlots() {
        if (slot) feature.limits.release(world.getUID(), playerId, units);
        feature.claims.release(this);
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
