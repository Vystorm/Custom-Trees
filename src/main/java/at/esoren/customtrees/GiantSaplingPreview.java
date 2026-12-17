package at.esoren.customtrees;

import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructurePos;
import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.TreeSpecies;
import Vystorm.vystorm_core.region.RegionShape;

import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;

/** The growth preview of giant saplings: which pattern a sapling square forms, whether there is room, and the particle outline shown to the player. Runs on the player's thread (Folia: the sapling's region). */
final class GiantSaplingPreview {
    private final GiantSaplingListener listener;

    GiantSaplingPreview(GiantSaplingListener listener) { this.listener = listener; }

    void preview(Player player, Block clicked, TreeSpecies species, TreeSettings settings) {
        listener.previewPatternUnverified = false;
        GiantSaplingListener.PreviewPlan plan = previewPlan(clicked, species, settings);
        if (plan == null) {
            listener.plugin.message(player, listener.previewPatternUnverified
                    ? "growth.preview-pattern-unverified" : "growth.preview-no-pattern");
            return;
        }
        ActiveTreeSettings active = GiantSaplingListener.currentActive(listener);
        if (active != null && !active.biomeProfiles().isEmpty()) {
            GiantSaplingListener.Growth candidate = plan.growth();
            int anchorX = (int) Math.floor(candidate.centerX());
            int anchorZ = (int) Math.floor(candidate.centerZ());
            BiomeGrowthProfiles.Profile profile = clicked.getWorld().isChunkLoaded(anchorX >> 4, anchorZ >> 4)
                    ? active.biomeProfiles().forBiome(PaperCompat.key(clicked.getWorld().getBiome(anchorX, candidate.y(), anchorZ))) : null;
            if (profile != null && plan.growth().profiled()) {
                int height = (int) Math.ceil(plan.clearanceHeight() * Math.max(1.0, profile.heightScale()));
                int radius = Math.min(40, (int) Math.ceil(plan.radius() * Math.max(1.0, profile.crownScale())));
                plan = new GiantSaplingListener.PreviewPlan(plan.growth(), plan.pattern(), height, radius,
                        previewClearance(plan.growth(), height));
            }
        }
        GiantSaplingListener.Growth previewGrowth = plan.growth();
        List<StructurePos> members = previewGrowth.saplings();
        boolean soil = members.stream().allMatch(position -> GeneratedTreeScanner.SOILS.contains(
                previewGrowth.world().getBlockAt(position.x(), position.y() - 1, position.z()).getType()));
        boolean protectedArea = intersectsProtectedPreview(plan);
        showPreviewParticles(player, plan);
        String speciesName = listener.plugin.localized(player, "web.ui.species."
                + species.name().toLowerCase(Locale.ROOT));
        listener.plugin.actionBar(player, "growth.preview",
                "certainty", listener.plugin.localized(player, listener.previewPatternUnverified
                        ? "growth.preview-confidence-unverified" : "growth.preview-confidence-detected"),
                "formation", listener.plugin.localized(player,
                "growth.preview-pattern." + plan.pattern()), "species", speciesName,
                "ground", listener.plugin.localized(player, soil ? "growth.preview-ground-ok" : "growth.preview-ground-bad"),
                "space", listener.plugin.localized(player, switch (plan.space()) {
                    case CLEAR -> "growth.preview-space-ok";
                    case BLOCKED -> "growth.preview-space-bad";
                    case UNLOADED -> "growth.preview-space-unloaded";
                }),
                "protection", listener.plugin.localized(player,
                        protectedArea ? "growth.preview-protected" : "growth.preview-unprotected"));

    }

    GiantSaplingListener.PreviewPlan previewPlan(Block clicked, TreeSpecies species, TreeSettings settings) {
        World world = clicked.getWorld();
        GiantSaplingListener.ColossalGrid colossal = previewFindColossalGrid(clicked, species);
        if (settings.colossalSaplings() && colossal != null) {
            int height = settings.colossalMaxHeight()
                    + listener.plugin.core().structureGenerator().heightBonus(species, 5);
            GiantSaplingListener.Growth growth = GiantSaplingListener.colossalGrowth(listener, colossal);
            int radius = Math.max(settings.colossalCanopyRadius(), GiantSaplingListener.worldFormReach(listener, growth, settings, 5, world.getSeed()));
            return new GiantSaplingListener.PreviewPlan(growth, "colossal", height, radius, previewClearance(growth, height));
        }
        GiantSaplingListener.GiantGrid giant = previewFindGrid(clicked, species);
        if (settings.giantSaplings() && giant != null) {
            int height = settings.giantMaxHeight() + listener.plugin.core().structureGenerator().heightBonus(species, 3);
            GiantSaplingListener.Growth growth = GiantSaplingListener.giantGrowth(listener, giant);
            int radius = Math.max(settings.giantCanopyRadius(), GiantSaplingListener.worldFormReach(listener, growth, settings, 3, world.getSeed()));
            return new GiantSaplingListener.PreviewPlan(growth, "giant", height, radius, previewClearance(growth, height));
        }
        if (settings.customPlayerGrownTrees()) {
            GiantSaplingListener.SaplingPlan square = previewFindSquare(clicked, species, 2);
            if (square != null) {
                int height = species.maxHeight + 10 + listener.plugin.core().structureGenerator().heightBonus(species, 2);
                GiantSaplingListener.Growth growth = GiantSaplingListener.customGrowth(listener, square);
                return new GiantSaplingListener.PreviewPlan(growth, "square", height, Math.max(2, height / 2),
                        previewClearance(growth, height));
            }
            GiantSaplingListener.ConnectedPlan connected = settings.connectedShrubsAndHedges()
                    ? previewFindConnectedPlan(clicked, species, settings.mixedHedges()) : null;
            if (connected != null) {
                boolean hedge = connected.members().size() >= GiantSaplingListener.HEDGE_MIN_LENGTH;
                GiantSaplingListener.Growth growth = GiantSaplingListener.connectedGrowth(listener, connected);
                return new GiantSaplingListener.PreviewPlan(growth, hedge ? "hedge" : "shrub", 5, 0,
                        previewClearance(growth, 5));
            }
            GiantSaplingListener.SaplingPlan single = SaplingPatterns.singlePlan(clicked, species);
            int height = species.maxHeight + listener.plugin.core().structureGenerator().heightBonus(species, 1);
            GiantSaplingListener.Growth growth = GiantSaplingListener.customGrowth(listener, single);
            return new GiantSaplingListener.PreviewPlan(growth, "single", height, Math.max(2, height / 2),
                    previewClearance(growth, height));
        }
        return null;
    }

    GiantSaplingListener.ColossalGrid previewFindColossalGrid(Block member, TreeSpecies species) {
        for (int offsetX = 0; offsetX < 5; offsetX++) {
            for (int offsetZ = 0; offsetZ < 5; offsetZ++) {
                int x = member.getX() - offsetX, z = member.getZ() - offsetZ, y = member.getY();
                if (previewSquareMatches(member.getWorld(), x, y, z, species, 5)) {
                    return new GiantSaplingListener.ColossalGrid(member.getWorld(), x, y, z, species);
                }
            }
        }
        return null;
    }

    GiantSaplingListener.GiantGrid previewFindGrid(Block member, TreeSpecies species) {
        for (int offsetX = 0; offsetX < 3; offsetX++) {
            for (int offsetZ = 0; offsetZ < 3; offsetZ++) {
                int x = member.getX() - offsetX, z = member.getZ() - offsetZ, y = member.getY();
                if (previewSquareMatches(member.getWorld(), x, y, z, species, 3)) {
                    return new GiantSaplingListener.GiantGrid(member.getWorld(), x, y, z, species);
                }
            }
        }
        return null;
    }

    GiantSaplingListener.SaplingPlan previewFindSquare(Block member, TreeSpecies species, int width) {
        for (int offsetX = 0; offsetX < width; offsetX++) {
            for (int offsetZ = 0; offsetZ < width; offsetZ++) {
                int x = member.getX() - offsetX, z = member.getZ() - offsetZ, y = member.getY();
                if (previewSquareMatches(member.getWorld(), x, y, z, species, width)) {
                    return new GiantSaplingListener.SaplingPlan(member.getWorld(), x, y, z, species, width);
                }
            }
        }
        return null;
    }

    boolean previewSquareMatches(World world, int x, int y, int z, TreeSpecies species, int width) {
        for (int dx = 0; dx < width; dx++) {
            for (int dz = 0; dz < width; dz++) {
                if (!world.isChunkLoaded((x + dx) >> 4, (z + dz) >> 4)) {
                    listener.previewPatternUnverified = true;
                    return false;
                }
                if (world.getBlockAt(x + dx, y, z + dz).getType() != species.sapling) return false;
            }
        }
        return true;
    }

    GiantSaplingListener.ConnectedPlan previewFindConnectedPlan(Block member, TreeSpecies species, boolean allowMixed) {
        World world = member.getWorld();
        StructurePos first = new StructurePos(member.getX(), member.getY(), member.getZ());
        Set<StructurePos> members = new HashSet<>();
        Map<StructurePos, TreeSpecies> memberSpecies = new HashMap<>();
        ArrayDeque<StructurePos> queue = new ArrayDeque<>();
        members.add(first);
        memberSpecies.put(first, species);
        queue.add(first);
        while (!queue.isEmpty()) {
            StructurePos current = queue.removeFirst();
            for (int[] direction : GiantSaplingListener.HEDGE_NEIGHBORS) {
                StructurePos neighbor = current.add(direction[0], 0, direction[1]);
                if (members.contains(neighbor)) continue;
                if (!world.isChunkLoaded(neighbor.x() >> 4, neighbor.z() >> 4)) {
                    listener.previewPatternUnverified = true;
                    continue;
                }
                TreeSpecies neighborSpecies = TreeSpecies.fromSapling(
                        world.getBlockAt(neighbor.x(), neighbor.y(), neighbor.z()).getType());
                if (neighborSpecies == null || (!allowMixed && neighborSpecies != species)) continue;
                if (members.size() >= GiantSaplingListener.MAX_CONNECTED_SAPLINGS) return null;
                members.add(neighbor);
                memberSpecies.put(neighbor, neighborSpecies);
                queue.addLast(neighbor);
            }
        }
        if (members.size() < 2) return null;
        List<StructurePos> ordered = members.stream()
                .sorted(Comparator.comparingInt(StructurePos::x).thenComparingInt(StructurePos::z)).toList();
        Map<StructurePos, TreeSpecies> snapshot = Map.copyOf(memberSpecies);
        boolean mixed = snapshot.values().stream().distinct().limit(2).count() > 1;
        if (mixed && ordered.size() < GiantSaplingListener.HEDGE_MIN_LENGTH) return previewFindConnectedPlan(member, species, false);
        return new GiantSaplingListener.ConnectedPlan(world, member.getY(), snapshot.get(ordered.getFirst()), ordered,
                snapshot, mixed, allowMixed);
    }

    GiantSaplingListener.SpaceState previewClearance(GiantSaplingListener.Growth growth, int height) {
        World world = growth.world();
        int top = growth.y() + height;
        if (top >= world.getMaxHeight()) return GiantSaplingListener.SpaceState.BLOCKED;
        BufferedTreeAccess access = new BufferedTreeAccess(BufferedTreeAccess.BlockSource.of(world),
                Set.copyOf(growth.saplings()));
        for (StructurePos sapling : growth.saplings()) {
            for (int y = growth.y() + 1; y <= top; y++) {
                if (!world.isChunkLoaded(sapling.x() >> 4, sapling.z() >> 4)) return GiantSaplingListener.SpaceState.UNLOADED;
                if (!access.isWritable(sapling.x(), y, sapling.z())) {
                    return GiantSaplingListener.SpaceState.BLOCKED;
                }
            }
        }
        return GiantSaplingListener.SpaceState.CLEAR;
    }

    boolean intersectsProtectedPreview(GiantSaplingListener.PreviewPlan plan) {
        GiantSaplingListener.Growth growth = plan.growth();
        int minX = growth.saplings().stream().mapToInt(StructurePos::x).min().orElse(growth.key().x());
        int maxX = growth.saplings().stream().mapToInt(StructurePos::x).max().orElse(growth.key().x());
        int minZ = growth.saplings().stream().mapToInt(StructurePos::z).min().orElse(growth.key().z());
        int maxZ = growth.saplings().stream().mapToInt(StructurePos::z).max().orElse(growth.key().z());
        minX -= plan.radius(); maxX += plan.radius(); minZ -= plan.radius(); maxZ += plan.radius();
        int bottom = growth.y();
        int top = Math.min(growth.world().getMaxHeight() - 1, growth.y() + plan.clearanceHeight());
        List<RegionShape> shapes = ProtectedRegions.within(listener.plugin.core().area().regions(), growth.world().getUID(), minX, minZ, maxX, maxZ);
        for (RegionShape shape : shapes) {
            int y = Math.max(bottom, shape.minY());
            if (y > top || shape.maxY() < bottom) continue;
            int x0 = Math.max(minX, shape.minX()), x1 = Math.min(maxX, shape.maxX());
            int z0 = Math.max(minZ, shape.minZ()), z1 = Math.min(maxZ, shape.maxZ());
            for (int x = x0; x <= x1; x++) {
                for (int z = z0; z <= z1; z++) {
                    if (ProtectedRegions.contains(shapes, growth.world().getUID(), x, y, z)) return true;
                }
            }
        }
        return false;
    }

    /** Shows the sapling pattern and clearance box only to the requesting player; maximum 200 particles. */
    void showPreviewParticles(Player player, GiantSaplingListener.PreviewPlan plan) {
        GiantSaplingListener.Growth growth = plan.growth();
        for (StructurePos sapling : growth.saplings()) {
            player.spawnParticle(Particle.HAPPY_VILLAGER,
                    sapling.x() + 0.5, sapling.y() + 0.15, sapling.z() + 0.5, 1, 0, 0, 0, 0);
        }
        int minX = growth.saplings().stream().mapToInt(StructurePos::x).min().orElse(growth.key().x()) - plan.radius();
        int maxX = growth.saplings().stream().mapToInt(StructurePos::x).max().orElse(growth.key().x()) + plan.radius();
        int minZ = growth.saplings().stream().mapToInt(StructurePos::z).min().orElse(growth.key().z()) - plan.radius();
        int maxZ = growth.saplings().stream().mapToInt(StructurePos::z).max().orElse(growth.key().z()) + plan.radius();
        int samples = Math.min(18, Math.max(1, plan.clearanceHeight()));
        int height = Math.max(1, plan.clearanceHeight());
        int[][] corners = {{minX, minZ}, {minX, maxZ}, {maxX, minZ}, {maxX, maxZ}};
        for (int[] corner : corners) {
            for (int sample = 0; sample < samples; sample++) {
                int y = growth.y() + 1 + (samples == 1 ? 0 : (height - 1) * sample / (samples - 1));
                if (y >= growth.world().getMaxHeight()) continue;
                player.spawnParticle(Particle.END_ROD, corner[0] + 0.5, y + 0.5, corner[1] + 0.5,
                        1, 0, 0, 0, 0);
            }
        }
    }}
