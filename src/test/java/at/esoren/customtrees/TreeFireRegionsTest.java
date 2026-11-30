package at.esoren.customtrees;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.region.Region;
import Vystorm.vystorm_core.region.RegionPriority;
import Vystorm.vystorm_core.region.RegionService;
import Vystorm.vystorm_core.region.RegionShape;
import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TreeFireRegionsTest {
    private final UUID worldId = UUID.randomUUID();
    private final World world = mock(World.class);
    { when(world.getUID()).thenReturn(worldId); }

    private Block block(int x, int y, int z) {
        Block b = mock(Block.class);
        when(b.getWorld()).thenReturn(world); when(b.getX()).thenReturn(x); when(b.getY()).thenReturn(y); when(b.getZ()).thenReturn(z);
        return b;
    }

    /** A 5x5 tree: trunk at 100..104 / 64, crown up to y 110, reaching into the next chunk east. */
    private TreeFireRegions.Guard grow(TreeFireRegions fire) {
        List<Block> blocks = new ArrayList<>();
        for (int y = 64; y <= 110; y++) blocks.add(block(102, y, 102));
        blocks.add(block(118, 100, 102));
        List<Long> base = new ArrayList<>();
        for (int x = 100; x < 105; x++) for (int z = 100; z < 105; z++) base.add(MasterRegistry.pos(x, 64, z));
        return fire.grown("colossal", world, "oak", blocks, base);
    }

    @Test void givenAGrownTree_whenLookedUp_thenOnlyItsChunksAndItsHeightAreProtected() {
        TreeFireRegions fire = new TreeFireRegions(null, s -> { }, null);
        assertNull(fire.at(worldId, 102, 80, 102), "nothing before");
        TreeFireRegions.Guard g = grow(fire);
        assertNotNull(g);
        assertNotNull(fire.at(worldId, 102, 80, 102));
        assertNotNull(fire.at(worldId, 120, 100, 100), "the next chunk east holds a crown block");
        assertNull(fire.at(worldId, 102, 111, 102), "above the top");
        assertNull(fire.at(worldId, 102, 63, 102), "below the lowest block");
        assertNull(fire.at(worldId, 140, 80, 102), "a chunk without tree blocks");
        assertNull(fire.at(UUID.randomUUID(), 102, 80, 102), "another world");
        fire.remove(g.id());
        assertNull(fire.at(worldId, 102, 80, 102));
        assertNull(fire.grown("colossal", world, "red_mushroom", List.of(block(1, 1, 1)), List.of()), "mushrooms and fungi do not burn anyway");
    }

    @Test void givenTheFile_whenTheServerRestarts_thenTheTreesAreProtectedAgain(@TempDir File folder) {
        TreeFireRegions fire = new TreeFireRegions(folder, s -> { }, null);
        TreeFireRegions.Guard g = grow(fire);
        assertTrue(new File(folder, "fire-trees.yml").isFile());
        TreeFireRegions again = new TreeFireRegions(folder, s -> { }, null);
        again.load();
        assertNotNull(again.at(worldId, 102, 80, 102));
        assertEquals(g.base(), again.get(g.id()).base());
        again.remove(g.id());
        TreeFireRegions third = new TreeFireRegions(folder, s -> { }, null);
        third.load();
        assertNull(third.at(worldId, 102, 80, 102), "a removed tree stays removed after the next start");
    }

    @Test void givenFireInsideAndOutside_whenTheEventsArrive_thenOnlySpreadAndBurningInsideAreStopped() {
        TreeFireRegions fire = new TreeFireRegions(null, s -> { }, null);
        grow(fire);
        Block leaf = block(102, 100, 102), outside = block(140, 100, 102), fireBlock = block(103, 100, 102), lava = block(103, 100, 103);
        when(fireBlock.getType()).thenReturn(Material.FIRE);
        when(lava.getType()).thenReturn(Material.LAVA);

        BlockBurnEvent burn = new BlockBurnEvent(leaf, fireBlock);
        fire.onBurn(burn); assertTrue(burn.isCancelled());
        BlockBurnEvent burnOut = new BlockBurnEvent(outside, fireBlock);
        fire.onBurn(burnOut); assertFalse(burnOut.isCancelled(), "an ordinary tree outside burns");

        BlockSpreadEvent spread = new BlockSpreadEvent(leaf, fireBlock, mock(BlockState.class));
        fire.onSpread(spread); assertTrue(spread.isCancelled());
        BlockSpreadEvent grass = new BlockSpreadEvent(leaf, lava, mock(BlockState.class));
        fire.onSpread(grass); assertFalse(grass.isCancelled(), "only fire spreading is stopped");

        for (var cause : new BlockIgniteEvent.IgniteCause[]{BlockIgniteEvent.IgniteCause.SPREAD, BlockIgniteEvent.IgniteCause.LAVA, BlockIgniteEvent.IgniteCause.LIGHTNING}) {
            BlockIgniteEvent ignite = new BlockIgniteEvent(leaf, cause, (org.bukkit.entity.Entity) null);
            fire.onIgnite(ignite); assertTrue(ignite.isCancelled(), cause.name());
        }
        BlockIgniteEvent byHand = new BlockIgniteEvent(leaf, BlockIgniteEvent.IgniteCause.FLINT_AND_STEEL, (org.bukkit.entity.Entity) null);
        fire.onIgnite(byHand); assertFalse(byHand.isCancelled(), "lighting a fire by hand stays possible");

        fire.enabled(false);
        BlockBurnEvent off = new BlockBurnEvent(leaf, fireBlock);
        fire.onBurn(off); assertFalse(off.isCancelled(), "switched off");
    }

    @Test void givenAFelledTree_whenItsBaseIsNoWoodAnyMore_thenTheRegionEnds() {
        TreeFireRegions fire = new TreeFireRegions(null, s -> { }, null);
        TreeFireRegions.Guard g = grow(fire);
        Set<Long> wood = new HashSet<>(g.base());
        fire.check(worldId, 102, 102, wood::contains);
        assertNotNull(fire.get(g.id()), "standing");
        wood.clear();
        wood.add(g.base().get(7));
        fire.check(worldId, 102, 102, wood::contains);
        assertNotNull(fire.get(g.id()), "one base log left: still a tree");
        wood.clear();
        fire.check(worldId, 102, 102, wood::contains);
        assertNull(fire.get(g.id()), "gone");
        assertNull(fire.at(worldId, 102, 80, 102));
        int[] p = TreeFireRegions.unpack(MasterRegistry.pos(-1234, -60, 5678));
        assertArrayEquals(new int[]{-1234, -60, 5678}, p);
    }

    @Test void givenCoreRegions_whenATreeGrows_thenOneRegionWithFireDeniedIsPublished_andAHigherAreaThatAllowsFireDecides() {
        RegionService service = RegionService.get();
        TreeFireRegions fire = new TreeFireRegions(null, s -> { }, null);
        fire.regions(service);
        TreeFireRegions.Guard g = grow(fire);
        try {
            var published = service.get(TreeFireRegions.KIND, "customtrees." + g.id());
            assertTrue(published.isPresent());
            assertEquals(Boolean.FALSE, published.get().flags().get("fire"));
            assertEquals(RegionPriority.DEFAULT, published.get().priority(), "lowest priority: protects nothing else and yields to areas");
            Block leaf = block(102, 100, 102);
            assertTrue(fire.denied(leaf));
            // a protection area above it that explicitly allows fire wins
            Region area = Region.of("claim", "fire-allowed", new RegionShape.Box(worldId, 90, 0, 90, 130, 200, 130)).withPriority(RegionPriority.CITY).withFlags(Map.of("fire", true));
            service.register(null, area);
            assertFalse(fire.denied(leaf));
            service.unregister("claim", "fire-allowed");
            assertTrue(fire.denied(leaf));
            fire.remove(g.id());
            assertTrue(service.get(TreeFireRegions.KIND, "customtrees." + g.id()).isEmpty(), "removed with the tree");
        } finally {
            service.unregister(TreeFireRegions.KIND, "customtrees." + g.id());
        }
    }
}
