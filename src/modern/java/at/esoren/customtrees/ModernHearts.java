package at.esoren.customtrees;

import org.bukkit.Axis;
import org.bukkit.Material;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Orientable;
import org.bukkit.block.data.type.CreakingHeart;

/**
 * Creaking heart as vanilla's tree decorator places it: upright, natural, dormant (it wakes at night by itself).
 * {@link PaperCompat#selectHearts} loads it only when {@code CreakingHeart$State} exists; the newer types are also
 * caught here, so a server without them gets a plain upright heart instead of an error.
 */
final class ModernHearts implements PaperCompat.Hearts {
    @Override public BlockData heart(Material material) {
        BlockData data = material.createBlockData();
        try {
            if (data instanceof CreakingHeart heart) {
                heart.setAxis(Axis.Y);
                heart.setNatural(true);
                heart.setCreakingHeartState(CreakingHeart.State.DORMANT);
                return heart;
            }
        } catch (LinkageError olderApi) {
            // no CreakingHeart state on this server: fall through
        }
        if (data instanceof Orientable orientable) orientable.setAxis(Axis.Y);
        return data;
    }
}
