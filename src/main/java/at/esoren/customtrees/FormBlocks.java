package at.esoren.customtrees;

import org.bukkit.Material;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Ageable;
import org.bukkit.block.data.MultipleFacing;
import org.bukkit.block.data.Orientable;
import org.bukkit.block.data.type.Leaves;

final class FormBlocks {
    private FormBlocks() {}

    /** The block of one plan cell with the form's palette; null when the palette has nothing for it. */
    static BlockData data(BlockPlan plan, FormPos p, BlockPlan.Cell cell, TreeForm.Palette palette, boolean water) {
        {
            BlockData data;
            switch (cell.kind()) {
                case LOG -> {
                    data = palette.log().createBlockData();
                    if (data instanceof Orientable orientable) orientable.setAxis(cell.axis());
                }
                case WOOD -> data = palette.wood().createBlockData();
                case LEAVES, FLOWERING_LEAVES -> {
                    Material m = cell.kind() == BlockPlan.Kind.FLOWERING_LEAVES && palette.flowering() != null ? palette.flowering() : palette.leaves();
                    data = m.createBlockData();
                    if (data instanceof Leaves leaf) {
                        leaf.setPersistent(false);
                        leaf.setDistance(Math.max(1, Math.min(7, cell.distance())));
                    }
                }
                case CAP -> data = palette.leaves().createBlockData();
                case LIGHT -> {
                    if (palette.light() == null) return null;
                    data = palette.light().createBlockData();
                }
                case RISING -> {
                    if (palette.rising() == null) return null;
                    // the top of a twisting vine column is the growing tip, the blocks below it the plant
                    boolean tip = !isKind(plan, p.add(0, 1, 0), BlockPlan.Kind.RISING);
                    data = (tip ? palette.rising() : plantOf(palette.rising())).createBlockData();
                }
                case ROOT -> data = (palette.root() == null ? palette.log() : palette.root()).createBlockData();
                case HANGING -> {
                    if (palette.hanging() == null) return null;
                    boolean tip = !isKind(plan, p.add(0, -1, 0), BlockPlan.Kind.HANGING);
                    data = (tip ? palette.hanging() : plantOf(palette.hanging())).createBlockData();
                    if (data instanceof org.bukkit.block.data.Hangable hangable) hangable.setHanging(true);
                    if (data instanceof Ageable ageable && palette.hanging() == Material.MANGROVE_PROPAGULE) ageable.setAge(Math.min(ageable.getMaximumAge(), 2));
                }
                case BEE_NEST -> {
                    data = Material.BEE_NEST.createBlockData();
                    if (data instanceof org.bukkit.block.data.Directional d && cell.face() != null) d.setFacing(cell.face());
                }
                default -> {
                    data = Material.VINE.createBlockData();
                    if (data instanceof MultipleFacing facing) facing.setFace(cell.face(), true);
                }
            }
            if (data instanceof org.bukkit.block.data.Waterlogged wet) wet.setWaterlogged(water);
            mushroomFaces(plan, p, data);
            return data;
        }
    }

    /** Huge mushroom blocks and stems: the skin outside, the pores where they touch another block of the same tree. */
    static void mushroomFaces(BlockPlan plan, FormPos p, BlockData data) {
        if (!(data instanceof MultipleFacing faces) || !(data.getMaterial() == Material.MUSHROOM_STEM
                || data.getMaterial() == Material.RED_MUSHROOM_BLOCK || data.getMaterial() == Material.BROWN_MUSHROOM_BLOCK)) return;
        for (org.bukkit.block.BlockFace face : faces.getAllowedFaces()) {
            BlockPlan.Cell n = plan.cells.get(p.add(face.getModX(), face.getModY(), face.getModZ()));
            boolean inner = n != null && (n.wood() || n.kind() == BlockPlan.Kind.CAP);
            boolean stemEnd = data.getMaterial() == Material.MUSHROOM_STEM && (face == org.bukkit.block.BlockFace.UP || face == org.bukkit.block.BlockFace.DOWN);
            faces.setFace(face, !inner && !stemEnd);
        }
    }

    private static boolean isKind(BlockPlan plan, FormPos pos, BlockPlan.Kind kind) {
        BlockPlan.Cell c = plan.cells.get(pos);
        return c != null && c.kind() == kind;
    }

    /** The plant block below a growing vine tip (weeping and twisting vines); other blocks stand for themselves. */
    static Material plantOf(Material tip) {
        if (tip == Material.WEEPING_VINES) return Material.WEEPING_VINES_PLANT;
        if (tip == Material.TWISTING_VINES) return Material.TWISTING_VINES_PLANT;
        return tip;
    }
}
