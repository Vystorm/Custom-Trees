package at.esoren.customtrees;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

/** Wave 3 wish: fallen saplings take root (forest-spread). */
class ForestSpreadTest {
    /** A tiny world: blocks by position, everything else air; sky light 15 unless set. */
    static final class Patch {
        final Map<List<Integer>, Material> blocks = new HashMap<>();
        int skyLight = 15;
        Block at(int x, int y, int z) {
            Block b = mock(Block.class);
            when(b.getType()).thenAnswer(i -> blocks.getOrDefault(List.of(x, y, z), Material.AIR));
            when(b.getLightFromSky()).thenAnswer(i -> (byte) skyLight);
            when(b.getRelative(anyInt(), anyInt(), anyInt())).thenAnswer(i -> at(x + (int) i.getArgument(0), y + (int) i.getArgument(1), z + (int) i.getArgument(2)));
            return b;
        }
        Patch floor(Material m) { for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) blocks.put(List.of(x, -1, z), m); return this; }
    }

    @Test void saplingsAndGround() {
        assertTrue(ForestSpread.sapling(Material.OAK_SAPLING));
        assertTrue(ForestSpread.sapling(Material.CHERRY_SAPLING));
        assertTrue(ForestSpread.sapling(Material.MANGROVE_PROPAGULE));
        assertFalse(ForestSpread.sapling(Material.APPLE));
        assertTrue(ForestSpread.fits(Material.OAK_SAPLING, new Patch().floor(Material.GRASS_BLOCK).at(0, 0, 0)));
        assertFalse(ForestSpread.fits(Material.OAK_SAPLING, new Patch().floor(Material.DIRT_PATH).at(0, 0, 0)), "paths stay free");
        assertFalse(ForestSpread.fits(Material.OAK_SAPLING, new Patch().floor(Material.FARMLAND).at(0, 0, 0)), "fields stay free");
        assertFalse(ForestSpread.fits(Material.OAK_SAPLING, new Patch().floor(Material.MUD).at(0, 0, 0)));
        assertTrue(ForestSpread.fits(Material.MANGROVE_PROPAGULE, new Patch().floor(Material.MUD).at(0, 0, 0)));
    }

    @Test void noRootsInCavesOnBlocksOrNextToTrees() {
        Patch dark = new Patch().floor(Material.GRASS_BLOCK);
        dark.skyLight = 4;
        assertFalse(ForestSpread.fits(Material.OAK_SAPLING, dark.at(0, 0, 0)), "cave or under a roof");
        Patch occupied = new Patch().floor(Material.GRASS_BLOCK);
        occupied.blocks.put(List.of(0, 0, 0), Material.TORCH);
        assertFalse(ForestSpread.fits(Material.OAK_SAPLING, occupied.at(0, 0, 0)));
        Patch grass = new Patch().floor(Material.GRASS_BLOCK);
        grass.blocks.put(List.of(0, 0, 0), Material.SHORT_GRASS);
        assertTrue(ForestSpread.fits(Material.OAK_SAPLING, grass.at(0, 0, 0)), "short grass makes room");
        Patch trunk = new Patch().floor(Material.GRASS_BLOCK);
        trunk.blocks.put(List.of(2, 0, -1), Material.OAK_LOG);
        assertFalse(ForestSpread.fits(Material.OAK_SAPLING, trunk.at(0, 0, 0)), "a trunk two blocks away");
        Patch sapling = new Patch().floor(Material.GRASS_BLOCK);
        sapling.blocks.put(List.of(-1, 0, 1), Material.BIRCH_SAPLING);
        assertFalse(ForestSpread.fits(Material.OAK_SAPLING, sapling.at(0, 0, 0)));
        Patch far = new Patch().floor(Material.GRASS_BLOCK);
        far.blocks.put(List.of(3, 0, 0), Material.OAK_LOG);
        assertTrue(ForestSpread.fits(Material.OAK_SAPLING, far.at(0, 0, 0)), "three blocks away is fine");
    }

    @Test void optionsDefaultOnAndClamped() {
        var empty = new YamlConfiguration();
        var o = ForestSpread.Options.read(empty);
        assertTrue(o.enabled());
        assertEquals(0.25, o.chance());
        var odd = new YamlConfiguration();
        odd.set("forest-spread.chance", 4.0);
        odd.set("forest-spread.enabled", false);
        odd.set("forest-spread.worlds", List.of("Forest"));
        var r = ForestSpread.Options.read(odd);
        assertFalse(r.enabled());
        assertEquals(1.0, r.chance());
        assertEquals(List.of("forest"), r.worlds());
        assertTrue(Feature.FOREST_SPREAD.defaultOn);
    }
}
