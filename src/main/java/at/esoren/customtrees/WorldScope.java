package at.esoren.customtrees;

import java.util.List;
import java.util.Locale;
import org.bukkit.configuration.ConfigurationSection;

/** Optional inheritance from the growth world list. An explicit feature list takes precedence. */
final class WorldScope {
    private WorldScope() {}

    static List<String> worlds(ConfigurationSection config, String feature) {
        List<String> selected = config.getStringList(feature + ".worlds");
        if (selected.isEmpty() && config.getBoolean("settings.share-growth-worlds", false))
            selected = config.getStringList("settings.enabled-worlds");
        if (selected.contains("*")) return List.of();
        return selected.stream().map(String::strip).filter(s -> !s.isEmpty()).map(s -> s.toLowerCase(Locale.ROOT)).toList();
    }

    static boolean allows(List<String> worlds, String world) {
        return worlds.isEmpty() || worlds.contains(world.toLowerCase(Locale.ROOT));
    }
}
