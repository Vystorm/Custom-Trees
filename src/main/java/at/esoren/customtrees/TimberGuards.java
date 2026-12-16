package at.esoren.customtrees;

import Vystorm.vystorm_core.region.Region;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.entity.Entity;

/** Small rules of the timber: concurrency caps, Core region rules, origin checks and display cleanup. */
final class TimberGuards {
    private TimberGuards() {}

    /** Scoreboard tag of every timber display entity (also non-persistent, so a crash never saves them). */
    static final String DISPLAY_TAG = "customtrees_timber";

    /** Why a wanted animated fall got or did not get a slot. */
    enum Slot {
        GRANTED,
        /** The player already has his limit of trees falling: his next tree comes down straight. */
        PLAYER_FULL,
        /** A kept old per-world cap ({@code falls-per-world}) is reached. */
        WORLD_FULL,
        /** The server-wide safety net is reached. */
        SERVER_FULL
    }

    /**
     * Slots for ANIMATED falls (display entities), counted per player who felled the tree, with a server-wide safety
     * net and an optional old per-world cap ({@code <= 0} = no own cap). A tree that finds no slot is not refused: it
     * comes down straight without displays. Server thread.
     */
    static final class Limits {
        private final Map<UUID, Integer> worlds = new HashMap<>();
        private final Map<UUID, Integer> players = new HashMap<>();
        private int total;

        /** Takes a slot when the player, the world and the server all have room; the player's own limit is checked first. */
        synchronized Slot acquire(UUID world, UUID player, int perWorld, int perPlayer, int server) {
            return acquire(world, player, perWorld, perPlayer, server, 1);
        }

        /**
         * Takes {@code units} (the tree's cost, see {@link TimberMath#fallUnits}) from the player's, the world's and the
         * server's room. A limit that is still empty always admits one tree, however big, so a giant can still fall
         * with animation when it alone costs more than the limit.
         */
        synchronized Slot acquire(UUID world, UUID player, int perWorld, int perPlayer, int server, int units) {
            int cost = Math.max(1, units);
            int mine = players.getOrDefault(player, 0), inWorld = worlds.getOrDefault(world, 0);
            if (perPlayer > 0 && mine > 0 && mine + cost > perPlayer) return Slot.PLAYER_FULL;
            if (perWorld > 0 && inWorld > 0 && inWorld + cost > perWorld) return Slot.WORLD_FULL;
            if (total > 0 && total + cost > server) return Slot.SERVER_FULL;
            worlds.merge(world, cost, Integer::sum);
            players.merge(player, cost, Integer::sum);
            total += cost;
            return Slot.GRANTED;
        }

        boolean tryAcquire(UUID world, UUID player, int perWorld, int perPlayer, int server) {
            return acquire(world, player, perWorld, perPlayer, server) == Slot.GRANTED;
        }

        synchronized void release(UUID world, UUID player) { release(world, player, 1); }

        /** Gives back the units a tree took (never below zero). */
        synchronized void release(UUID world, UUID player, int units) {
            int cost = Math.max(1, units);
            worlds.computeIfPresent(world, (key, count) -> count <= cost ? null : count - cost);
            players.computeIfPresent(player, (key, count) -> count <= cost ? null : count - cost);
            total = Math.max(0, total - cost);
        }

        /**
         * A wanted fall takes a slot under the player's limit {@code perPlayer} (then GRANTED, and the caller must
         * release it); without one the tree comes down straight (DROP) instead of being refused. Other modes need no slot.
         */
        synchronized Slot admit(TimberOptions.Mode wanted, UUID world, UUID player, int perPlayer, TimberOptions o) {
            return admit(wanted, world, player, perPlayer, o, 1);
        }

        /** As {@link #admit(TimberOptions.Mode, UUID, UUID, int, TimberOptions)} for a tree costing {@code units}. */
        synchronized Slot admit(TimberOptions.Mode wanted, UUID world, UUID player, int perPlayer, TimberOptions o, int units) {
            if (wanted != TimberOptions.Mode.FALL) return null;
            return acquire(world, player, o.fallsPerWorld(), perPlayer, o.maxFallingTrees(), units);
        }

        /** The mode a tree really comes down with, with the per-player limit from the options. */
        TimberOptions.Mode admit(TimberOptions.Mode wanted, UUID world, UUID player, TimberOptions o) {
            if (wanted != TimberOptions.Mode.FALL) return wanted;
            return admit(wanted, world, player, o.playerFallLimit(), o) == Slot.GRANTED ? TimberOptions.Mode.FALL : TimberOptions.Mode.DROP;
        }

        int active() { return total; }

        /** Animated falls in progress of one player. */
        int active(UUID player) { return players.getOrDefault(player, 0); }

        /** Players with animated falls in progress and their counts (a copy). */
        Map<UUID, Integer> perPlayer() { return Map.copyOf(players); }

        synchronized void clear() { worlds.clear(); players.clear(); total = 0; }
    }

    /**
     * Whether Core regions forbid the timber at a block. The regions containing the block are checked from the highest
     * priority down: an explicit {@code timber} flag decides; otherwise a region of a protected kind (spawn, arena,
     * market, dungeon, structure, ...) refuses. Cities and territories are left to their own plugin, which sees the
     * {@link TimberBreakEvent}.
     */
    static boolean regionDenies(List<Region> containing, List<String> protectedKinds) {
        if (containing.isEmpty()) return false;
        List<Region> sorted = containing.stream().sorted(Comparator.comparingInt(Region::priority).reversed()).toList();
        for (Region region : sorted) {
            var flag = region.flag("timber");
            if (flag.isPresent()) return !flag.get();
        }
        for (Region region : sorted) if (protectedKinds.contains(region.kind())) return true;
        return false;
    }

    /** What CoreProtect knows about the trunk: placed by a player, nothing (natural) or no answer. */
    enum History { PLAYER_PLACED, NATURAL, UNKNOWN }

    /**
     * Final decision on a scanned tree: logs a player placed are never felled (when the check is on); with
     * {@code only-generated-trees} the tree must be grown or generated by CustomTrees (marked blocks) or confirmed
     * natural by CoreProtect.
     */
    static boolean originAccepted(int markedBlocks, History history, boolean coreProtectCheck, boolean onlyGenerated) {
        if (coreProtectCheck && history == History.PLAYER_PLACED && markedBlocks == 0) return false;
        if (!onlyGenerated) return true;
        return markedBlocks > 0 || history == History.NATURAL;
    }

    /** Whether a CoreProtect user name is a real player (not "#tree", "#decay" or CustomTrees itself). */
    static boolean playerUser(String user) {
        return user != null && !user.isBlank() && !user.startsWith("#") && !user.equalsIgnoreCase("CustomTrees");
    }

    static boolean isTimberDisplay(Entity entity) {
        return entity != null && entity.getScoreboardTags().contains(DISPLAY_TAG);
    }

    /** Removes every timber display among the entities; returns how many were removed. */
    static int cleanup(Iterable<? extends Entity> entities) {
        int removed = 0;
        for (Entity entity : entities) {
            if (!isTimberDisplay(entity)) continue;
            entity.remove();
            removed++;
        }
        return removed;
    }
}
