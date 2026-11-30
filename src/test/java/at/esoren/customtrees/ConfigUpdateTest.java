package at.esoren.customtrees;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ConfigUpdateTest {
    static String jarText() throws Exception {
        try (var in = ConfigUpdateTest.class.getResourceAsStream("/config.yml")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    static final String OLD = "# my own comment\nsettings:\n  replacement-chance: 0.7\n  replace-generated-trees: true\n"
            + "biome-profiles:\n  cold:\n    biomes: [minecraft:snowy_taiga]\n    crown-form: FOREST\n    replacement-chance: 0.9\n"
            + "timber:\n  mode: drop\n";

    @Test void oldConfigGetsTheNewSectionsAndKeepsEverythingElse() throws Exception {
        ConfigUpdate.Result result = ConfigUpdate.update(OLD, jarText());
        assertTrue(result.changed());
        assertTrue(result.text().startsWith(OLD), "the owner's text stays exactly as it was");
        YamlConfiguration updated = new YamlConfiguration();
        updated.loadFromString(result.text());
        assertEquals(0.7, updated.getDouble("settings.replacement-chance"), 1e-9);
        assertEquals("drop", updated.getString("timber.mode"));
        assertEquals("FOREST", updated.getString("biome-profiles.cold.crown-form"));
        assertEquals(80, updated.getInt("forest-mix.groups.jungle.vanilla-percent"));
        assertTrue(updated.getBoolean("ground-cover.hedges"));
        String messages = String.join("\n", result.messages());
        assertTrue(messages.contains("replacement-chance 0.70"), messages);
        assertTrue(messages.contains("biome profile cold keeps replacement-chance 0.90"), messages);
        assertTrue(messages.contains("crown-form FOREST"), messages);
        assertTrue(messages.contains("jungle 80 % vanilla"), messages);
        assertTrue(ForestMix.load(updated, b -> true, true).problems().isEmpty());
    }

    @Test void secondRunAndFreshFilesChangeNothing() throws Exception {
        String once = ConfigUpdate.update(OLD, jarText()).text();
        assertFalse(ConfigUpdate.update(once, jarText()).changed());
        assertFalse(ConfigUpdate.update(jarText(), jarText()).changed(), "a fresh 1.51.0 file already has the sections");
    }

    @Test void windowsLineEndingsStayWindowsLineEndings() throws Exception {
        String crlf = OLD.replace("\n", "\r\n");
        String text = ConfigUpdate.update(crlf, jarText()).text();
        assertFalse(text.replace("\r\n", "").contains("\n"), "no mixed line endings");
    }

    @Test void writesTheOldFileAsideOnce(@TempDir Path dir) throws Exception {
        Path config = dir.resolve("config.yml");
        Files.writeString(config, OLD);
        Logger log = Logger.getLogger("test");
        assertTrue(ConfigUpdate.apply(dir, ConfigUpdateTest.class.getResourceAsStream("/config.yml"), log));
        assertEquals(OLD, Files.readString(dir.resolve(ConfigUpdate.ASIDE)));
        assertTrue(Files.readString(config).contains("forest-mix:"));
        assertFalse(ConfigUpdate.apply(dir, ConfigUpdateTest.class.getResourceAsStream("/config.yml"), log));
        // an owner who removed the sections again: updated again, but the first copy of his old file stays
        Files.writeString(config, OLD + "language: de\n");
        assertTrue(ConfigUpdate.apply(dir, ConfigUpdateTest.class.getResourceAsStream("/config.yml"), log));
        assertEquals(OLD, Files.readString(dir.resolve(ConfigUpdate.ASIDE)));
    }
}
