package at.esoren.customtrees;

import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructurePos;

import java.util.ArrayList;
import java.util.List;

/** Trunk sizes of grown trees: how wide the trunk of a growth class is, and the block square a trunk of that width covers. Pure. */
final class GiantTrunks {
    private GiantTrunks() {}

    /** Trunk width of a growth for its hearts and cocoa: the sapling square, 0 for shrubs and hedges (no trunk). */
    static int trunkWidth(CoalGrowthCosts.GrowthClass growthClass, int saplings) {
        return switch (growthClass) {
            case NORMAL -> saplings == 1 ? 1 : 0;
            case MEDIUM -> 2;
            case GIANT -> 3;
            case COLOSSAL -> 5;
            default -> 0;
        };
    }

    static List<StructurePos> square(int x, int y, int z, int width) {
        List<StructurePos> positions = new ArrayList<>(width * width);
        for (int dx = 0; dx < width; dx++) {
            for (int dz = 0; dz < width; dz++) {
                positions.add(new StructurePos(x + dx, y, z + dz));
            }
        }
        return positions;
    }
}
