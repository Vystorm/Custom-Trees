package at.esoren.customtrees;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.panel.PanelAction;
import Vystorm.vystorm_core.panel.PanelTesting;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import java.util.List;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

class PlantingPanelTest {
    private final PlantingPanel.Actions actions = mock(PlantingPanel.Actions.class);
    private final PlantingStencil.Pattern square = new PlantingStencil.Pattern(3, false);
    private final PlantingStencil.Pattern hedge = new PlantingStencil.Pattern(8, true);

    PlantingPanelTest() {
        when(actions.status(null)).thenReturn("8 plants, 30 seconds, single use");
        when(actions.description(null, null)).thenReturn("Two parents for one offspring");
    }

    @Test void givenAllowedFormations_whenRendered_thenTabsCountsActiveSelectionAndNavigationAreShown() {
        var doc = PanelTesting.render(PlantingPanel.panel(PanelTestSupport.context(null),
                new PlantingPanel.Overview(List.of(square, hedge), hedge, true), actions));
        assertTrue(PanelTesting.ids(doc).containsAll(List.of("formations", "arm-3x3", "arm-hedge8", "active-hedge8", "off", "herbarium")));
        assertEquals("hedges", PanelTesting.find(doc, "formations").get("selected").getAsString());
        assertTrue(doc.toString().contains("Uses 9 plants of one kind"));
        assertTrue(doc.toString().contains("Uses 8 plants of one kind"));
        assertTrue(doc.toString().contains("Grows: 3×3 giant"));
        assertNull(PanelTesting.find(doc, "arm-10x10"));
    }

    @Test void givenNoHedgesOrHerbarium_whenRendered_thenUnavailableChoicesAreOmitted() {
        var doc = PanelTesting.render(PlantingPanel.panel(PanelTestSupport.context(null),
                new PlantingPanel.Overview(List.of(square), null, false), actions));
        assertNull(PanelTesting.find(doc, "herbarium"));
        assertFalse(doc.toString().contains("Hedge rows"));
        assertFalse(doc.toString().contains("active-"));
        assertEquals("No planting pattern selected.", PanelTesting.plain(PanelTesting.find(doc, "selection").get("text")));
    }

    @Test void menuPolish_offOnlyWhileActive_noSubtitle_hedgeLengthHasOwnLabel() {
        var idle = PanelTesting.render(PlantingPanel.panel(PanelTestSupport.context(null),
                new PlantingPanel.Overview(List.of(square), null, false), actions));
        assertTrue(PanelTesting.find(idle, "off").has("disabled") && PanelTesting.find(idle, "off").get("disabled").getAsBoolean());
        assertFalse(idle.toString().contains("Plant a square or hedge row with one sapling"));
        var hedge4 = new PlantingStencil.Pattern(4, true);
        when(actions.hedgeLength(null)).thenReturn(8);
        var armed = PanelTesting.render(PlantingPanel.panel(PanelTestSupport.context(null),
                new PlantingPanel.Overview(List.of(square, hedge4, hedge), square, false), actions));
        var off = PanelTesting.find(armed, "off");
        assertFalse(off.has("disabled") && off.get("disabled").getAsBoolean());
        assertEquals("Length", PanelTesting.plain(PanelTesting.find(armed, "hedge-length").get("label")));
    }

    @Test void givenSelectionButton_whenActionSucceedsOrFails_thenOnlySuccessfulChangesRefresh() throws Exception {
        Player player = mock(Player.class);
        PanelAction action = mock(PanelAction.class);
        when(action.player()).thenReturn(player);
        var panel = PlantingPanel.panel(PanelTestSupport.context(player), new PlantingPanel.Overview(List.of(square), null, false), actions);
        var arm = (Ui.Click) PanelTestSupport.handler(panel, "arm-3x3");
        when(actions.arm(player, square)).thenReturn(Result.error("disabled"), Result.ok());
        assertFalse(arm.handle(action).success());
        verify(action, never()).refresh();
        assertTrue(arm.handle(action).success());
        verify(action).refresh();
        when(actions.disarm(player)).thenReturn(Result.ok());
        assertTrue(((Ui.Click) PanelTestSupport.handler(panel, "off")).handle(action).success());
        verify(actions).disarm(player);
        verify(action, times(2)).refresh();
    }

    private final PlantingHelper.SaplingChoice choice = new PlantingHelper.SaplingChoice(GrowthSapling.CrownForm.WINDSWEPT, GrowthSapling.GrowthClass.GIANT);

    @Test void givenSaplingAndBreedingAllowed_whenRendered_thenSaplingTabHasBothChoicesMakeAndBreed() {
        for (boolean list : new boolean[]{false, true}) {
            var doc = PanelTesting.render(PlantingPanel.panel(PanelTestSupport.context(null),
                    new PlantingPanel.Overview(List.of(square), null, false, choice, true, list), actions));
            assertTrue(PanelTesting.find(doc, "breed").has("confirm"));
            assertTrue(PanelTesting.ids(doc).containsAll(List.of("sapling-form", "sapling-size", "sapling-make", "breed")));
            assertEquals("windswept", PanelTesting.find(doc, "sapling-form").get("value").getAsString());
            assertEquals("giant", PanelTesting.find(doc, "sapling-size").get("value").getAsString());
            assertTrue(doc.toString().contains("Make sapling"));
            assertTrue(doc.toString().contains("Open-grown"));
            assertTrue(doc.toString().contains("Colossal"));
            assertEquals(list, doc.toString().contains("\"layout\":\"list\""));
        }
    }

    @Test void givenNoSaplingPermissionOrSwitch_whenRendered_thenOnlyAllowedPartsOfTheSaplingTabAreShown() {
        var none = PanelTesting.render(PlantingPanel.panel(PanelTestSupport.context(null),
                new PlantingPanel.Overview(List.of(square), null, false, null, false, true), actions));
        assertNull(PanelTesting.find(none, "sapling-form"));
        assertNull(PanelTesting.find(none, "breed"));
        assertFalse(none.toString().contains("Sapling profile"));
        var breedOnly = PanelTesting.render(PlantingPanel.panel(PanelTestSupport.context(null),
                new PlantingPanel.Overview(List.of(square), null, false, null, true, true), actions));
        assertNull(PanelTesting.find(breedOnly, "sapling-make"));
        assertNotNull(PanelTesting.find(breedOnly, "breed"));
    }

    @SuppressWarnings("unchecked")
    @Test void givenSaplingControls_whenUsed_thenChoicesAreStoredAndTheCommandActionsRun() throws Exception {
        Player player = mock(Player.class);
        PanelAction action = mock(PanelAction.class);
        when(action.player()).thenReturn(player);
        var panel = PlantingPanel.panel(PanelTestSupport.context(player), new PlantingPanel.Overview(List.of(square), null, false, choice, true, true), actions);
        when(actions.chooseForm(player, GrowthSapling.CrownForm.OPEN_GROWN)).thenReturn(Result.ok());
        when(actions.chooseSize(player, GrowthSapling.GrowthClass.COLOSSAL)).thenReturn(Result.error("no"));
        assertTrue(((Ui.Change<String>) PanelTestSupport.handler(panel, "sapling-form")).handle(action, "open_grown").success());
        verify(action).refresh();
        assertFalse(((Ui.Change<String>) PanelTestSupport.handler(panel, "sapling-size")).handle(action, "colossal").success());
        verify(action, times(1)).refresh();
        when(actions.makeSapling(player)).thenReturn(Result.ok());
        when(actions.breed(player, null)).thenReturn(Result.ok());
        assertTrue(((Ui.Click) PanelTestSupport.handler(panel, "sapling-make")).handle(action).success());
        assertTrue(((Ui.Click) PanelTestSupport.handler(panel, "breed")).handle(action).success());
        verify(actions).makeSapling(player);
        verify(actions).breed(player, null);
    }

    @Test void givenSaplingChoice_whenCycled_thenItWrapsBothWaysAndGivesTheCommandWords() {
        var start = PlantingHelper.SaplingChoice.DEFAULT;
        assertEquals("random", start.formWord());
        assertEquals("normal", start.sizeWord());
        assertEquals(GrowthSapling.CrownForm.ANCIENT, start.nextForm(-1).form());
        assertEquals(GrowthSapling.CrownForm.OPEN_GROWN, start.nextForm(1).form());
        assertEquals(GrowthSapling.GrowthClass.COLOSSAL, start.nextSize(-1).size());
        assertEquals(GrowthSapling.GrowthClass.NORMAL, start.nextSize(4).size());
        assertEquals("open_grown", start.nextForm(1).formWord());
        assertEquals(GrowthSapling.CrownForm.OPEN_GROWN, GrowthSapling.CrownForm.parseCommand(start.nextForm(1).formWord()));
    }

    @Test void givenSevenLanguages_whenSaplingTabRendered_thenLabelsAreTranslatedAndFitScreenTiles() {
        for (String language : PanelTestSupport.LANGUAGES) {
            var ctx = PanelTestSupport.context(null, language);
            var doc = PanelTesting.render(PlantingPanel.panel(ctx, new PlantingPanel.Overview(List.of(square, hedge), null, true, choice, true, true), actions));
            assertFalse(doc.toString().contains("planting."), language);
            assertFalse(doc.toString().contains("growth-sapling."), language);
            for (String key : List.of("planting.sapling-tab", "planting.sapling-form", "planting.sapling-size", "planting.sapling-make", "planting.breed")) {
                String label = ctx.text(key);
                assertTrue(label.codePointCount(0, label.length()) <= 14, language + " " + key + ": " + label);
            }
        }
    }

    @Test void givenSevenLanguages_whenRendered_thenAllDocumentsValidateWithTranslatedLabels() {
        for (String language : PanelTestSupport.LANGUAGES) {
            var ctx = PanelTestSupport.context(null, language);
            var doc = PanelTesting.render(PlantingPanel.panel(ctx, new PlantingPanel.Overview(List.of(square, hedge), square, true), actions));
            assertEquals(ctx.text("panel.active"), PanelTesting.plain(PanelTesting.find(doc, "active-3x3").get("text")));
            assertFalse(doc.toString().contains("panel."), language);
        }
    }
}
