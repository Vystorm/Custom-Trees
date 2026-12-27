package at.esoren.customtrees;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderRanking;
import Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderTesting;
import Vystorm.vystorm_core._advancedMethods.placeholderHandler.RankingSource;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

/** The rankings trees:herbarium and trees:giants in Core's placeholders (Core 0.67.0). */
class TreesRankingsTest {
    private static final List<String> LANGUAGES = List.of("en", "de", "fr", "es", "it", "pt_br", "ru", "zh_cn", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el");
    private static final Plugin TREES = PlaceholderTesting.plugin("CustomTrees");
    private static final UUID ALEX = UUID.nameUUIDFromBytes("alex".getBytes()), SAM = UUID.nameUUIDFromBytes("sam".getBytes()),
            KIM = UUID.nameUUIDFromBytes("kim".getBytes());

    /**
     * Read back from a herbarium.yml as an older version wrote it plus the new giants numbers: Alex 3 forms and 1 giant
     * tree, Sam 1 form and 4 giant trees, Kim 2 forms and no giant tree. Nobody is online.
     */
    private static Herbarium fixture() {
        Herbarium data = new Herbarium();
        data.record(ALEX, "Alex", Herbarium.Plant.OAK, Herbarium.Stage.SINGLE);
        data.record(ALEX, "Alex", Herbarium.Plant.OAK, Herbarium.Stage.GIANT);
        data.record(ALEX, "Alex", Herbarium.Plant.BIRCH, Herbarium.Stage.SINGLE);
        data.record(SAM, "Sam", Herbarium.Plant.SPRUCE, Herbarium.Stage.COLOSSAL);
        data.record(KIM, "Kim", Herbarium.Plant.OAK, Herbarium.Stage.SINGLE);
        data.record(KIM, "Kim", Herbarium.Plant.CHERRY, Herbarium.Stage.MEDIUM);
        data.giantGrown(ALEX, "Alex");
        for (int i = 0; i < 4; i++) data.giantGrown(SAM, "Sam");
        return Herbarium.fromYaml(data.toYaml());
    }

    private static Throwable declare(PlaceholderTesting placeholders, boolean coreHasRankings, boolean herbariumOn, boolean giantsOn, Herbarium data) {
        return CustomTreesPlugin.rankings(coreHasRankings, TREES, placeholders::placeholders, herbariumOn, giantsOn, () -> data, key -> "ref:" + key);
    }

    @Test void givenAStoredHerbarium_whenDeclared_thenBothRankingsListThePlayersInOrder() {
        PlaceholderTesting placeholders = PlaceholderTesting.detached();
        assertNull(declare(placeholders, true, true, true, fixture()));
        assertEquals(List.of("trees:giants", "trees:herbarium"), placeholders.rankings().stream().map(PlaceholderRanking::id).sorted().toList());

        List<RankingSource.Row> herbarium = placeholders.top("trees:herbarium", 10);
        assertEquals(List.of("Alex", "Kim", "Sam"), herbarium.stream().map(RankingSource.Row::name).toList());
        assertEquals(List.of(ALEX, KIM, SAM), herbarium.stream().map(RankingSource.Row::player).toList(), "offline players are listed");
        assertEquals(List.of(3.0, 2.0, 1.0), herbarium.stream().map(RankingSource.Row::value).toList());

        List<RankingSource.Row> giants = placeholders.top("trees:giants", 10);
        assertEquals(List.of("Sam", "Alex"), giants.stream().map(RankingSource.Row::name).toList(), "Kim grew no giant tree");
        assertEquals(List.of(4.0, 1.0), giants.stream().map(RankingSource.Row::value).toList());

        assertEquals("Alex", placeholders.resolve(null, "%vystorm_trees_top_herbarium_1_name%"));
        assertEquals("4", placeholders.resolve(null, "%vystorm_trees_top_giants_1_value%"));
        assertEquals("Alex", placeholders.resolve(null, "{trees:top_giants:2:name}"));
        assertEquals("", placeholders.resolve(null, "%vystorm_trees_top_giants_3_name%"));
        assertEquals("ref:rankings.herbarium.label", placeholders.ranking("trees:herbarium").orElseThrow().info().label());
        assertEquals("ref:rankings.giants.description", placeholders.ranking("trees:giants").orElseThrow().info().description());
        assertEquals(List.of(), placeholders.warnings());
    }

    @Test void givenTheExistingValues_whenRankingsAreDeclared_thenTheOldHerbariumTopStillAnswers() {
        PlaceholderTesting placeholders = PlaceholderTesting.detached();
        Herbarium data = fixture();
        TreesPlaceholders.register(placeholders.placeholders(), TREES, new TreesPlaceholders.Source() {
            @Override public boolean on(Feature feature) { return true; }
            @Override public Herbarium herbarium() { return data; }
            @Override public String rankName(org.bukkit.entity.Player viewer, Herbarium.Rank rank) { return rank.id(); }
            @Override public long breedCooldown(org.bukkit.entity.Player player) { return 0; }
            @Override public long[] grown() { return null; }
        }, key -> key);
        assertNull(declare(placeholders, true, true, true, data));
        assertEquals("Alex", placeholders.resolve(null, "%vystorm_trees_herbarium_top_1_name%"));
        assertEquals("Kim", placeholders.resolve(null, "%vystorm_trees_top_herbarium_2_name%"));
        assertEquals(List.of(), placeholders.warnings());
    }

    @Test void givenANewGiantTree_whenCounted_thenTheRankingFollowsAndTheFileKeepsIt() {
        Herbarium data = fixture();
        PlaceholderTesting placeholders = PlaceholderTesting.detached();
        declare(placeholders, true, true, true, data);
        for (int i = 0; i < 5; i++) data.giantGrown(KIM, "Kim");
        assertTrue(data.dirty(), "saved with the herbarium on its next minute");
        placeholders.advanceTicks(1);
        assertEquals("Kim", placeholders.resolve(null, "%vystorm_trees_top_giants_1_name%"));
        assertEquals(5, Herbarium.fromYaml(data.toYaml()).giants(KIM));
        assertEquals(0, Herbarium.fromYaml(data.toYaml()).found(UUID.randomUUID()));
    }

    @Test void givenAGrowth_whenItIsGiantColossalOrWorld_thenItCountsAsGiantTree() {
        assertTrue(HerbariumFeature.countsAsGiant(Herbarium.Plant.OAK, Herbarium.Stage.GIANT));
        assertTrue(HerbariumFeature.countsAsGiant(Herbarium.Plant.SPRUCE, Herbarium.Stage.COLOSSAL));
        assertTrue(HerbariumFeature.countsAsGiant(Herbarium.Plant.JUNGLE, Herbarium.Stage.WORLD));
        assertFalse(HerbariumFeature.countsAsGiant(Herbarium.Plant.OAK, Herbarium.Stage.SINGLE));
        assertFalse(HerbariumFeature.countsAsGiant(Herbarium.Plant.OAK, Herbarium.Stage.MEDIUM));
        assertFalse(HerbariumFeature.countsAsGiant(Herbarium.Plant.OAK, Herbarium.Stage.HEDGE));
        assertFalse(HerbariumFeature.countsAsGiant(Herbarium.Plant.RED_MUSHROOM, Herbarium.Stage.FUNGUS_10));
        assertFalse(HerbariumFeature.countsAsGiant(null, Herbarium.Stage.GIANT));
    }

    @Test void givenAnOlderHerbariumFile_whenRead_thenNobodyHasGiantTreesAndTheFormsStay() throws Exception {
        YamlConfiguration old = new YamlConfiguration();
        old.loadFromString("format: 1\nplayers:\n  " + ALEX + ":\n    name: Alex\n    found: [\"oak:single\"]\n");
        Herbarium data = Herbarium.fromYaml(old);
        assertEquals(0, data.giants(ALEX));
        assertEquals(1, data.found(ALEX));
        assertFalse(data.toYaml().contains("players." + ALEX + ".giants"), "no giants key until there is one");
    }

    @Test void givenSwitchesOff_whenDeclared_thenOnlyTheOnRankingsAreOfferedAndTurnedOffOnesAreRemoved() {
        PlaceholderTesting placeholders = PlaceholderTesting.detached();
        assertNull(declare(placeholders, true, false, false, fixture()));
        assertTrue(placeholders.rankings().isEmpty());
        assertNull(declare(placeholders, true, true, true, fixture()));
        assertEquals(2, placeholders.rankings().size());
        assertNull(declare(placeholders, true, false, true, fixture()));   // reload with herbarium.enabled: false
        assertEquals(List.of("trees:giants"), placeholders.rankings().stream().map(PlaceholderRanking::id).toList());
        assertNull(declare(placeholders, true, false, false, fixture()));   // reload with rankings.enabled: false
        assertTrue(placeholders.rankings().isEmpty());

        assertTrue(Feature.Switches.without().on(Feature.RANKINGS));
        assertFalse(Feature.Switches.without(Feature.RANKINGS).on(Feature.RANKINGS));
        assertFalse(Feature.Switches.without(Feature.TREES).on(Feature.RANKINGS), "the master switch turns them off");
    }

    @Test void givenACoreWithoutRankings_whenApplied_thenNothingIsDeclaredAndNothingThrows() {
        PlaceholderTesting placeholders = PlaceholderTesting.detached();
        assertNull(CustomTreesPlugin.rankings(false, TREES, () -> { throw new AssertionError("an older Core must not be asked"); }, true, true, TreesRankingsTest::fixture, key -> key));
        assertTrue(placeholders.rankings().isEmpty());
        assertInstanceOf(NoClassDefFoundError.class,
                CustomTreesPlugin.rankings(true, TREES, () -> { throw new NoClassDefFoundError("RankingInfo"); }, true, true, TreesRankingsTest::fixture, key -> key));
        PlaceholderTesting taken = PlaceholderTesting.detached();
        taken.register(PlaceholderTesting.plugin("SomeoneElse"), "trees");
        assertInstanceOf(IllegalStateException.class, declare(taken, true, true, true, fixture()));
        PlaceholderTesting empty = PlaceholderTesting.detached();
        assertNull(declare(empty, true, true, true, null));
        assertEquals(List.of(), empty.top("trees:herbarium", 10), "herbarium not loaded yet");
    }

    @Test void givenEveryLanguage_whenRead_thenBothRankingsHaveALabelAndADescription() {
        for (String code : LANGUAGES) {
            YamlConfiguration lang = YamlConfiguration.loadConfiguration(new File("src/main/resources/lang/" + code + ".yml"));
            for (String key : List.of("herbarium", "giants")) {
                assertFalse(lang.getString("rankings." + key + ".label", "").isBlank(), code + " " + key);
                assertFalse(lang.getString("rankings." + key + ".description", "").isBlank(), code + " " + key);
            }
            assertFalse(lang.getString(Feature.RANKINGS.label(), "").isBlank(), code);
            assertFalse(lang.getString(Feature.RANKINGS.description(), "").isBlank(), code);
        }
        YamlConfiguration config = YamlConfiguration.loadConfiguration(new File("src/main/resources/config.yml"));
        assertTrue(config.getBoolean("rankings.enabled", false), "on by default");
        assertEquals("0.91.0", CustomTreesBootstrap.MIN_CORE_VERSION, "the minimum Core version stays");
    }

    /** Only TreesRankings may name Core's ranking types: on an older Core a class that does fails to load. */
    @Test void givenTheSources_whenRead_thenOnlyTreesRankingsNamesCoresRankingTypes() throws Exception {
        List<String> offending = new ArrayList<>();
        try (var files = Files.walk(Path.of("src/main/java"))) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                if (file.getFileName().toString().equals("TreesRankings.java")) continue;
                String text = Files.readString(file);
                for (String type : List.of("RankingInfo", "RankingSource", "PlaceholderRanking", "removeRanking"))
                    if (java.util.regex.Pattern.compile("\\b" + type + "\\b").matcher(text).find()) offending.add(file.getFileName() + ": " + type);
            }
        }
        assertEquals(List.of(), offending);
    }
}
