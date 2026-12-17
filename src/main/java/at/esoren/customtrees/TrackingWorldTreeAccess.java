package at.esoren.customtrees;

import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructureAccess;
import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructurePos;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;

/** Access on the real world after the growth was applied; used for glowstone decoration. */
final class TrackingWorldTreeAccess implements StructureAccess {
    final World world;
    final Set<StructurePos> changedPositions = new HashSet<>();
    final List<StructurePos> glowstonePositions = new ArrayList<>();

    TrackingWorldTreeAccess(World world) {
        this.world = world;
    }

    void markChanged(StructurePos position) {
        changedPositions.add(position);
    }

    @Override
    public Material getType(int x, int y, int z) {
        return contains(x, y, z) ? world.getBlockAt(x, y, z).getType() : Material.BARRIER;
    }

    @Override
    public void setType(int x, int y, int z, Material material) {
        if (!contains(x, y, z)) {
            return;
        }
        world.getBlockAt(x, y, z).setType(material, false);
        changedPositions.add(new StructurePos(x, y, z));
        if (material == Material.GLOWSTONE) {
            glowstonePositions.add(new StructurePos(x, y, z));
        }
    }

    @Override
    public void setBlockData(int x, int y, int z, BlockData data) {
        if (!contains(x, y, z)) {
            return;
        }
        world.getBlockAt(x, y, z).setBlockData(data, false);
        changedPositions.add(new StructurePos(x, y, z));
    }

    @Override
    public boolean contains(int x, int y, int z) {
        return y >= world.getMinHeight() && y < world.getMaxHeight() && world.isChunkLoaded(x >> 4, z >> 4);
    }

    @Override
    public int getLightLevel(int x, int y, int z) {
        return contains(x, y, z) ? world.getBlockAt(x, y, z).getLightLevel() : 0;
    }

    Set<StructurePos> changedPositions() {
        return changedPositions;
    }

    List<StructurePos> glowstonePositions() {
        return glowstonePositions;
    }
}
