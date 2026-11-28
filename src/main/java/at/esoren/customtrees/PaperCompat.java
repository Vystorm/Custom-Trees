package at.esoren.customtrees;

import Vystorm.vystorm_core.compat.ServerCompat;
import java.util.EnumSet;
import java.util.Set;
import org.bukkit.Material;
import org.bukkit.TreeType;
import org.bukkit.block.data.BlockData;

final class PaperCompat {
    static final Material PALE_HANGING_MOSS = material("PALE_HANGING_MOSS");
    /** Null before 1.21.4 (Paper 1.20.6): no hearts there. */
    static final Material CREAKING_HEART = material("CREAKING_HEART");

    private PaperCompat() {}

    static Material material(String name) { return ServerCompat.material(name, null); }

    static String key(org.bukkit.Keyed value) { return value.getKey().toString(); }

    static Set<Material> materials(Material... values) {
        Set<Material> result = EnumSet.noneOf(Material.class);
        for (Material value : values) if (value != null) result.add(value);
        return result;
    }

    static TreeType treeType(String name, TreeType fallback) {
        try { return TreeType.valueOf(name); }
        catch (IllegalArgumentException ignored) { return fallback; }
    }

    interface Blocks {
        BlockData hangingMoss(Material material, boolean tip);
    }

    private static final class Holder {
        static final Blocks BLOCKS = selectBlocks(ServerCompat.hasClass("org.bukkit.block.data.type.HangingMoss"));
    }

    static Blocks blocks() { return Holder.BLOCKS; }

    /** Block data of a creaking heart as vanilla generates it in pale oak trunks. */
    @FunctionalInterface
    interface Hearts {
        BlockData heart(Material material);
    }

    private static final class HeartHolder {
        static final Hearts HEARTS = selectHearts(ServerCompat.hasClass("org.bukkit.block.data.type.CreakingHeart$State"));
    }

    static Hearts hearts() { return HeartHolder.HEARTS; }

    /**
     * 1.21.5 and later: axis y, {@code natural=true}, {@code creaking_heart_state=dormant} (what vanilla's tree decorator
     * sets; the heart wakes at night by itself). Older servers with the block: axis y only.
     */
    static Hearts selectHearts(boolean modern) {
        if (modern) {
            try {
                return (Hearts) Class.forName("at.esoren.customtrees.ModernHearts").getDeclaredConstructor().newInstance();
            } catch (ReflectiveOperationException | LinkageError failure) {
                // fall through to the plain block
            }
        }
        return material -> {
            BlockData data = material.createBlockData();
            if (data instanceof org.bukkit.block.data.Orientable orientable) orientable.setAxis(org.bukkit.Axis.Y);
            return data;
        };
    }

    static Blocks selectBlocks(boolean hangingMoss) {
        if (hangingMoss) {
            try {
                return (Blocks) Class.forName("at.esoren.customtrees.ModernBlocks").getDeclaredConstructor().newInstance();
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException("Cannot load block adapter", failure);
            }
        }
        return (material, tip) -> material.createBlockData();
    }
}
