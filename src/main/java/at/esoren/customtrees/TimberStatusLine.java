package at.esoren.customtrees;

import java.util.Map;
import java.util.UUID;

/** The per-player part of the Timber status line: online names with their fell counts, sorted, or "none". Pure. */
final class TimberStatusLine {
    private TimberStatusLine() {}

    /**
     * {@code name=count} of the ONLINE players with animated falls in progress (names sorted), or {@code none}; trees
     * of a player who left are still in the total until they land.
     */
    static String perPlayerLine(Map<UUID, Integer> counts, java.util.function.Function<UUID, String> onlineName) {
        java.util.TreeMap<String, Integer> named = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        counts.forEach((id, count) -> {
            String name = onlineName.apply(id);
            if (name != null && count > 0) named.merge(name, count, Integer::sum);
        });
        if (named.isEmpty()) return "none";
        StringBuilder line = new StringBuilder();
        named.forEach((name, count) -> line.append(line.isEmpty() ? "" : " ").append(name).append('=').append(count));
        return line.toString();
    }
}
