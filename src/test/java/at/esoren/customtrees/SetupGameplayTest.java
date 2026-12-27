package at.esoren.customtrees;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core._uiMethods.settings.SetupDefinition;
import Vystorm.vystorm_core._uiMethods.settings.SetupDefinition.Target;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** CustomTrees's setup.yml gameplay section (Core 0.84.0): parsed by Core against the shipped config.yml. */
class SetupGameplayTest {
    private static final List<String> SWITCHES = List.of(
            "settings.replace-generated-trees",
            "forest-mix.enabled",
            "ground-cover.enabled",
            "ground-cover.hedges",
            "settings.custom-player-grown-trees",
            "settings.giant-3x3-saplings",
            "settings.natural-3x3-growth",
            "settings.bonemeal-3x3-growth",
            "settings.colossal-5x5-saplings",
            "settings.natural-5x5-growth",
            "settings.bonemeal-5x5-growth",
            "settings.connected-shrubs-and-hedges",
            "settings.mixed-hedges",
            "settings.coal-growth",
            "settings.glowstone-growth",
            "world-trees.enabled",
            "master-trees.enabled",
            "settings.biome-profiles",
            "settings.spruce-ground",
            "settings.spruce-snow",
            "settings.jungle-cocoa",
            "settings.pale-oak-hearts",
            "settings.pale-oak-hearts-in-planted-trees",
            "settings.fire-protect-big-trees",
            "settings.fire-protect-trunks",
            "settings.fire-protect-crowns",
            "timber.enabled",
            "timber.replant",
            "timber.player-choice",
            "regrowth.enabled",
            "regrowth.small-trees",
            "forest-spread.enabled",
            "shaking.enabled",
            "shaking.golden-apples",
            "fruit-trees.enabled",
            "breeding.enabled",
            "crown-choice.enabled",
            "garden.enabled");
    private static final List<String> INERT_SWITCHES = List.of("trees.enabled");
    private static final List<String> GROUPS = List.of("generation",
            "growth",
            "details",
            "fire",
            "timber",
            "harvest",
            "saplings");
    private static final List<String> LANGUAGES = List.of("en", "de", "fr", "es", "it", "pt_br", "ru", "zh_cn", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el");

    private static SetupDefinition setup() throws SetupDefinition.Invalid {
        return SetupDefinition.fromResources(Path.of("src/main/resources"));
    }

    @Test
    void wholeSetupIsAcceptedByCore() throws Exception {
        SetupDefinition setup = setup();
        assertTrue(setup.gameplay().declared());
        assertFalse(setup.questions().isEmpty(), "the existing questions stay");
    }

    @Test
    void everyGameplaySwitchIsDeclared() throws Exception {
        var gameplay = setup().gameplay();
        for (String path : SWITCHES)
            assertTrue(gameplay.switches().contains(new Target("config.yml", path)), path);
        assertEquals(SWITCHES.size(), gameplay.switches().size(), "no switch beyond the list");
        for (String path : INERT_SWITCHES)
            assertEquals(false, gameplay.inert().get(new Target("config.yml", path)), path);
    }

    @Test
    void freshInstallHasEverythingOff() throws Exception {
        var gameplay = setup().gameplay();
        var inert = gameplay.inertValues();
        for (Target t : gameplay.switches()) assertEquals(false, inert.get(t), t.toString());
        for (String path : INERT_SWITCHES) assertEquals(false, inert.get(new Target("config.yml", path)), path);
        assertEquals(SWITCHES.size() + INERT_SWITCHES.size(), inert.size());
    }

    @Test
    void anyGroupOnRestoresTheMasterSwitch() throws Exception {
        var gameplay = setup().gameplay();
        for (String id : GROUPS) {
            var values = gameplay.values(Set.of(id), t -> Boolean.TRUE);
            for (String path : INERT_SWITCHES) assertEquals(true, values.get(new Target("config.yml", path)), id + " " + path);
            for (Target t : gameplay.group(id).switches()) assertEquals(true, values.get(t), id + " " + t);
        }
    }

    @Test
    void groupsPresetsAndTexts() throws Exception {
        var gameplay = setup().gameplay();
        assertEquals(GROUPS, gameplay.groups().stream().map(SetupDefinition.Group::id).toList());
        for (var group : gameplay.groups()) {
            for (String lang : LANGUAGES) {
                assertFalse(group.label().getOrDefault(lang, "").isBlank(), group.id() + " label " + lang);
                assertFalse(group.description().getOrDefault(lang, "").isBlank(), group.id() + " description " + lang);
            }
        }
        assertFalse(gameplay.presets().isEmpty());
        for (var preset : gameplay.presets()) {
            for (String lang : LANGUAGES) assertFalse(preset.label().getOrDefault(lang, "").isBlank(), preset.id() + " " + lang);
            for (String id : preset.groups()) assertNotNull(gameplay.group(id), preset.id() + " -> " + id);
            assertNotNull(gameplay.groupsOf(preset.id()));
        }
        assertTrue(gameplay.groups().stream().anyMatch(SetupDefinition.Group::recommended));
    }
}
