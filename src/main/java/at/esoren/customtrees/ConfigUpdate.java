package at.esoren.customtrees;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.logging.Logger;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * The 1.51.0 config update: a config.yml from an older version gets the new sections {@code forest-mix} and
 * {@code ground-cover} appended as text (with their comments), so every value the owner wrote stays exactly as it was
 * (keys, comments, order). The old file is copied aside once as {@code config.yml.before-1.51.0}; the console says what
 * the new sections do on this server and which of the owner's own values still count.
 */
final class ConfigUpdate {
    static final String BEGIN = "# --- forest mix and ground cover (1.51.0) ---";
    static final String END = "# --- end of 1.51.0 sections ---";
    static final String ASIDE = "config.yml.before-1.51.0";

    private ConfigUpdate() {
    }

    record Result(String text, List<String> messages) {
        boolean changed() { return text != null; }
    }

    /** Pure: the updated file text (null = nothing to do) and the console lines. */
    static Result update(String oldText, String jarText) {
        if (oldText == null || hasSection(oldText, "forest-mix") || hasSection(oldText, "ground-cover")) return new Result(null, List.of());
        int from = jarText.indexOf(BEGIN), to = jarText.indexOf(END);
        if (from < 0 || to < from) return new Result(null, List.of());
        String block = jarText.substring(from, to + END.length());
        String newline = oldText.contains("\r\n") ? "\r\n" : "\n";
        block = block.replace("\r\n", "\n").replace("\n", newline);
        StringBuilder text = new StringBuilder(oldText);
        if (!oldText.endsWith("\n")) text.append(newline);
        text.append(newline).append(block).append(newline);
        List<String> messages = new ArrayList<>();
        messages.add("config.yml updated for 1.51.0: added the sections forest-mix and ground-cover; nothing you set was changed. "
                + "The old file is kept as " + ASIDE + ".");
        YamlConfiguration added = new YamlConfiguration();
        YamlConfiguration old = new YamlConfiguration();
        try {
            added.loadFromString(block);
            old.loadFromString(oldText);
        } catch (InvalidConfigurationException broken) {
            return new Result(text.toString(), messages);
        }
        messages.add("Forest mix: new chunks keep part of the world generator's own trees: " + summary(added) + ".");
        double chance = old.getDouble("settings.replacement-chance", 1.0);
        if (chance != 1.0) messages.add(String.format(Locale.ROOT,
                "Your settings.replacement-chance %.2f still counts: it applies to the trees the forest mix does not keep.", chance));
        ConfigurationSection profiles = old.getConfigurationSection("biome-profiles");
        if (profiles != null) for (String id : profiles.getKeys(false)) {
            ConfigurationSection p = profiles.getConfigurationSection(id);
            if (p == null) continue;
            if (p.isSet("replacement-chance")) messages.add(String.format(Locale.ROOT,
                    "Your biome profile %s keeps replacement-chance %.2f; it applies to the trees the forest mix does not keep in its biomes.",
                    id, p.getDouble("replacement-chance")));
            if (p.isSet("crown-form") && !"RANDOM".equalsIgnoreCase(p.getString("crown-form")))
                messages.add("Your biome profile " + id + " keeps crown-form " + p.getString("crown-form")
                        + " for its other trees; replaced spruces, jungle trees and acacias in new chunks use the forest forms "
                        + "(forest-mix.natural-forms: false = your crown form again).");
        }
        messages.add("Ground cover: " + (added.getBoolean("ground-cover.enabled", true) ? "on" : "off")
                + " (bushes on the floor of new chunks in forests, taigas and savannas; ground-cover.enabled: false switches it off).");
        return new Result(text.toString(), messages);
    }

    private static String summary(YamlConfiguration added) {
        ConfigurationSection groups = added.getConfigurationSection("forest-mix.groups");
        List<String> parts = new ArrayList<>();
        if (groups != null) for (String id : groups.getKeys(false)) {
            ConfigurationSection g = groups.getConfigurationSection(id);
            if (g == null) continue;
            parts.add(String.format(Locale.ROOT, "%s %.0f %% vanilla%s", id, g.getDouble("vanilla-percent"),
                    g.getInt("min-spacing") > 0 ? ", replaced trees " + g.getInt("min-spacing") + "+ blocks apart" : ""));
        }
        parts.add(String.format(Locale.ROOT, "other biomes %.0f %% vanilla", added.getDouble("forest-mix.vanilla-percent")));
        return String.join("; ", parts);
    }

    static boolean hasSection(String text, String key) {
        for (String line : text.split("\r?\n")) if (line.startsWith(key + ":")) return true;
        return false;
    }

    /** Applies the update to the plugin's config.yml; true when the file was changed (reload it then). */
    static boolean apply(Path dataFolder, InputStream jarConfig, Logger log) {
        Path file = dataFolder.resolve("config.yml");
        try (InputStream in = jarConfig) {
            if (in == null || !Files.isRegularFile(file)) return false;
            String oldText = Files.readString(file, StandardCharsets.UTF_8);
            Result result = update(oldText, new String(in.readAllBytes(), StandardCharsets.UTF_8));
            if (!result.changed()) return false;
            Path aside = dataFolder.resolve(ASIDE);
            if (!Files.exists(aside)) Files.writeString(aside, oldText, StandardCharsets.UTF_8);
            Files.writeString(file, result.text(), StandardCharsets.UTF_8);
            for (String message : result.messages()) log.info(message);
            return true;
        } catch (IOException failure) {
            log.warning("config.yml could not be updated for 1.51.0 (" + failure.getMessage()
                    + "); the new sections use their defaults until it is.");
            return false;
        }
    }
}
