package at.esoren.customtrees;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HerbariumFileTest {
    @TempDir Path folder;

    @Test void unhealthyCollectionSuppressesOnlineAndOfflineAwardsUntilRestored() throws Exception {
        Path file = folder.resolve("herbarium.yml");
        Files.writeString(file, "players: [broken");
        var plugin = mock(CustomTreesPlugin.class, RETURNS_DEEP_STUBS);
        when(plugin.getDataFolder()).thenReturn(folder.toFile());
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        var lang = LangFilesTest.bundle();
        var feature = new HerbariumFeature(plugin, lang);
        feature.start();
        var player = mock(org.bukkit.entity.Player.class);
        var id = java.util.UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        when(player.hasPermission("customtrees.herbarium")).thenReturn(true);
        assertFalse(feature.healthy());
        feature.giantGrown(player);
        feature.offlineMaster(id, "Ada", "oak");
        feature.offlineGrowth(id, "Ada", Herbarium.Plant.OAK, Herbarium.Stage.WORLD);
        assertEquals(0, feature.data().giants(id));
        assertEquals(0, feature.data().found(id));
        assertTrue(feature.data().masters(id).isEmpty());
        feature.recover();
        assertFalse(feature.healthy(), "a missing restored file is not an empty collection");
        Files.writeString(file, "players: {}");
        feature.recover();
        assertTrue(feature.healthy());
        feature.offlineGrowth(id, "Ada", Herbarium.Plant.OAK, Herbarium.Stage.WORLD);
        feature.offlineMaster(id, "Ada", "oak");
        feature.giantGrown(player);
        assertEquals(1, feature.data().found(id));
        assertEquals(List.of("oak"), feature.data().masters(id));
        assertEquals(1, feature.data().giants(id));
    }

    @Test void missingFileIsAnEmptyHerbarium() {
        assertNotNull(HerbariumFeature.read(folder.resolve("herbarium.yml"), Logger.getAnonymousLogger()));
    }

    @Test void unreadableFileIsMovedAsideUnchangedAndReportedAsBroken() throws Exception {
        Path file = folder.resolve("herbarium.yml");
        String content = "players:\n  x: [unclosed\n";
        Files.writeString(file, content);
        assertNull(HerbariumFeature.read(file, Logger.getAnonymousLogger()), "broken file must switch the herbarium to read-only");
        assertFalse(Files.exists(file));
        List<Path> aside;
        try (var files = Files.list(folder)) { aside = files.toList(); }
        assertEquals(1, aside.size());
        assertTrue(aside.getFirst().getFileName().toString().startsWith("herbarium.yml.broken-"));
        assertEquals(content, Files.readString(aside.getFirst()));
        assertNull(HerbariumFeature.read(file, Logger.getAnonymousLogger()),
                "restarting before restoration must keep awards paused");
    }
}
