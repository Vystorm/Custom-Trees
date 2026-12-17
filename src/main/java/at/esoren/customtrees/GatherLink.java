package at.esoren.customtrees;

import Vystorm.vystorm_core.offer.GatherEvent;
import Vystorm.vystorm_core.offer.GatherProbe;
import Vystorm.vystorm_core.offer.GatherSource;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;

/**
 * Reports felled trees and picked fruit to skill and quest plugins through Core's {@link GatherEvent}, once the blocks
 * are really gone. The timber's break events are marked as {@link GatherProbe} then, so nothing counts twice and a fell
 * that is refused counts nothing.
 *
 * <p>The only class that names Core 0.88.2 types: loaded only after the caller asked CoreApi.has(..), never before: with an older Core even loading this class fails. With an older Core the plain
 * {@link TimberBreakEvent} counts, as before.
 */
final class GatherLink {
    private static final class Probe extends TimberBreakEvent implements GatherProbe {
        Probe(Block block, Player player) { super(block, player); }
    }

    private GatherLink() {}

    static TimberBreakEvent probe(Block block, Player player) { return new Probe(block, player); }

    static void offer(CustomTreesPlugin plugin) {
        plugin.core().offers().offer(plugin.owner(), GatherSource.CONTRACT, new GatherSource() {
            @Override public Set<GatherEvent.Kind> kinds() { return Set.of(GatherEvent.Kind.CHOP, GatherEvent.Kind.HARVEST); }
        });
    }

    /** One event per material of the tree, with the positions that are gone. */
    static void felled(CustomTreesPlugin plugin, Player player, Map<Material, List<Location>> gone) {
        gone.forEach((material, blocks) -> plugin.core().offers().gathered(plugin.owner(), player,
                TimberBlocks.leaves(material) ? GatherEvent.Kind.OTHER : GatherEvent.Kind.CHOP, material, blocks));
    }

    static void picked(CustomTreesPlugin plugin, Player player, Material fruit, int amount) {
        plugin.core().offers().gathered(plugin.owner(), player, GatherEvent.Kind.HARVEST, fruit, amount);
    }
}
