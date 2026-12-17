package at.esoren.customtrees;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructurePos;
import java.util.List;
import org.junit.jupiter.api.Test;

class GiantTrunksTest {
    @Test void givenEachGrowthClass_whenAskingForTheTrunk_thenItHasItsWidth() {
        assertEquals(1, GiantTrunks.trunkWidth(CoalGrowthCosts.GrowthClass.NORMAL, 1));
        assertEquals(0, GiantTrunks.trunkWidth(CoalGrowthCosts.GrowthClass.NORMAL, 4), "a normal tree from several saplings has no fixed trunk");
        assertEquals(2, GiantTrunks.trunkWidth(CoalGrowthCosts.GrowthClass.MEDIUM, 4));
        assertEquals(3, GiantTrunks.trunkWidth(CoalGrowthCosts.GrowthClass.GIANT, 9));
        assertEquals(5, GiantTrunks.trunkWidth(CoalGrowthCosts.GrowthClass.COLOSSAL, 25));
    }

    @Test void givenACorner_whenMakingASquare_thenItCoversWidthTimesWidthBlocksOnOneLevel() {
        List<StructurePos> square = GiantTrunks.square(10, 64, -3, 3);
        assertEquals(9, square.size());
        assertTrue(square.stream().allMatch(p -> p.y() == 64));
        assertEquals(new StructurePos(10, 64, -3), square.getFirst());
        assertEquals(new StructurePos(12, 64, -1), square.getLast());
    }

    @Test void givenWidthZero_whenMakingASquare_thenItIsEmpty() {
        assertTrue(GiantTrunks.square(0, 0, 0, 0).isEmpty());
    }
}
