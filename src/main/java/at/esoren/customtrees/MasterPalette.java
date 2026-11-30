package at.esoren.customtrees;

import java.util.Locale;
import org.bukkit.Material;

/**
 * Blocks of a master tree (1.53.0): the material of every generator block kind from the recipe's palette, and the
 * block state written into the world. Leaves are always persistent (they never decay, however far from wood), vines
 * hang on the face the plan gives them, strand tips get their head block. States are written as block-state strings
 * so the same code runs on Paper 1.20.6 and 26.x.
 */
final class MasterPalette {
    private MasterPalette() {}

    /** Material per generator kind ({@link MasterGrid} constants). Pure. */
    static Material[] materials(MasterRecipe r) {
        Material[] p = new Material[MasterGrid.KINDS];
        Material log = r.palette().get("log"), wood = r.palette().get("wood"), leaves = r.palette().get("leaves");
        p[MasterGrid.LOG] = log;
        p[MasterGrid.BARK] = wood;
        p[MasterGrid.FALLEN] = wood;
        p[MasterGrid.ROOT] = or(r, "root", log);
        p[MasterGrid.LEAF] = leaves;
        p[MasterGrid.LEAF2] = or(r, "leaves-low", leaves);
        p[MasterGrid.LEAF3] = or(r, "leaves-high", leaves);
        p[MasterGrid.VINE] = or(r, "vine", Material.VINE);
        p[MasterGrid.HANG] = or(r, "hanging", leaves);
        p[MasterGrid.CARPET] = or(r, "carpet", Material.MOSS_CARPET);
        p[MasterGrid.SNOW] = or(r, "snow", Material.SNOW);
        p[MasterGrid.FROG] = r.froglight();
        p[MasterGrid.TERRA] = r.terracotta();
        p[MasterGrid.CHAR1] = Material.BASALT;
        p[MasterGrid.CHAR2] = Material.BLACKSTONE;
        p[MasterGrid.LIGHT] = or(r, "light", Material.SHROOMLIGHT);
        p[MasterGrid.NEST] = or(r, "nest", Material.BEE_NEST);
        Material heart = Material.matchMaterial("creaking_heart");
        p[MasterGrid.HEART] = or(r, "heart", heart != null ? heart : wood);
        p[MasterGrid.UPVINE] = or(r, "up-vine", Material.TWISTING_VINES_PLANT);
        p[MasterGrid.PETAL] = or(r, "petals", Material.PINK_PETALS);
        p[MasterGrid.GLOWV] = or(r, "glow-berries", Material.CAVE_VINES);
        p[MasterGrid.COCOA] = Material.COCOA;
        p[MasterGrid.SPOT] = or(r, "spot", Material.MUSHROOM_STEM);
        p[MasterGrid.MOSSB] = or(r, "moss-block", Material.MOSS_BLOCK);
        p[MasterGrid.RDIRT] = or(r, "rooted-dirt", Material.ROOTED_DIRT);
        p[MasterGrid.HROOT] = or(r, "hanging-roots", Material.HANGING_ROOTS);
        p[MasterGrid.PROPAGULE] = or(r, "propagule", Material.MANGROVE_PROPAGULE);
        return p;
    }

    private static Material or(MasterRecipe r, String key, Material fallback) {
        Material m = r.palette().get(key);
        return m != null ? m : fallback;
    }

    /** Leaves never decay in a master tree (pure check used by the tests and the block state). */
    static boolean persistentLeaves(Material m) { return m.name().endsWith("_LEAVES"); }

    /** Block-state string of a planned block, e.g. {@code minecraft:oak_leaves[persistent=true]}. Pure. */
    static String state(Material m, int kind, int extra) {
        String name = m.name().toLowerCase(Locale.ROOT);
        String id = "minecraft:" + name;
        if (persistentLeaves(m)) return id + "[persistent=true]";
        switch (name) {
            case "vine" -> {
                int f = extra & 31;
                if (f == 0) return null; // nothing to hang on: left out
                return id + "[north=" + ((f & MasterPlan.NORTH) != 0) + ",east=" + ((f & MasterPlan.EAST) != 0) + ",south=" + ((f & MasterPlan.SOUTH) != 0)
                        + ",west=" + ((f & MasterPlan.WEST) != 0) + ",up=" + ((f & MasterPlan.UP) != 0) + "]";
            }
            case "weeping_vines_plant" -> { return (extra & 32) != 0 ? "minecraft:weeping_vines[age=25]" : id; }
            case "twisting_vines_plant" -> { return (extra & 1) != 0 ? "minecraft:twisting_vines[age=25]" : id; }
            case "cave_vines", "cave_vines_plant" -> {
                boolean tip = (extra & 1) != 0, berries = (extra & 2) != 0;
                return (tip ? "minecraft:cave_vines[age=25," : "minecraft:cave_vines_plant[") + "berries=" + berries + "]";
            }
            case "pale_hanging_moss" -> { return id + "[tip=" + ((extra & 1) != 0) + "]"; }
            case "mangrove_propagule" -> { return id + "[hanging=true,age=4]"; }
            case "cocoa" -> {
                String facing = switch (extra) { case 1 -> "north"; case 2 -> "east"; case 3 -> "south"; default -> "west"; };
                return id + "[facing=" + facing + ",age=2]";
            }
            case "pink_petals" -> {
                int amount = Math.max(1, Math.min(4, extra & 3) + 1);
                String facing = switch ((extra >> 2) & 3) { case 0 -> "north"; case 1 -> "east"; case 2 -> "south"; default -> "west"; };
                return id + "[flower_amount=" + amount + ",facing=" + facing + "]";
            }
            case "basalt" -> { return id + "[axis=y]"; }
            default -> { return null; } // the material's default state
        }
    }

    /** Whether a material is wood of a tree (counts as a log for CoreProtect and the drop rules). */
    static boolean woodLike(Material m) { return WorldTreeGrowth.woodLike(m); }
}
