package at.esoren.customtrees;

import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructureAccess;
import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructurePos;
import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.TreeGenerator;
import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.TreeSpecies;
import Vystorm.vystorm_core.region.RegionShape;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.TreeType;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockGrowEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.StructureGrowEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import at.esoren.customtrees.GiantSaplingListener.SaplingPlan;
import at.esoren.customtrees.GiantSaplingListener.GiantGrid;
import at.esoren.customtrees.GiantSaplingListener.ColossalGrid;
import at.esoren.customtrees.GiantSaplingListener.ConnectedPlan;

/** Finds the sapling patterns a bone meal click can grow: single, 2x2, connected plans, giant and colossal grids. Server thread only (reads blocks). */
final class SaplingPatterns {
    private SaplingPatterns() {}

    static SaplingPlan singlePlan(Block member, TreeSpecies species) {
        return new SaplingPlan(member.getWorld(), member.getX(), member.getY(), member.getZ(), species, 1);
    }

    static SaplingPlan findTwoByTwo(Block member, TreeSpecies species) {
        int y = member.getY();
        World world = member.getWorld();
        for (int offsetX = 0; offsetX < 2; offsetX++) {
            for (int offsetZ = 0; offsetZ < 2; offsetZ++) {
                int originX = member.getX() - offsetX;
                int originZ = member.getZ() - offsetZ;
                SaplingPlan plan = new SaplingPlan(world, originX, y, originZ, species, 2);
                if (matches(plan)) {
                    return plan;
                }
            }
        }
        return null;
    }

    static boolean matches(SaplingPlan plan) {
        for (int dx = 0; dx < plan.width(); dx++) {
            for (int dz = 0; dz < plan.width(); dz++) {
                if (!saplingAt(plan.world(), plan.x() + dx, plan.y(), plan.z() + dz, plan.species())) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean saplingAt(World world, int x, int y, int z, TreeSpecies species) {
        return world.isChunkLoaded(x >> 4, z >> 4) && world.getBlockAt(x, y, z).getType() == species.sapling;
    }

    /** The clicked block's own chunk is already loaded. Probe neighbouring chunks before reading them. */
    private static boolean saplingNear(Block member, int x, int y, int z, TreeSpecies species) {
        World world = member.getWorld();
        if ((x >> 4) == (member.getX() >> 4) && (z >> 4) == (member.getZ() >> 4))
            return world.getBlockAt(x, y, z).getType() == species.sapling;
        return saplingAt(world, x, y, z, species);
    }

    static ConnectedPlan findConnectedPlan(Block member, TreeSpecies species) {
        return findConnectedPlan(member, species, false);
    }

    static ConnectedPlan findConnectedPlan(Block member, TreeSpecies species, boolean allowMixed) {
        World world = member.getWorld();
        StructurePos first = new StructurePos(member.getX(), member.getY(), member.getZ());
        Set<StructurePos> members = new HashSet<>();
        Map<StructurePos, TreeSpecies> memberSpecies = new HashMap<>();
        ArrayDeque<StructurePos> pendingMembers = new ArrayDeque<>();
        members.add(first);
        memberSpecies.put(first, species);
        pendingMembers.add(first);
        while (!pendingMembers.isEmpty()) {
            StructurePos current = pendingMembers.removeFirst();
            for (int[] direction : GiantSaplingListener.HEDGE_NEIGHBORS) {
                StructurePos neighbor = current.add(direction[0], 0, direction[1]);
                if (!members.contains(neighbor) && world.isChunkLoaded(neighbor.x() >> 4, neighbor.z() >> 4)) {
                    TreeSpecies neighborSpecies = TreeSpecies.fromSapling(
                            world.getBlockAt(neighbor.x(), neighbor.y(), neighbor.z()).getType());
                    if (neighborSpecies == null || (!allowMixed && neighborSpecies != species)) continue;
                    if (members.size() >= GiantSaplingListener.MAX_CONNECTED_SAPLINGS) {
                        return null;
                    }
                    members.add(neighbor);
                    memberSpecies.put(neighbor, neighborSpecies);
                    pendingMembers.addLast(neighbor);
                }
            }
        }
        if (members.size() < 2) {
            return null;
        }
        List<StructurePos> ordered = members.stream()
                .sorted(Comparator.comparingInt(StructurePos::x).thenComparingInt(StructurePos::z))
                .toList();
        TreeSpecies anchorSpecies = memberSpecies.get(ordered.getFirst());
        Map<StructurePos, TreeSpecies> speciesSnapshot = Map.copyOf(memberSpecies);
        boolean isMixed = speciesSnapshot.values().stream().distinct().limit(2).count() > 1;
        return new ConnectedPlan(world, member.getY(), anchorSpecies, ordered,
                speciesSnapshot, isMixed, allowMixed);
    }

    static boolean matches(ConnectedPlan plan) {
        for (StructurePos position : plan.members()) {
            if (plan.world().getBlockAt(position.x(), position.y(), position.z()).getType()
                    != plan.memberSpecies().get(position).sapling) {
                return false;
            }
        }
        StructurePos anchor = plan.members().getFirst();
        ConnectedPlan current = findConnectedPlan(
                plan.world().getBlockAt(anchor.x(), anchor.y(), anchor.z()),
                plan.memberSpecies().get(anchor), plan.allowMixed());
        return current != null && current.members().equals(plan.members())
                && current.memberSpecies().equals(plan.memberSpecies());
    }

    static GiantGrid findGrid(Block member, TreeSpecies species) {
        int y = member.getY();
        World world = member.getWorld();
        for (int offsetX = 0; offsetX < 3; offsetX++) {
            for (int offsetZ = 0; offsetZ < 3; offsetZ++) {
                int originX = member.getX() - offsetX;
                int originZ = member.getZ() - offsetZ;
                boolean matches = true;
                for (int dx = 0; dx < 3 && matches; dx++) {
                    for (int dz = 0; dz < 3; dz++) {
                        if (!saplingNear(member, originX + dx, y, originZ + dz, species)) {
                            matches = false;
                            break;
                        }
                    }
                }
                if (matches) {
                    return new GiantGrid(world, originX, y, originZ, species);
                }
            }
        }
        return null;
    }

    static ColossalGrid findColossalGrid(Block member, TreeSpecies species) {
        int y = member.getY();
        World world = member.getWorld();
        for (int offsetX = 0; offsetX < 5; offsetX++) {
            for (int offsetZ = 0; offsetZ < 5; offsetZ++) {
                int originX = member.getX() - offsetX;
                int originZ = member.getZ() - offsetZ;
                boolean matches = true;
                for (int dx = 0; dx < 5 && matches; dx++) {
                    for (int dz = 0; dz < 5; dz++) {
                        if (!saplingNear(member, originX + dx, y, originZ + dz, species)) {
                            matches = false;
                            break;
                        }
                    }
                }
                if (matches) {
                    return new ColossalGrid(world, originX, y, originZ, species);
                }
            }
        }
        return null;
    }
}
