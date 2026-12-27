package at.esoren.customtrees;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.lang.Lang;
import java.io.File;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.Stream;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A config.yml or data file with a YAML error is never saved over. */
class BrokenFilesTest {
    static final String BROKEN = "settings:\n  custom-player-grown-trees: true\n  replacement-chance: 0.5\n broken here\ntrees:\n  enabled: true\n";

    @TempDir Path folder;
    final List<LogRecord> logged = new ArrayList<>();

    CustomTreesPlugin plugin() throws Exception {
        var owner = mock(org.bukkit.plugin.java.JavaPlugin.class);
        CustomTreesPlugin plugin = new CustomTreesPlugin(owner);
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override public void publish(LogRecord record) { logged.add(record); }
            @Override public void flush() { }
            @Override public void close() { }
        });
        doReturn(folder.toFile()).when(owner).getDataFolder();
        doReturn(logger).when(owner).getLogger();
        doReturn(new YamlConfiguration()).when(owner).getConfig();
        doNothing().when(owner).reloadConfig();
        doNothing().when(owner).saveConfig();
        Lang lang = mock(Lang.class);
        when(lang.language(null)).thenReturn("en");
        when(lang.plain(eq("en"), eq("config-error"), any(Object[].class))).thenAnswer(call -> "config.yml has a YAML error at " + call.getArgument(3));
        Field field = CustomTreesPlugin.class.getDeclaredField("lang");
        field.setAccessible(true);
        field.set(plugin, lang);
        Field core = CustomTreesPlugin.class.getDeclaredField("core");
        core.setAccessible(true);
        core.set(plugin, TestCore.api());
        return plugin;
    }

    @Test void givenBrokenConfig_whenReloaded_thenTheFileStaysTheSettingsStayAndTheAnswerNamesLineAndColumn() throws Exception {
        Path file = folder.resolve("config.yml");
        Files.writeString(file, BROKEN, StandardCharsets.UTF_8);
        byte[] before = Files.readAllBytes(file);
        CustomTreesPlugin plugin = plugin();
        String error = plugin.reload("en");
        assertNotNull(error, "the reload is refused");
        assertTrue(error.contains("line 4, column"), error);
        verify(plugin.owner(), never()).reloadConfig();
        verify(plugin.owner(), never()).saveConfig();
        assertArrayEquals(before, Files.readAllBytes(file));
        assertEquals(1, logged.stream().filter(r -> r.getLevel() == Level.SEVERE).count());
        // start: the same check, Bukkit then serves the jar defaults; nothing is written
        assertNotNull(plugin.readConfig(false));
        assertArrayEquals(before, Files.readAllBytes(file));
        for (String code : List.of("en", "de", "fr", "es", "it", "pt_br", "ru", "zh_cn", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el"))
            assertTrue(YamlConfiguration.loadConfiguration(new File("src/main/resources/lang/" + code + ".yml")).getString("config-error", "").contains("{problem}"), code);
    }

    @Test void givenBrokenConfig_whenTheSettingsMenuSaves_thenTheFileIsNotOverwritten() throws Exception {
        Path file = folder.resolve("config.yml");
        Files.writeString(file, BROKEN, StandardCharsets.UTF_8);
        CustomTreesPlugin plugin = plugin();
        plugin.saveCheckedConfig();
        verify(plugin.owner(), never()).saveConfig();
        assertEquals(BROKEN, Files.readString(file, StandardCharsets.UTF_8));
        Files.writeString(file, "trees:\n  enabled: true\n", StandardCharsets.UTF_8);
        plugin.saveCheckedConfig();
        verify(plugin.owner()).saveConfig();
    }

    @Test void givenBrokenRegrowthFile_whenLoaded_thenItIsCopiedAsideBeforeItCanBeWritten() throws Exception {
        Path file = folder.resolve("forest-regrowth.yml");
        Files.writeString(file, BROKEN, StandardCharsets.UTF_8);
        assertEquals(List.of(), ForestRegrowth.load(Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT, file, Vystorm.vystorm_core._parsersDebuggerEtc.debugger.DebugMessagesInterface.DEFAULT));
        try (Stream<Path> files = Files.list(folder)) {
            Path copy = files.filter(p -> p.getFileName().toString().startsWith("forest-regrowth.yml.broken-")).findFirst().orElseThrow(() -> new AssertionError("no copy"));
            assertEquals(BROKEN, Files.readString(copy, StandardCharsets.UTF_8));
        }
    }

    @Test void invalidStartupOnlySchedulesConfigurationRecovery() throws Exception {
        Files.writeString(folder.resolve("config.yml"), BROKEN);
        CustomTreesPlugin plugin = plugin();
        var api = mock(Vystorm.vystorm_core.API.class);
        when(api.debug()).thenReturn(mock(Vystorm.vystorm_core._parsersDebuggerEtc.debugger.DebugInterface.class, org.mockito.Mockito.CALLS_REAL_METHODS));
        when(api.data()).thenReturn(mock(Vystorm.vystorm_core._coreMethods.dataStorage.DataStorageInterface.class, org.mockito.Mockito.CALLS_REAL_METHODS));
        var scheduler = mock(org.bukkit.scheduler.BukkitScheduler.class);
        try (var core = mockStatic(Vystorm.vystorm_core.CoreApi.class);
             var bukkit = mockStatic(org.bukkit.Bukkit.class)) {
            core.when(Vystorm.vystorm_core.CoreApi::api).thenReturn(java.util.Optional.of(api));
            bukkit.when(org.bukkit.Bukkit::getScheduler).thenReturn(scheduler);
            when(scheduler.runTaskTimer(eq(plugin.owner()), any(Runnable.class), eq(100L), eq(100L)))
                    .thenReturn(mock(org.bukkit.scheduler.BukkitTask.class));
            plugin.onEnable();
            // the recovery timer is the only Core service used (debug messages and the YAML check aside): it is scheduled
            // through Core's task group
            verify(api, atMost(1)).tasks();
            verify(api, atLeast(0)).debug();
            verify(api, atLeastOnce()).data();
            verifyNoMoreInteractions(api);
            verify(scheduler).runTaskTimer(eq(plugin.owner()), any(Runnable.class), eq(100L), eq(100L));
            assertNull(plugin.masters());
            assertNull(plugin.worldTrees());
            assertEquals(BROKEN, Files.readString(folder.resolve("config.yml")));
        }
    }

    @Test void unreadableDataDoesNotBecomeWritableEmptyState() throws Exception {
        Path directory = Files.createDirectory(folder.resolve("fruittrees.yml"));
        var yaml = Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT;
        assertNull(CustomTreesPlugin.loadData(yaml, directory, Logger.getAnonymousLogger()));
        Path missing = folder.resolve("missing.yml");
        assertNotNull(CustomTreesPlugin.loadData(yaml, missing, Logger.getAnonymousLogger()));
        Path broken = Files.writeString(folder.resolve("regrowth.yml"), BROKEN, StandardCharsets.UTF_8);
        assertNull(CustomTreesPlugin.loadData(yaml, broken, Logger.getAnonymousLogger()), "a broken file suspends writes");
    }

    @Test void sharedWorldScopePreservesOverridesAndSupportsAllWorlds() {
        var config = new YamlConfiguration();
        config.set("settings.enabled-worlds", List.of("Orchard"));
        assertTrue(WorldScope.worlds(config, "shaking").isEmpty());
        config.set("settings.share-growth-worlds", true);
        assertEquals(List.of("orchard"), WorldScope.worlds(config, "shaking"));
        assertFalse(TimberOptions.read(config).worldAllowed("elsewhere"));
        assertEquals(List.of("orchard"), ForestRegrowth.Options.read(config).worlds());
        config.set("shaking.worlds", List.of("Spawn"));
        assertEquals(List.of("spawn"), WorldScope.worlds(config, "shaking"));
        config.set("shaking.worlds", List.of("*"));
        assertTrue(WorldScope.worlds(config, "shaking").isEmpty());
    }

    @Test void removalRequiresCompleteJournalAndPersistsIndependentCursor() throws Exception {
        var registry = new MasterRegistry(folder.toFile(), ignored -> {});
        var tree = new MasterRegistry.Entry("oak", java.util.UUID.randomUUID(), "world", "oak", "{}", 0, 64, 0,
                32, 8, 1, 0, List.of(), false, "rough", false, "planter");
        tree.status = MasterRegistry.Status.REMOVING;
        tree.index = 1200;
        tree.removalIndex = 42;
        tree.originalRows = 0;
        registry.original(tree, 2, 64, 3, "minecraft:air");
        registry.original(tree, 2, 65, 3, "minecraft:dirt");
        registry.closeFiles();
        registry.add(tree);
        registry.load();
        var loaded = registry.get("oak");
        assertEquals(1200, loaded.index);
        assertEquals(42, loaded.removalIndex);
        assertEquals(2, registry.originals(loaded).size());
        Path journal = folder.resolve("masters/oak.orig");
        Files.writeString(journal, "2 66 3 minecraft:air\n", java.nio.file.StandardOpenOption.APPEND);
        assertEquals(3, registry.resumeRows(loaded), "growth can recover a journal flushed ahead of its cursor");
        assertNull(registry.originals(loaded), "removal still requires the exact recorded count");
        Files.writeString(journal, "2 64 3 minecraft:air\n");
        assertNull(registry.originals(loaded));
        Files.writeString(journal, "2 64 3 minecraft:air\nbroken row\n");
        assertNull(registry.originals(loaded));
        Files.delete(journal);
        assertNull(registry.originals(loaded));
    }

    @Test void startupResumesOnlyPreviouslySavedJobsWhenTheirWorldLoads() throws Exception {
        var plugin = plugin();
        var masters = new MasterTrees(plugin, LangFilesTest.bundle());
        var worldId = java.util.UUID.randomUUID();
        var saved = new MasterRegistry.Entry("saved", worldId, "world", "oak", "{}", 0, 64, 0,
                32, 8, 1, 0, List.of(), false, "rough", false, "Ada");
        saved.status = MasterRegistry.Status.GROWING;
        masters.registry().add(saved);
        var scheduler = mock(org.bukkit.scheduler.BukkitScheduler.class);
        try (var bukkit = mockStatic(org.bukkit.Bukkit.class)) {
            bukkit.when(org.bukkit.Bukkit::getScheduler).thenReturn(scheduler);
            masters.start();
            var later = org.mockito.ArgumentCaptor.forClass(Runnable.class);
            verify(scheduler).runTaskLater(eq(plugin.owner()), later.capture(), eq(40L));
            var fresh = new MasterRegistry.Entry("new", java.util.UUID.randomUUID(), "other", "oak", "{}", 0, 64, 0,
                    32, 8, 1, 0, List.of(), false, "rough", false, "Bob");
            fresh.status = MasterRegistry.Status.GROWING;
            masters.registry().add(fresh);
            var loaded = mock(org.bukkit.World.class);
            bukkit.when(() -> org.bukkit.Bukkit.getWorld(fresh.world)).thenReturn(loaded);
            later.getValue().run();
            assertFalse(masters.busy(), "only the saved job needs to resume, and its world is still absent");
            bukkit.when(() -> org.bukkit.Bukkit.getWorld(worldId)).thenReturn(loaded);
            masters.nextResume();
            assertTrue(masters.busy());
            verify(scheduler).runTaskAsynchronously(eq(plugin.owner()), any(Runnable.class));
        }
    }
}
