package at.esoren.customtrees;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Which blocks belong to a tree that is coming down right now. Every block belongs to at most one running fell, so two
 * trees that fall at the same time never check, remove, show or drop the same block twice (adjacent crowns), and a log
 * of a tree that is already coming down never starts a second fell of it. Server thread.
 */
final class TimberClaims {
    /** The blocks of one running fell; the box lets lookups skip far-away trees. */
    static final class Claim {
        final Object owner;
        final UUID world;
        final Set<Long> positions;
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;

        private Claim(Object owner, UUID world, Collection<Long> positions) {
            this.owner = owner;
            this.world = world;
            this.positions = new HashSet<>(positions.size() * 2);
            for (long p : positions) add(p);
        }

        private void add(long p) {
            positions.add(p);
            int x = TimberScanner.x(p), z = TimberScanner.z(p);
            minX = Math.min(minX, x); maxX = Math.max(maxX, x);
            minZ = Math.min(minZ, z); maxZ = Math.max(maxZ, z);
        }

        boolean contains(UUID world, long p) {
            if (!this.world.equals(world)) return false;
            int x = TimberScanner.x(p), z = TimberScanner.z(p);
            return x >= minX && x <= maxX && z >= minZ && z <= maxZ && positions.contains(p);
        }
    }

    private final List<Claim> claims = new ArrayList<>();

    /** Whether a running fell owns this block. */
    synchronized boolean claimed(UUID world, long position) {
        for (Claim claim : claims) if (claim.contains(world, position)) return true;
        return false;
    }

    /** Whether any of the positions (the trunk of a newly scanned tree) belongs to a running fell. */
    synchronized boolean anyClaimed(UUID world, Collection<Long> positions) {
        if (claims.isEmpty()) return false;
        for (long p : positions) if (claimed(world, p)) return true;
        return false;
    }

    /** The positions no running fell owns, in their order. */
    synchronized List<Long> free(UUID world, List<Long> positions) {
        if (claims.isEmpty()) return positions;
        List<Long> free = new ArrayList<>(positions.size());
        for (long p : positions) if (!claimed(world, p)) free.add(p);
        return free.size() == positions.size() ? positions : free;
    }

    /** Takes the positions for {@code owner}; callers pass only {@link #free} positions. */
    synchronized void claim(Object owner, UUID world, Collection<Long> positions) {
        release(owner);
        claims.add(new Claim(owner, world, positions));
    }

    /** Keeps only {@code kept} for {@code owner} (blocks a protection refused go back to the world). */
    synchronized void shrink(Object owner, UUID world, Collection<Long> kept) {
        claim(owner, world, kept);
    }

    synchronized void release(Object owner) {
        claims.removeIf(claim -> claim.owner == owner);
    }

    synchronized int size() { return claims.size(); }

    synchronized void clear() { claims.clear(); }
}
