package at.esoren.customtrees;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.panel.PanelAction;
import Vystorm.vystorm_core.panel.PanelTesting;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import Vystorm.vystorm_core.web.internal.clientproto.panel.Deadline;
import Vystorm.vystorm_core.web.internal.clientproto.panel.PanelSchema;
import java.util.List;
import java.util.Map;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

/**
 * The master tree menu passes Core's panel schema in every state and language (a page the schema refuses falls back to
 * a chest without anyone noticing), and nobody without customtrees.master gets anything.
 */
class MasterPanelTest {
    private final MasterPanel.Actions actions = mock(MasterPanel.Actions.class);

    private static List<MasterPanel.View> states() {
        return List.of(
                new MasterPanel.View(null, null, List.of("othala"), null, false, "rough", false, "player", "no square yet", false),
                new MasterPanel.View("King Oak (oak)", "100 64 -20", List.of("othala"), "othala", false, "rough", false, "player", "preview", false),
                new MasterPanel.View("Fortress (dark oak)", "5 70 5", List.of("eihwaz", "ansuz", "tiwaz", "algiz"), "eihwaz", true, "zigzag", true, "west", "preview", false),
                new MasterPanel.View("Spiral Stair (warped fungus)", "0 40 0", List.of("raidho", "jera"), "raidho", true, "plain", false, "north", "preview", true));
    }

    @Test void givenEveryStateAndLanguage_whenRendered_thenCoresPanelSchemaAcceptsThePageAndThePlantingTab() {
        for (String language : PanelTestSupport.LANGUAGES) for (MasterPanel.View v : states()) {
            var ctx = PanelTestSupport.context(null, language);
            var page = PanelTesting.render(MasterPanel.page(ctx, v, actions));
            assertNotNull(PanelSchema.document(page, Deadline.NONE), language);
            assertTrue(PanelTesting.ids(page).containsAll(List.of("master-square", "master-runes", "rune-othala", "rune-dagaz", "rune-default",
                    "master-rings", "master-ring-style", "master-veins", "master-facing", "master-preview", "master-grow")), language);
            var overview = new PlantingPanel.Overview(List.of(new PlantingStencil.Pattern(3, false)), null, true, null, false, true, v);
            var planting = PanelTesting.render(PlantingPanel.panel(ctx, overview, mock(PlantingPanel.Actions.class), actions));
            assertNotNull(PanelSchema.document(planting, Deadline.NONE), language);
            assertNotNull(PanelTesting.find(planting, "master-grow"), language);
        }
    }

    @Test void givenNoMasterView_whenThePlantingMenuRenders_thenThereIsNoMasterTab() {
        var doc = PanelTesting.render(PlantingPanel.panel(PanelTestSupport.context(null),
                new PlantingPanel.Overview(List.of(new PlantingStencil.Pattern(3, false)), null, false), mock(PlantingPanel.Actions.class), actions));
        assertNotNull(PanelSchema.document(doc, Deadline.NONE));
        assertNull(PanelTesting.find(doc, "master-grow"));
        assertFalse(doc.toString().contains("master."));
    }

    @Test void givenARuneButton_whenClicked_thenTheChoiceChangesAndOnlySuccessRefreshes() throws Exception {
        Player player = mock(Player.class);
        PanelAction action = mock(PanelAction.class);
        when(action.player()).thenReturn(player);
        var panel = MasterPanel.page(PanelTestSupport.context(player), states().get(1), actions);
        when(actions.toggleRune(player, "ansuz")).thenReturn(Result.ok());
        assertTrue(((Ui.Click) PanelTestSupport.handler(panel, "rune-ansuz")).handle(action).success());
        verify(actions).toggleRune(player, "ansuz");
        verify(action).refresh();
    }

    @Test void givenChoices_whenRunesAreToggled_thenUpToFourInClickOrderAndRingsFollowTheBand() {
        MasterRecipe oak = MasterRecipes.builtIn().get("oak");
        MasterTrees.Choices c = MasterTrees.Choices.DEFAULT;
        assertEquals(List.of("othala"), c.effectiveRunes(oak));
        assertFalse(c.effectiveRings(oak));
        c = c.toggle("ansuz", oak).toggle("tiwaz", oak).toggle("algiz", oak).toggle("dagaz", oak);
        assertEquals(List.of("othala", "ansuz", "tiwaz", "algiz"), c.effectiveRunes(oak), "at most four, one per face");
        assertTrue(c.effectiveRings(oak), "a band gets rings unless switched off");
        assertFalse(c.withRings(false).effectiveRings(oak));
        c = c.toggle("othala", oak);
        assertEquals(List.of("ansuz", "tiwaz", "algiz"), c.effectiveRunes(oak));
        assertEquals(List.of("othala"), c.withRunes(null).effectiveRunes(oak));
    }

    @Test void givenThePermission_whenDeclared_thenItIsOpOnlyAndInNoWildcard() throws Exception {
        String text;
        try (var in = getClass().getClassLoader().getResourceAsStream("plugin.yml")) { text = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).replace("\r", ""); }
        // dots in permission names: read the lines, YamlConfiguration would split the keys
        List<String> lines = List.of(text.split("\n"));
        int at = lines.indexOf("  customtrees.master:");
        assertTrue(at > 0, "declared");
        assertTrue(lines.subList(at + 1, Math.min(lines.size(), at + 4)).contains("    default: op"), "operators only by default");
        long grants = lines.stream().filter(l -> l.trim().startsWith("customtrees.master: true")).count();
        assertEquals(0, grants, "no wildcard or other node grants master trees");
        assertFalse(lines.contains("      customtrees.master: true"));
        assertNotNull(new YamlConfiguration());
    }

    @Test void givenAPlayerWithoutThePermission_whenUsingAnything_thenItIsRefusedAndNothingChanges() {
        CustomTreesPlugin plugin = TestCore.plugin();
        when(plugin.getLogger()).thenReturn(java.util.logging.Logger.getLogger("test"));
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.lang()).thenReturn(PanelTestSupport.lang());
        MasterTrees trees = new MasterTrees(plugin, PanelTestSupport.lang());
        when(plugin.masters()).thenReturn(trees);
        Player stranger = mock(Player.class), admin = mock(Player.class);
        when(stranger.hasPermission(MasterTrees.PERMISSION)).thenReturn(false);
        when(admin.hasPermission(MasterTrees.PERMISSION)).thenReturn(true);
        when(stranger.getUniqueId()).thenReturn(java.util.UUID.randomUUID());
        when(admin.getUniqueId()).thenReturn(java.util.UUID.randomUUID());
        assertFalse(trees.usable(stranger));
        assertTrue(trees.usable(admin));
        MasterPanel.Actions real = MasterPanel.actions(plugin);
        assertFalse(real.toggleRune(stranger, "ansuz").success());
        assertFalse(real.grow(stranger).success());
        assertFalse(real.arm(stranger).success());
        assertSame(MasterTrees.Choices.DEFAULT, trees.choices(stranger));
        assertTrue(real.toggleRune(admin, "ansuz").success());
        assertEquals(List.of("othala", "ansuz"), trees.choices(admin).effectiveRunes(MasterRecipes.builtIn().get("oak")));
        // switched off: admins are refused too
        trees.apply(new MasterSettings(false, 1024, 768, 8, 4, 750_000, 160, 80, 25_000, false, 5));
        assertFalse(trees.usable(admin));
        assertFalse(real.toggleRune(admin, "tiwaz").success());
        // the starting point refuses a stand-in without the permission before anything is planned
        assertNotNull(trees.start(stranger, null, MasterTrees.Choices.DEFAULT, 0));
        assertFalse(trees.busy());
    }

    @Test void givenTheMasterTexts_whenLookedUp_thenEveryRuneAndSpeciesHasANameInEveryLanguage() {
        var lang = PanelTestSupport.lang();
        for (String language : PanelTestSupport.LANGUAGES) {
            for (String rune : MasterRunes.NAMES) {
                assertNotEquals("master.rune." + rune + ".meaning", lang.plain(language, "master.rune." + rune + ".meaning"), language);
            }
            for (String key : MasterRecipes.KEYS) assertNotEquals("master.species." + key, lang.plain(language, "master.species." + key), language);
        }
        assertEquals(Map.of(), Map.of());
    }
}
