package at.esoren.customtrees;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

class MasterRunesTest {
    @Test void givenTheElderFuthark_whenListed_thenAll24HaveA7x11BitmapAndStrokes() {
        assertEquals(24, MasterRunes.NAMES.size());
        assertEquals(24, MasterRunes.NAMES.stream().distinct().count());
        for (String rune : MasterRunes.NAMES) {
            boolean[][] g = MasterRunes.straight(rune);
            assertEquals(11, g.length, rune);
            assertEquals(7, g[0].length, rune);
            int cells = 0; for (boolean[] row : g) for (boolean c : row) if (c) cells++;
            assertTrue(cells >= 9, rune + " has strokes");
            assertEquals(1, MasterRunes.shape(MasterRunes.wobbled(rune, 0, 1))[0] >= 1 ? 1 : 0, rune + " strokes draw");
        }
        // the shapes from runes.md: othala has its closed head, ingwaz its diamond, isaz is one stave
        assertEquals(1, MasterRunes.shape(MasterRunes.straight("othala"))[1]);
        assertEquals(1, MasterRunes.shape(MasterRunes.straight("ingwaz"))[1]);
        assertArrayEquals(new int[]{1, 0, 0}, MasterRunes.shape(MasterRunes.straight("isaz")));
    }

    @Test void givenAnySeed_whenAGlyphIsChosen_thenItKeepsTheStraightShape() {
        for (String rune : MasterRunes.NAMES) for (long seed = 0; seed < 60; seed++) {
            boolean[][] g = MasterRunes.glyph(rune, seed * 7919);
            assertTrue(MasterRunes.keepsShape(g, MasterRunes.straight(rune)), rune + " seed " + seed);
        }
    }

    @Test void givenAWobbleThatBlobs_whenChecked_thenTheStraightGlyphIsUsed() {
        boolean[][] straight = MasterRunes.straight("jera");
        boolean[][] blob = new boolean[11][7];
        for (int r = 0; r < 11; r++) blob[r] = straight[r].clone();
        blob[2][2] = true; blob[3][2] = true; blob[2][1] = true; blob[3][1] = true; // a filled 2x2 lump in the upper hook
        assertFalse(MasterRunes.keepsShape(blob, straight));
        // with a wobble so big that no seed keeps the shape, glyph() falls back to the straight bitmap
        int fallbacks = 0;
        for (long seed = 0; seed < 200; seed++) {
            boolean ok = false;
            for (int attempt = 0; attempt < 3; attempt++)
                ok |= MasterRunes.keepsShape(MasterRunes.wobbled("jera", MasterRunes.WOBBLE, seed + attempt * 0x632BE59BD9B4E019L), straight);
            if (!ok) { fallbacks++; assertArrayEquals(straight, MasterRunes.glyph("jera", seed)); }
        }
        System.out.println("jera: straight fallback for " + fallbacks + " of 200 seeds");
    }

    @Test void givenABandOfFourWithRingsAndVeins_whenBurnt_thenEveryFaceAndBothRingsAreThere() {
        MasterRecipe oak = MasterRecipes.builtIn().get("oak");
        var band = new MasterRunes.Burn(List.of("othala", "ansuz", "tiwaz", "algiz"), true, MasterRunes.RingStyle.ROUGH, true, Math.PI / 2);
        MasterPlan p = MasterPlan.plan(oak, 7, 255, 14, band, MasterPlan.Limits.DEFAULT).plan();
        int north = 0, south = 0, east = 0, west = 0, ringRows = 0;
        java.util.Set<Integer> frogRows = new java.util.HashSet<>();
        for (long b : p.blocks) {
            if (MasterPlan.kind(b) != MasterGrid.FROG) continue;
            int x = MasterPlan.x(b), z = MasterPlan.z(b), y = MasterPlan.y(b);
            if (y < 14) continue; // veins
            if (z > Math.abs(x)) south++; else if (-z > Math.abs(x)) north++; else if (x > 0) east++; else west++;
            frogRows.add(y);
        }
        assertTrue(south > 15 && north > 15 && east > 15 && west > 15, "four faces " + south + " " + west + " " + north + " " + east);
        long single = java.util.Arrays.stream(MasterPlan.plan(oak, 7, 255, 14, new MasterRunes.Burn(List.of("othala"), false, MasterRunes.RingStyle.ROUGH, false, Math.PI / 2),
                MasterPlan.Limits.DEFAULT).plan().blocks).filter(b -> MasterPlan.kind(b) == MasterGrid.FROG).count();
        long bandFrog = java.util.Arrays.stream(p.blocks).filter(b -> MasterPlan.kind(b) == MasterGrid.FROG).count();
        // froglight only: the charred door lining of the King Oak counts as decoration too
        assertTrue(bandFrog > single * 3, "band with rings and veins burns much more: " + bandFrog + " vs " + single);
    }
}
