package at.esoren.customtrees;

import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructurePos;
import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.TreeGenerator;
import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.TreeSpecies;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.StructureGrowEvent;

/** Growing a giant, colossal, connected or custom tree from saplings: scheduling a player's growth, building the tree, decorating trunks and world-form trees, and finishing with counters and effects. Runs on the sapling's region (Folia), the tree is placed over several ticks. */
final class GiantSaplingGrowth {
    private final GiantSaplingListener listener;

    GiantSaplingGrowth(GiantSaplingListener listener) { this.listener = listener; }

    void startPlayerGrowth(PlayerInteractEvent event, Player player, GiantSaplingListener.GrowthMethod method,
            TreeSettings settings, GiantSaplingListener.Growth growth) {
        if (listener.pending.contains(growth.key())) {
            // The same formation is already growing: take nothing a second time.
            GiantSaplingListener.cancelCatalyst(event);
            return;
        }
        int cost = method == GiantSaplingListener.GrowthMethod.COAL ? settings.coalGrowthCosts().cost(growth.growthClass()) : 1;
        if (method == GiantSaplingListener.GrowthMethod.COAL && player.getGameMode() != GameMode.CREATIVE && cost > 1) {
            GiantSaplingListener.CoalQuote quote = listener.coalQuotes.remove(player.getUniqueId());
            long now = System.nanoTime();
            if (quote == null || now - quote.expiresNanos() >= 0 || !quote.key().equals(growth.key())
                    || quote.species() != growth.species() || quote.growthClass() != growth.growthClass() || quote.amount() != cost) {
                GiantSaplingListener.cancelCatalyst(event);
                listener.coalQuotes.put(player.getUniqueId(), new GiantSaplingListener.CoalQuote(growth.key(), growth.species(), growth.growthClass(), cost, now + 10_000_000_000L));
                listener.plugin.message(player, "growth.coal-cost-preview", "coal", cost, "formation",
                        listener.plugin.localized(player, "growth.coal-class." + growth.growthClass().name().toLowerCase(Locale.ROOT)));
                return;
            }
        } else listener.coalQuotes.remove(player.getUniqueId());
        if (method == GiantSaplingListener.GrowthMethod.GLOWSTONE && player.getGameMode() != GameMode.CREATIVE) {
            var key = new org.bukkit.NamespacedKey("customtrees", "accepted_glow_price");
            var data = player.getPersistentDataContainer();
            int xp = settings.glowstoneXpCost();
            if (data != null && data.getOrDefault(key, org.bukkit.persistence.PersistentDataType.INTEGER, -1) != xp) {
                GiantSaplingListener.cancelCatalyst(event);
                if (!Integer.valueOf(xp).equals(listener.glowQuotes.put(player.getUniqueId(), xp))) {
                    listener.plugin.message(player, "growth.glow-quote", "xp", xp);
                    return;
                }
                listener.glowQuotes.remove(player.getUniqueId());
                data.set(key, org.bukkit.persistence.PersistentDataType.INTEGER, xp);
            }
        }
        CatalystUseLimiter.Reservation reservation = null;
        CatalystUseLimiter.Catalyst catalyst = switch (method) {
            case GLOWSTONE -> CatalystUseLimiter.Catalyst.GLOWSTONE;
            case COAL -> CatalystUseLimiter.Catalyst.COAL;
            default -> null;
        };
        if (catalyst != null) {
            var reserved = listener.catalystUseLimiter.reserve(player, catalyst, settings);
            if (reserved.isEmpty()) {
                GiantSaplingListener.cancelCatalyst(event);
                var denial = listener.catalystUseLimiter.denial(player, catalyst, settings);
                listener.plugin.actionBar(player, denial.daily() ? "growth.limit-day" : "growth.limit-wait",
                        "seconds", denial.seconds(), "catalyst", listener.plugin.localized(player,
                                "web.ui.trigger." + catalyst.name().toLowerCase(Locale.ROOT)));
                return;
            }
            reservation = reserved.get();
        }
        GiantSaplingListener.Refund refund = GiantSaplingListener.prepareGrowth(listener, event, player, method, settings, cost);
        if (refund != null) {
            schedule(growth, method, player, method == GiantSaplingListener.GrowthMethod.BONEMEAL, refund, reservation);
        } else if (reservation != null) {
            listener.catalystUseLimiter.release(reservation);
        }
    }

    void schedule(GiantSaplingListener.Growth growth, GiantSaplingListener.GrowthMethod method, Player player, boolean bonemeal, GiantSaplingListener.Refund refund) {
        schedule(growth, method, player, bonemeal, refund, null);
    }

    void schedule(GiantSaplingListener.Growth growth, GiantSaplingListener.GrowthMethod method, Player player, boolean bonemeal, GiantSaplingListener.Refund refund,
            CatalystUseLimiter.Reservation reservation) {
        if (!listener.pending.add(growth.key())) {
            GiantSaplingListener.refund(listener, refund);
            if (reservation != null) listener.catalystUseLimiter.release(reservation);
            return;
        }
        PendingPlayerGrowth attempt = new PendingPlayerGrowth(player, reservation, refund);
        listener.pendingPlayerGrowths.put(growth.key(), attempt);
        var first = growth.saplings().getFirst();
        CustomTreesPlugin.tasks(listener.plugin).region(new org.bukkit.Location(growth.world(), first.x(), first.y(), first.z()), () -> {
            listener.pending.remove(growth.key());
            listener.pendingPlayerGrowths.remove(growth.key());
            ActiveTreeSettings active = GiantSaplingListener.currentActive(listener);
            TreeSettings current = active == null ? null : active.settings();
            boolean grown = false;
            try {
                grown = !attempt.aborted && current != null
                        && current.enables(growth.world().getName(), growth.world().getEnvironment())
                        && (reservation == null || listener.catalystUseLimiter.canContinue(player, reservation, current))
                        && (method != GiantSaplingListener.GrowthMethod.COAL || refund.item() == null
                            || current.coalGrowthCosts().cost(growth.growthClass()) == refund.amount())
                        && growth.saplings().stream().allMatch(p -> growth.world().isChunkLoaded(p.x() >> 4, p.z() >> 4))
                        && growth.stillValid().test(current)
                        && grow(growth, method, player, bonemeal, active, attempt);
                if (grown && reservation != null) {
                    listener.catalystUseLimiter.commit(player, reservation, current);
                }
            } finally {
                if (!grown) {
                    if (reservation != null) listener.catalystUseLimiter.release(reservation);
                    if (!attempt.refunded) GiantSaplingListener.refund(listener, refund, attempt.denied);
                }
            }
        });
    }

    /**
     * Plans the tree without touching the world, lets protection plugins
     * filter or cancel it through a StructureGrowEvent, then applies what is
     * left. Returns false when nothing was grown.
     */
    boolean grow(GiantSaplingListener.Growth growth, GiantSaplingListener.GrowthMethod method, Player player, boolean bonemeal, ActiveTreeSettings active) {
        return grow(growth, method, player, bonemeal, active, null);
    }

    boolean grow(GiantSaplingListener.Growth growth, GiantSaplingListener.GrowthMethod method, Player player, boolean bonemeal, ActiveTreeSettings active, PendingPlayerGrowth attempt) {
        TreeSettings current = active.settings();
        World world = growth.world();
        GrowthPlanting.Planted selected = null;
        if (listener.plugin.plantings() != null) for (StructurePos pos : growth.saplings()) {
            if (!world.isChunkLoaded(pos.x() >> 4, pos.z() >> 4)) return false;
            GrowthPlanting.Planted tag = listener.plugin.plantings().at(world.getBlockAt(pos.x(), pos.y(), pos.z()));
            if (tag == null) continue;
            if (tag.spec().species() != growth.species()
                    || !tag.spec().growthClass().name().equals(growth.growthClass().name())
                    || (selected != null && (!selected.owner().equals(tag.owner()) || !selected.spec().equals(tag.spec())))) {
                int side = tag.spec().growthClass().side;
                if (player != null) listener.plugin.message(player, "growth.footprint", "side", side, "fillers", side * side - 1);
                return false;
            }
            if (listener.plugin.gardens() != null && listener.plugin.gardens().full()) {
                listener.plugin.message(player, "garden.registry-full");
                return false;
            }
            selected = tag;
        }
        BufferedTreeAccess plan = new BufferedTreeAccess(BufferedTreeAccess.BlockSource.of(world),
                Set.copyOf(growth.saplings()));
        for (StructurePos sapling : growth.saplings()) {
            plan.setType(sapling.x(), sapling.y(), sapling.z(), Material.AIR);
        }
        StructurePos anchor = new StructurePos((int) Math.floor(growth.centerX()), growth.y(),
                (int) Math.floor(growth.centerZ()));
        long seed = world.getSeed()
                ^ (anchor.x() * 341873128712L)
                ^ (anchor.z() * 132897987541L)
                ^ growth.seedSalt()
                ^ (world.getGameTime() * growth.timeFactor());
        Random random = new Random(seed);
        BiomeGrowthProfiles.Profile profile = growth.profiled() && !active.biomeProfiles().isEmpty()
                ? active.biomeProfiles().forBiome(
                PaperCompat.key(world.getBiome(anchor.x(), anchor.y(), anchor.z()))) : null;
        if (selected != null) profile = new BiomeGrowthProfiles.Profile(1.0, 1.0,
                BiomeGrowthProfiles.CrownForm.valueOf(selected.spec().crownForm().name()), null);
        int worldFormWidth = GiantSaplingListener.worldFormWidth(growth, current, world.getSeed(), profile);
        if (worldFormWidth > 0) {
            growWorldForm(plan, growth, worldFormWidth, current, world.getSeed());
        } else {
            TreeGenerator builder = profile == null
                    ? listener.plugin.core().structureGenerator().tree(plan, random, growth.species())
                    : CoreTreeProfiles.tree(listener.plugin.core(), plan, random, growth.species(), profile);
            growth.build().build(plan, builder, current);
        }
        double crownScale = method.crownScale(current);
        if (growth.profiled() && crownScale != 1.0) {
            int width = (int) Math.sqrt(growth.saplings().size());
            listener.catalystCrown.expand(listener.plugin.core().structureGenerator(), plan, growth.key().x(), growth.key().z(),
                    width, crownScale, () -> listener.plugin.getLogger().info(
                            listener.plugin.lang().plain(Bukkit.getConsoleSender(), "growth.crown-scale-unavailable")));
        }

        if (growth.species() == TreeSpecies.SPRUCE
                && growth.growthClass() != CoalGrowthCosts.GrowthClass.NORMAL
                && growth.growthClass() != CoalGrowthCosts.GrowthClass.HEDGE
                && plan.changes().values().stream().anyMatch(change -> change.material() == Material.SPRUCE_LOG)) {
            int radius = switch (growth.growthClass()) {
                case COLOSSAL -> 8;
                case GIANT -> 6;
                default -> 4;
            };
            SpruceGround.decorate(plan, anchor, radius, seed, current, world::getTemperature);
        }
        decorateTrunk(plan, growth, current, worldFormWidth > 0
                ? WorldForm.seed(world.getSeed(), growth.key().x(), growth.key().y(), growth.key().z()) : seed);

        List<BlockState> states = new ArrayList<>();
        for (Map.Entry<StructurePos, BufferedTreeAccess.Planned> entry : plan.changes().entrySet()) {
            StructurePos position = entry.getKey();
            BufferedTreeAccess.Planned change = entry.getValue();
            if (change.data() == null && change.material() == plan.original(position)) {
                continue;
            }
            BlockState state = world.getBlockAt(position.x(), position.y(), position.z()).getState();
            if (change.data() != null) {
                state.setBlockData(change.data());
            } else {
                state.setType(change.material());
            }
            states.add(state);
        }
        if (states.isEmpty()) {
            return false;
        }
        StructurePos origin = growth.saplings().getFirst();
        StructureGrowEvent event = new StructureGrowEvent(new Location(world, origin.x(), origin.y(), origin.z()),
                growth.treeType(), bonemeal, player, states);
        listener.firingOwnGrowEvent = true;
        try {
            Bukkit.getPluginManager().callEvent(event);
        } finally {
            listener.firingOwnGrowEvent = false;
        }
        if (event.isCancelled() || event.getBlocks().isEmpty()) {
            if (attempt != null && (attempt.refund.item() != null || attempt.refund.experience() > 0)) attempt.denied = true;
            else if (player != null) listener.plugin.actionBar(player, "growth.not-allowed");
            return false;
        }

        TrackingWorldTreeAccess applied = new TrackingWorldTreeAccess(world);
        int committedBlocks = 0;
        List<Block> committedTreeBlocks = new ArrayList<>();
        for (BlockState state : event.getBlocks()) {
            if (!world.equals(state.getWorld()) || !world.isChunkLoaded(state.getX() >> 4, state.getZ() >> 4)) {
                continue;
            }
            StructurePos position = new StructurePos(state.getX(), state.getY(), state.getZ());
            try {
                if (state.update(true, false)) {
                    applied.markChanged(position);
                    committedTreeBlocks.add(world.getBlockAt(state.getX(), state.getY(), state.getZ()));
                    committedBlocks++;
                }
            } catch (RuntimeException | LinkageError failure) {
                listener.plugin.debug().mid("[CustomTrees] A planned tree block could not be applied: " + failure);
            }
        }
        if (committedBlocks == 0) {
            if (player != null) listener.plugin.actionBar(player, "growth.not-allowed");
            return false;
        }
        try {
            finishGrowth(world, growth.species(), applied, random, current, method, growth.protectedByDefault());
        } catch (RuntimeException | LinkageError failure) {
            // Blocks are already committed, so follow-up failures must not refund their catalyst or XP.
            listener.plugin.debug().mid("[CustomTrees] Tree follow-up failed after placement: " + failure);
        }
        if (listener.plugin.fireGuard() != null) listener.plugin.fireGuard().markAll(committedTreeBlocks);
        // 1.53.0: a colossal (5x5) tree keeps fire out for as long as it stands
        if (growth.growthClass() == CoalGrowthCosts.GrowthClass.COLOSSAL && GiantSaplingListener.protectedGrowth(method, growth.protectedByDefault()) && listener.plugin.fireRegions() != null) {
            try {
                List<Long> base = new ArrayList<>();
                for (StructurePos s : growth.saplings()) base.add(MasterRegistry.pos(s.x(), s.y(), s.z()));
                listener.plugin.fireRegions().grown("colossal", world, growth.species().name().toLowerCase(java.util.Locale.ROOT), committedTreeBlocks, base);
            } catch (RuntimeException | LinkageError failure) { listener.plugin.debug().mid("[CustomTrees] Fire region failed: " + failure); }
        }
        if (listener.plugin.plantings() != null) for (StructurePos pos : growth.saplings()) {
            if (world.isChunkLoaded(pos.x() >> 4, pos.z() >> 4)
                    && world.getBlockAt(pos.x(), pos.y(), pos.z()).getType() != growth.species().sapling)
                listener.plugin.plantings().remove(world.getBlockAt(pos.x(), pos.y(), pos.z()));
        }
        if (selected != null && listener.plugin.gardens() != null) listener.plugin.gardens().register(selected.owner(), committedTreeBlocks);
        growth.counter().run();
        listener.speciesTreesGrown.get(growth.species()).increment();
        if (player == null && selected != null && listener.plugin.herbarium() != null) {
            Player planter = Bukkit.getPlayer(selected.owner());
            if (planter == null && selected.collector())
                listener.plugin.herbarium().offlineGrowth(selected.owner(), null, Herbarium.Plant.of(growth.species().sapling), Herbarium.Stage.of(growth.growthClass()));
            else if (planter != null) listener.plugin.herbarium().grown(planter, Herbarium.Plant.of(growth.species().sapling),
                    Herbarium.Stage.of(growth.growthClass()), false);
        }
        if (player != null && listener.plugin.herbarium() != null) {
            try {
                Herbarium.Plant plant = Herbarium.Plant.of(growth.species().sapling);
                Herbarium.Stage stage = Herbarium.Stage.of(growth.growthClass());
                if (HerbariumFeature.countsAsGiant(plant, stage)) listener.plugin.herbarium().giantGrown(player);
                listener.plugin.herbarium().grown(player, plant, stage, method == GiantSaplingListener.GrowthMethod.GLOWSTONE);
            } catch (RuntimeException | LinkageError failure) {
                listener.plugin.debug().mid("[CustomTrees] Herbarium update failed: " + failure);
            }
        }
        try {
            listener.effects.play(world, growth.centerX(), growth.y(), growth.centerZ(), growth.particles(), growth.pitch());
        } catch (RuntimeException | LinkageError failure) {
            listener.plugin.debug().mid("[CustomTrees] Growth effect failed after placement: " + failure);
        }
        return true;
    }

    void finishGrowth(World world, TreeSpecies species, TrackingWorldTreeAccess access,
            Random random, TreeSettings settings, GiantSaplingListener.GrowthMethod method,
            boolean protectedByDefault) {
        if (method == GiantSaplingListener.GrowthMethod.GLOWSTONE) {
            int placed = listener.plugin.core().structureGenerator().decorateGlowstone(access,
                    Set.copyOf(access.changedPositions()), species, random,
                    settings.glowstoneLeavesPerBlock(), settings.glowstoneMaxBlocks(),
                    settings.glowstoneDarkLightLevel());
            listener.glowstoneBlocksPlaced.add(placed);
            listener.glowstoneGuard.track(world, access.glowstonePositions());
            listener.glowstoneTreesGrown.increment();
        } else if (method == GiantSaplingListener.GrowthMethod.COAL) {
            listener.coalTreesGrown.increment();
        }
        boolean protectLogs = GiantSaplingListener.protectedGrowth(method, protectedByDefault);
        List<StructurePos> toLog = new ArrayList<>(access.glowstonePositions());
        if (protectLogs) {
            for (StructurePos position : access.changedPositions()) {
                if (TreeSpecies.isLog(access.getType(position.x(), position.y(), position.z()))) {
                    toLog.add(position);
                }
            }
        }
        if (!toLog.isEmpty()) {
            StructurePos first = toLog.getFirst();
            CustomTreesPlugin.tasks(listener.plugin).regionLater(new org.bukkit.Location(world, first.x(), first.y(), first.z()), GiantSaplingListener.COREPROTECT_LOG_DELAY_TICKS,
                    () -> listener.coreProtect.logPlacements(world, toLog));
        }
    }

    void playGrowthEffects(World world, double x, int y, double z, int particles, float pitch) {
        listener.plugin.core().particle().spawn(Particle.HAPPY_VILLAGER, new Location(world, x, y + 2.0, z),
                particles, 1.5, 2.0, 1.5, 0.05, null);
        world.playSound(new Location(world, x, y + 1.0, z),
                Sound.ITEM_BONE_MEAL_USE, 1.0f, pitch);
    }

    /**
     * Creaking hearts (pale oak) and cocoa (jungle) planned into the tree before the grow event, so claim plugins see
     * and filter them with the tree. {@code shapeSeed} is fixed by place for world forms (the same square grows the same
     * hearts), otherwise it changes with the game time like the shape.
     */
    void decorateTrunk(BufferedTreeAccess plan, GiantSaplingListener.Growth growth, TreeSettings current, long shapeSeed) {
        int width = GiantTrunks.trunkWidth(growth.growthClass(), growth.saplings().size());
        if (width == 0) return;
        try {
            GiantSaplingListener.TreeKey key = growth.key();
            TreeExtras.decorate(plan.extrasView(), List.copyOf(plan.changes().keySet()),
                    new TreeExtras.Trunk(key.x(), key.z(), width, growth.y()), growth.species().log, true,
                    current.extras(), new Random(TreeExtras.seed(shapeSeed)), 0, plan.extrasWriter());
        } catch (RuntimeException | LinkageError failure) {
            listener.plugin.debug().mid("[CustomTrees] Trunk decoration skipped: " + failure);
        }
    }

    /**
     * A tree CustomTrees leaves to vanilla (custom growth off, no room for the custom shape, no permission): hearts go
     * into its pale oak trunk through the same grow event, replacing logs vanilla already planned. Vanilla's own cocoa
     * on small jungle trees stays as it is.
     */
    void decorateVanillaTree(StructureGrowEvent event, TreeSettings settings) {
        if (settings == null || PaperCompat.CREAKING_HEART == null) return;
        Location location = event.getLocation();
        World world = location.getWorld();
        if (world == null || !settings.enables(world.getName(), world.getEnvironment())) return;
        try {
            Map<StructurePos, BlockState> states = new HashMap<>();
            for (BlockState state : event.getBlocks()) {
                if (world.equals(state.getWorld())) states.put(new StructurePos(state.getX(), state.getY(), state.getZ()), state);
            }
            int footY = location.getBlockY();
            int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
            Material wood = null;
            for (Map.Entry<StructurePos, BlockState> entry : states.entrySet()) {
                StructurePos pos = entry.getKey();
                if (pos.y() != footY || !TreeExtras.paleWood(entry.getValue().getType())) continue;
                if (Math.abs(pos.x() - location.getBlockX()) > 1 || Math.abs(pos.z() - location.getBlockZ()) > 1) continue;
                wood = entry.getValue().getType();
                minX = Math.min(minX, pos.x()); maxX = Math.max(maxX, pos.x());
                minZ = Math.min(minZ, pos.z()); maxZ = Math.max(maxZ, pos.z());
            }
            if (wood == null) return;
            int width = Math.max(maxX - minX, maxZ - minZ) + 1;
            TreeExtras.View view = new TreeExtras.View() {
                @Override public Material type(int x, int y, int z) {
                    BlockState state = states.get(new StructurePos(x, y, z));
                    if (state != null) return state.getType();
                    return world.isChunkLoaded(x >> 4, z >> 4) ? world.getBlockAt(x, y, z).getType() : Material.BARRIER;
                }

                @Override public boolean own(int x, int y, int z) { return states.containsKey(new StructurePos(x, y, z)); }

                @Override public boolean upright(int x, int y, int z) {
                    BlockState state = states.get(new StructurePos(x, y, z));
                    return state != null && (!(state.getBlockData() instanceof org.bukkit.block.data.Orientable orientable)
                            || orientable.getAxis() == org.bukkit.Axis.Y);
                }
            };
            long seed = world.getSeed() ^ (minX * 341873128712L) ^ (minZ * 132897987541L) ^ world.getGameTime();
            TreeExtras.decorate(view, List.copyOf(states.keySet()), new TreeExtras.Trunk(minX, minZ, width, footY), wood,
                    true, settings.extras(), new Random(TreeExtras.seed(seed)), 0, new TreeExtras.Writer() {
                        @Override public void put(StructurePos pos, BlockData data) {
                            BlockState state = states.get(pos);
                            if (state != null) state.setBlockData(data);
                        }

                        @Override public void clear(StructurePos pos) { }
                    });
        } catch (RuntimeException | LinkageError failure) {
            listener.plugin.debug().mid("[CustomTrees] Hearts for a vanilla tree skipped: " + failure);
        }
    }

    /** Plans the world form into the buffer: same size settings, height bonus and free-block rules as the giants. */
    void growWorldForm(BufferedTreeAccess plan, GiantSaplingListener.Growth growth, int width, TreeSettings current, long worldSeed) {
        GiantSaplingListener.TreeKey key = growth.key();
        boolean giant = width == 3;
        int bonus = listener.plugin.core().structureGenerator().heightBonus(growth.species(), width);
        Map<StructurePos, Material> blocks = WorldForm.plan(growth.species(), width,
                WorldForm.seed(worldSeed, key.x(), key.y(), key.z()),
                giant ? current.giantMinHeight() : current.colossalMinHeight(),
                giant ? current.giantMaxHeight() : current.colossalMaxHeight(),
                giant ? current.giantCanopyRadius() : current.colossalCanopyRadius(), bonus);
        WorldForm.place(plan, blocks, new StructurePos(key.x(), key.y(), key.z()));
    }

    /** Horizontal reach of the world form this square would grow (from the square's edge), or 0 for the usual shapes. */
    int worldFormReach(GiantSaplingListener.Growth growth, TreeSettings settings, int width, long worldSeed) {
        if (GiantSaplingListener.worldFormWidth(growth, settings, worldSeed, null) != width) return 0;
        GiantSaplingListener.TreeKey key = growth.key();
        boolean giant = width == 3;
        int reach = 0;
        for (StructurePos pos : WorldForm.plan(growth.species(), width, WorldForm.seed(worldSeed, key.x(), key.y(), key.z()),
                giant ? settings.giantMinHeight() : settings.colossalMinHeight(),
                giant ? settings.giantMaxHeight() : settings.colossalMaxHeight(),
                giant ? settings.giantCanopyRadius() : settings.colossalCanopyRadius(),
                listener.plugin.core().structureGenerator().heightBonus(growth.species(), width)).keySet()) {
            reach = Math.max(reach, Math.max(Math.max(-pos.x(), pos.x() - width + 1), Math.max(-pos.z(), pos.z() - width + 1)));
        }
        return reach;
    }}
