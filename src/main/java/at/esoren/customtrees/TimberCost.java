package at.esoren.customtrees;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Server-thread cost of the timber, per fell: what the chop ticks (checks, display spawn, block removal), each
 * animation tick and the landing took, and how many display changes went out (each one is a packet per player who
 * sees the display). The last fells are shown in {@code /customtrees status}, so an admin can see what a tree cost.
 */
final class TimberCost {
    /** Measured cost of one fell. */
    static final class Fell {
        String mode = "fall";
        int blocks, displays, chopTicks, animTicks, keyframes;
        long chopNanos, chopPeakNanos, animNanos, animPeakNanos, landingNanos, viewers;
        /** Display entity changes: spawns, transformation updates, removals (packets per viewer). */
        long spawnUpdates, animUpdates, animPeakUpdates, removeUpdates;

        /** Chop-phase time: protection checks, display spawn and block removal (by phase index 0, 1, 2). */
        final long[] phaseNanos = new long[3];
        /** Landing time: replant + regrowth bookkeeping, effects + drops. */
        final long[] landParts = new long[2];

        /** Server-thread part of the scan before the fell (chunk snapshots, markers). */
        long scanNanos, scanPeakNanos;
        int scanTicks;
        /** Time inside removal spent on getDrops. */
        long dropNanos;
        /** Worker-thread time of the fall plan (keyframes, hidden blocks, merging): off the server thread. */
        long workerNanos;

        void scan(long nanos, long peak, int ticks) { scanNanos = nanos; scanPeakNanos = peak; scanTicks = ticks; }

        void chop(int phase, long nanos) {
            chopTicks++;
            chopNanos += nanos;
            chopPeakNanos = Math.max(chopPeakNanos, nanos);
            if (phase >= 0 && phase < phaseNanos.length) phaseNanos[phase] += nanos;
        }

        void anim(long nanos, int updates) {
            animTicks++;
            animNanos += nanos;
            animPeakNanos = Math.max(animPeakNanos, nanos);
            animUpdates += updates;
            animPeakUpdates = Math.max(animPeakUpdates, updates);
        }

        double avgAnimMs() { return animTicks == 0 ? 0 : animNanos / 1e6 / animTicks; }

        /** Display packets per animation tick per viewer, on average over the fall. */
        double updatesPerTick() { return animTicks == 0 ? 0 : animUpdates / (double) animTicks; }

        String line() {
            return String.format(Locale.ROOT,
                    "%s blocks=%d displays=%d viewers=%d scan=%.2fms/%d ticks (peak %.2f) plan-worker=%.2fms chop=%.2fms/%d ticks (peak %.2f; checks %.2f, plan %.2f, spawn+remove %.2f of which drops %.2f) anim=%d ticks avg %.3fms peak %.3fms keyframes=%d updates=%d (%.1f/tick, peak %d) spawn=%d remove=%d landing=%.2fms (regrowth %.2f, drops %.2f)",
                    mode, blocks, displays, viewers, scanNanos / 1e6, scanTicks, scanPeakNanos / 1e6, workerNanos / 1e6, chopNanos / 1e6, chopTicks, chopPeakNanos / 1e6,
                    phaseNanos[0] / 1e6, phaseNanos[1] / 1e6, phaseNanos[2] / 1e6, dropNanos / 1e6, animTicks, avgAnimMs(),
                    animPeakNanos / 1e6, keyframes, animUpdates, updatesPerTick(), animPeakUpdates, spawnUpdates, removeUpdates,
                    landingNanos / 1e6, landParts[0] / 1e6, landParts[1] / 1e6);
        }
    }

    private static final int KEEP = 8;
    private final ArrayDeque<Fell> last = new ArrayDeque<>();
    private long peakTickNanos;

    synchronized void finished(Fell fell) {
        if (last.size() >= KEEP) last.removeFirst();
        last.addLast(fell);
    }

    synchronized void tick(long nanos) { peakTickNanos = Math.max(peakTickNanos, nanos); }

    synchronized double peakTickMs() { return peakTickNanos / 1e6; }

    /** Newest last. */
    synchronized List<String> lines() {
        List<String> lines = new ArrayList<>(last.size());
        for (Fell fell : last) lines.add(fell.line());
        return lines;
    }

    /** The newest fell, or null. */
    synchronized Fell newest() { return last.peekLast(); }

    synchronized void clear() { last.clear(); peakTickNanos = 0; }
}
