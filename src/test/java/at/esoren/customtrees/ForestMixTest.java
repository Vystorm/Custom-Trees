package at.esoren.customtrees;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructurePos;
import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.TreeSpecies;
import at.esoren.customtrees.GeneratedTreeScanner.TreeBase;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class ForestMixTest {
    static YamlConfiguration jarConfig() throws Exception {
        try (var in = ForestMixTest.class.getResourceAsStream("/config.yml")) {
            return YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
    }

    static ForestMix defaults() throws Exception {
        return ForestMix.load(jarConfig(), biome -> true, true);
    }

    @Test void shippedDefaultsKeepAGenerousVanillaShare() throws Exception {
        ForestMix mix = defaults();
        assertTrue(mix.enabled());
        assertTrue(mix.problems().isEmpty(), mix.problems().toString());
        assertEquals(0.20, mix.replacedShare("minecraft:jungle", 1.0), 1e-9);
        assertEquals(0.15, mix.replacedShare("minecraft:bamboo_jungle", 1.0), 1e-9);
        assertEquals(0.40, mix.replacedShare("minecraft:snowy_taiga", 1.0), 1e-9);
        assertEquals(0.50, mix.replacedShare("minecraft:forest", 1.0), 1e-9);
        assertEquals(0.60, mix.replacedShare("minecraft:savanna", 1.0), 1e-9, "other biomes: 40 % vanilla");
        assertEquals(10, mix.spacing("minecraft:jungle"));
        assertEquals(0, mix.spacing("minecraft:plains"));
    }

    @Test void replacementChanceAppliesToTheTreesTheMixDoesNotKeep() throws Exception {
        assertEquals(0.25, defaults().replacedShare("minecraft:forest", 0.5), 1e-9);
        assertEquals(0.5, ForestMix.OFF.replacedShare("minecraft:forest", 0.5), 1e-9, "mix off: as before 1.51.0");
    }

    @Test void switchedOffOrMissingSectionIsTheOldBehaviour() throws Exception {
        ForestMix off = ForestMix.load(jarConfig(), biome -> true, false);
        assertFalse(off.enabled());
        assertEquals(1.0, off.replacedShare("minecraft:jungle", 1.0), 1e-9);
        assertEquals(0, off.spacing("minecraft:jungle"));
        assertFalse(ForestMix.load(new YamlConfiguration(), biome -> true, true).enabled());
    }

    @Test void badEntriesAreReportedAndClamped() throws Exception {
        YamlConfiguration c = new YamlConfiguration();
        c.loadFromString("forest-mix:\n  vanilla-percent: 140\n  groups:\n    a: {biomes: [minecraft:x, minecraft:y], vanilla-percent: 10, min-spacing: 99}\n"
                + "    b: {biomes: [minecraft:x], vanilla-percent: 20}\n");
        ForestMix mix = ForestMix.load(c, biome -> !biome.equals("minecraft:y"), true);
        assertEquals(4, mix.problems().size(), mix.problems().toString());
        assertEquals(0.0, mix.replacedShare("minecraft:other", 1.0), 1e-9);
        assertEquals(ForestMix.MAX_SPACING, mix.spacing("minecraft:x"));
        assertEquals(0.9, mix.replacedShare("minecraft:x", 1.0), 1e-9, "first group keeps the biome");
    }

    @Test void decisionUsesTheSameRollAsBefore() throws Exception {
        List<TreeBase> bases = new ArrayList<>();
        for (int i = 0; i < 2000; i++) bases.add(new TreeBase(new StructurePos(i * 3, 64, i * 7 % 101), TreeSpecies.JUNGLE));
        var decisions = GeneratedTreeListener.decide(bases, (x, y, z) -> "minecraft:jungle", 42L, 1.0,
                BiomeGrowthProfiles.EMPTY, defaults());
        long replaced = decisions.stream().filter(GeneratedTreeListener.Decision::replace).count();
        assertEquals(0.20, replaced / 2000.0, 0.03);
        for (var d : decisions) {
            StructurePos p = d.base().position();
            assertEquals(GeneratedTreeScanner.replacementRoll(42L, p.x(), p.y(), p.z()) < 0.2, d.replace());
        }
        var old = GeneratedTreeListener.decide(bases, (x, y, z) -> "minecraft:jungle", 42L, 0.7,
                BiomeGrowthProfiles.EMPTY, ForestMix.OFF);
        for (var d : old) {
            StructurePos p = d.base().position();
            assertEquals(GeneratedTreeScanner.replacementRoll(42L, p.x(), p.y(), p.z()) < 0.7, d.replace(), "mix off = 1.50.0 roll");
        }
    }

    @Test void profileChanceStillCounts() throws Exception {
        BiomeGrowthProfiles profiles = new BiomeGrowthProfiles(Map.of("minecraft:forest",
                new BiomeGrowthProfiles.Profile(1, 1, BiomeGrowthProfiles.CrownForm.RANDOM, 0.0)));
        var d = GeneratedTreeListener.decide(List.of(new TreeBase(new StructurePos(1, 64, 1), TreeSpecies.OAK)),
                (x, y, z) -> "minecraft:forest", 1L, 1.0, profiles, defaults());
        assertFalse(d.get(0).replace());
    }

    @Test void spacingKeepsReplacedTreesApartAndIsOrderFree() {
        List<ForestMix.Candidate> candidates = new ArrayList<>();
        java.util.Random random = new java.util.Random(5);
        for (int i = 0; i < 60; i++) candidates.add(new ForestMix.Candidate(random.nextInt(16), random.nextInt(16), random.nextDouble(), 6));
        List<int[]> taken = new ArrayList<>();
        List<Integer> kept = ForestMix.spread(candidates, taken);
        assertFalse(kept.isEmpty());
        assertTrue(kept.size() < 60);
        for (int a : kept) for (int b : kept) {
            if (a >= b) continue;
            var p = candidates.get(a); var q = candidates.get(b);
            long dx = p.x() - q.x(), dz = p.z() - q.z();
            assertTrue(dx * dx + dz * dz >= 36, "two replaced trees closer than 6");
        }
        List<ForestMix.Candidate> reversed = new ArrayList<>(candidates);
        java.util.Collections.reverse(reversed);
        List<Integer> keptReversed = ForestMix.spread(reversed, new ArrayList<>());
        assertEquals(kept.size(), keptReversed.size());
    }

    @Test void spacingRespectsTreesOfNeighbourChunks() {
        List<int[]> taken = new ArrayList<>();
        taken.add(new int[] {-2, 0});
        List<Integer> kept = ForestMix.spread(List.of(new ForestMix.Candidate(1, 0, 0.1, 5), new ForestMix.Candidate(9, 0, 0.2, 5)), taken);
        assertEquals(List.of(1), kept);
        assertEquals(List.of(0, 1), ForestMix.spread(List.of(new ForestMix.Candidate(1, 0, 0.1, 0), new ForestMix.Candidate(2, 0, 0.2, 0)), new ArrayList<>()));
    }
}
