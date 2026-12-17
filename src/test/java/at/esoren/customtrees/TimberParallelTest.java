package at.esoren.customtrees;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

/** 1.50.0: slower, height-scaled fall; several trees at once; cap with straight-down fallback; shared blocks; per-player choice. */
class TimberParallelTest {
    private static final UUID WORLD = UUID.randomUUID(), OTHER_WORLD = UUID.randomUUID();

    // ---- timing curve ----

    @Test void defaultFallIsSlowerAndScalesWithHeight() {
        int base = TimberOptions.DEFAULTS.fallTicks();
        assertEquals(70, base);
        // Before 1.50.0 every tree took 40 ticks for a full fall.
        assertEquals(56, TimberMath.fullFallTicks(base, 5));    // 0.8x floor
        assertEquals(64, TimberMath.fullFallTicks(base, 10));
        assertEquals(70, TimberMath.fullFallTicks(base, 12));
        assertEquals(90, TimberMath.fullFallTicks(base, 20));
        assertEquals(98, TimberMath.fullFallTicks(base, 30));   // 1.4x ceiling
        assertEquals(98, TimberMath.fullFallTicks(base, 120));
        for (int h = 1; h < 200; h++)
            assertTrue(TimberMath.fullFallTicks(base, h + 1) >= TimberMath.fullFallTicks(base, h), "monotonic at " + h);
        // A small tree is still clearly slower than the old fall, a giant at most about 2.5x.
        assertTrue(TimberMath.fullFallTicks(base, 5) >= 1.4 * 40);
        assertTrue(TimberMath.fullFallTicks(base, 300) <= 2.5 * 40);
    }

    @Test void fallStartsSlowlyAndAccelerates() {
        int total = 70;
        double previousStep = -1, previous = 0;
        for (int tick = 1; tick <= total; tick++) {
            double angle = TimberMath.angleAt(tick, total, 90);
            double step = angle - previous;
            assertTrue(step > previousStep, "accelerates at " + tick);
            previousStep = step;
            previous = angle;
        }
        // Half the time: about 15 of 90 degrees (old curve: 22.5); the last tenth covers about a quarter of the arc.
        assertEquals(14.8, TimberMath.angleAt(35, total, 90), 0.2);
        assertTrue(90 - TimberMath.angleAt(63, total, 90) > 20);
        assertEquals(90, TimberMath.angleAt(total, total, 90), 1e-9);
    }

    @Test void stoppedArcFollowsTheSameCurve() {
        int full = 70;
        for (double stop : new double[] {20, 45, 70}) {
            int ticks = TimberMath.fallTicks(stop, full);
            assertTrue(ticks < full);
            for (int k = 0; k <= ticks; k++)
                assertEquals(TimberMath.angleAt(k, full, 90), TimberMath.angleAt(k, ticks, stop), 1.5, "stop " + stop + " tick " + k);
        }
    }

    // ---- config: new keys, old files ----

    @Test void oldConfigWithCopiedDefaultsGetsTheNewBehaviour() {
        TimberOptions old = TimberOptions.read(YamlConfiguration.loadConfiguration(Path.of("src/test/resources/config-1.46.yml").toFile()));
        assertEquals(70, old.fallTicks(), "fall-ticks: 40 was the copied default");
        assertEquals(TimberOptions.NO_CAP, old.fallsPerWorld());
        assertEquals(TimberOptions.NO_CAP, old.fallsPerPlayer());
        assertEquals(128, old.maxFallingTrees(), "safety net default");
        assertEquals(6, old.maxFallingTreesPerPlayer());
        assertEquals(6, old.playerFallLimit());
    }

    // ---- per player limit: config upgrade of the 1.50.0 candidate key ----

    @Test void candidateKeyWithItsCopiedDefaultNoLongerThrottlesTheServer() {
        // The candidate ran on a test server and Core's config update wrote max-falling-trees: 32 into the file;
        // this build's update then adds the two new keys with their defaults.
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("timber.performance.max-falling-trees", 32);
        assertEquals(128, TimberOptions.read(yaml).maxFallingTrees(), "untouched 32 = copied candidate default");
        yaml.set("timber.performance.max-falling-trees-total", 128);
        yaml.set("timber.performance.max-falling-trees-per-player", 6);
        TimberOptions o = TimberOptions.read(yaml);
        assertEquals(128, o.maxFallingTrees());
        assertEquals(6, o.playerFallLimit());
    }

    @Test void candidateKeyChangedOnPurposeStaysTheSafetyNet() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("timber.performance.max-falling-trees", 50);
        yaml.set("timber.performance.max-falling-trees-total", 128);
        assertEquals(50, TimberOptions.read(yaml).maxFallingTrees(), "changed value kept while the new key has its default");
        yaml.set("timber.performance.max-falling-trees", 10_000);
        assertEquals(512, TimberOptions.read(yaml).maxFallingTrees(), "clamped");
        yaml.set("timber.performance.max-falling-trees", 50);
        yaml.set("timber.performance.max-falling-trees-total", 200);
        assertEquals(200, TimberOptions.read(yaml).maxFallingTrees(), "the new key wins once changed");
        assertEquals(6, TimberOptions.read(yaml).playerFallLimit(), "the old server key never sets the per-player limit");
    }

    @Test void perPlayerLimitRangeAndOldPerPlayerKey() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("timber.performance.max-falling-trees-per-player", 0);
        assertEquals(1, TimberOptions.read(yaml).playerFallLimit());
        yaml.set("timber.performance.max-falling-trees-per-player", 1000);
        assertEquals(64, TimberOptions.read(yaml).playerFallLimit());
        yaml.set("timber.performance.max-falling-trees-per-player", 10);
        yaml.set("timber.performance.falls-per-player", 3);   // kept 1.49 value (not the old default 1)
        assertEquals(3, TimberOptions.read(yaml).playerFallLimit(), "the lower of both counts");
        yaml.set("timber.performance.falls-per-player", 1);   // the old copied default: no own cap
        assertEquals(10, TimberOptions.read(yaml).playerFallLimit());
    }

    @Test void explicitOldValuesAreKept() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("timber.fall.fall-ticks", 60);
        yaml.set("timber.performance.falls-per-world", 8);
        yaml.set("timber.performance.falls-per-player", 2);
        TimberOptions o = TimberOptions.read(yaml);
        assertEquals(60, o.fallTicks());
        assertEquals(8, o.fallsPerWorld());
        assertEquals(2, o.fallsPerPlayer());
        // Core's config update writes the new keys with their defaults into the old file: the old choice still holds.
        yaml.set("timber.fall.duration-ticks", 70);
        yaml.set("timber.performance.max-falling-trees-total", 128);
        yaml.set("timber.performance.max-falling-trees-per-player", 6);
        assertEquals(60, TimberOptions.read(yaml).fallTicks());
        assertEquals(2, TimberOptions.read(yaml).playerFallLimit());
        yaml.set("timber.fall.duration-ticks", 90);
        yaml.set("timber.performance.max-falling-trees-total", 1000);
        o = TimberOptions.read(yaml);
        assertEquals(90, o.fallTicks(), "the new key wins");
        assertEquals(512, o.maxFallingTrees(), "clamped");
        yaml.set("timber.fall.duration-ticks", 1);
        assertEquals(10, TimberOptions.read(yaml).fallTicks());
    }

    // ---- parallel bookkeeping and cap fallback ----

    private static TimberOptions withCaps(int perWorld, int perPlayer, int server) {
        YamlConfiguration yaml = new YamlConfiguration();
        if (perWorld > 0) yaml.set("timber.performance.falls-per-world", perWorld);
        if (perPlayer > 0) yaml.set("timber.performance.falls-per-player", perPlayer);
        yaml.set("timber.performance.max-falling-trees-total", server);
        return TimberOptions.read(yaml);
    }

    @Test void onePlayerFellsSeveralTreesAtOnceUpToHisOwnLimit() {
        TimberGuards.Limits limits = new TimberGuards.Limits();
        UUID player = UUID.randomUUID();
        TimberOptions d = TimberOptions.DEFAULTS;
        for (int i = 0; i < 6; i++)
            assertEquals(TimberOptions.Mode.FALL, limits.admit(TimberOptions.Mode.FALL, WORLD, player, d), "tree " + i);
        assertEquals(TimberGuards.Slot.PLAYER_FULL, limits.admit(TimberOptions.Mode.FALL, WORLD, player, d.playerFallLimit(), d));
        assertEquals(TimberOptions.Mode.DROP, limits.admit(TimberOptions.Mode.FALL, WORLD, player, d), "7th: straight down, not refused");
        assertEquals(6, limits.active());
        assertEquals(6, limits.active(player));
    }

    @Test void twoPlayersDoNotShareTheirLimit() {
        TimberGuards.Limits limits = new TimberGuards.Limits();
        TimberOptions d = TimberOptions.DEFAULTS;
        UUID busy = UUID.randomUUID(), other = UUID.randomUUID();
        for (int i = 0; i < 6; i++) limits.admit(TimberOptions.Mode.FALL, WORLD, busy, d);
        assertEquals(TimberOptions.Mode.DROP, limits.admit(TimberOptions.Mode.FALL, WORLD, busy, d));
        // The busy player's trees do not use up anything of the other player's limit, also in another world.
        for (int i = 0; i < 6; i++)
            assertEquals(TimberOptions.Mode.FALL, limits.admit(TimberOptions.Mode.FALL, i % 2 == 0 ? WORLD : OTHER_WORLD, other, d), "other " + i);
        assertEquals(TimberOptions.Mode.DROP, limits.admit(TimberOptions.Mode.FALL, WORLD, other, d));
        assertEquals(Map.of(busy, 6, other, 6), limits.perPlayer());
        assertEquals(12, limits.active());
    }

    @Test void aFullServerOfBusyPlayersStaysUnderTheSafetyNet() {
        // 20 players each at their own limit: 120 animated trees, below the default safety net of 128.
        TimberGuards.Limits limits = new TimberGuards.Limits();
        TimberOptions d = TimberOptions.DEFAULTS;
        for (int p = 0; p < 20; p++) {
            UUID player = UUID.randomUUID();
            for (int i = 0; i < 6; i++) assertEquals(TimberOptions.Mode.FALL, limits.admit(TimberOptions.Mode.FALL, WORLD, player, d));
        }
        assertEquals(120, limits.active());
    }

    @Test void slotIsReleasedWhenAFallEndsOrIsCancelled() {
        TimberGuards.Limits limits = new TimberGuards.Limits();
        TimberOptions o = withCaps(0, 0, 128);
        UUID player = UUID.randomUUID();
        for (int i = 0; i < 6; i++) limits.admit(TimberOptions.Mode.FALL, WORLD, player, o);
        assertEquals(TimberOptions.Mode.DROP, limits.admit(TimberOptions.Mode.FALL, WORLD, player, o));
        limits.release(WORLD, player);   // a fall landed (finish) or was aborted (protection, player left during checks)
        assertEquals(5, limits.active(player));
        assertEquals(TimberOptions.Mode.FALL, limits.admit(TimberOptions.Mode.FALL, WORLD, player, o), "the freed slot is his again");
        for (int i = 0; i < 6; i++) limits.release(WORLD, player);
        assertEquals(0, limits.active(player));
        assertEquals(0, limits.active());
        assertEquals(Map.of(), limits.perPlayer(), "no entry left behind for a player who left");
        limits.release(WORLD, player);   // a stray release never goes below zero
        assertEquals(0, limits.active());
    }

    @Test void safetyNetStillWorksWithManyPlayers() {
        TimberGuards.Limits limits = new TimberGuards.Limits();
        TimberOptions o = withCaps(0, 0, 10);
        for (int p = 0; p < 5; p++) {
            UUID player = UUID.randomUUID();
            limits.admit(TimberOptions.Mode.FALL, WORLD, player, o);
            limits.admit(TimberOptions.Mode.FALL, WORLD, player, o);
        }
        UUID fresh = UUID.randomUUID();
        assertEquals(TimberGuards.Slot.SERVER_FULL, limits.admit(TimberOptions.Mode.FALL, WORLD, fresh, o.playerFallLimit(), o),
                "a player under his own limit still meets the safety net");
        assertEquals(TimberOptions.Mode.DROP, limits.admit(TimberOptions.Mode.FALL, WORLD, fresh, o));
        assertEquals(10, limits.active());
        assertNull(limits.admit(TimberOptions.Mode.DROP, WORLD, fresh, 6, o), "straight-down trees never need a slot");
    }

    @Test void statusListsOnlineCountsByName() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), gone = UUID.randomUUID();
        Map<UUID, String> online = Map.of(a, "zoe", b, "Alex");
        assertEquals("Alex=2 zoe=5", TimberStatusLine.perPlayerLine(Map.of(a, 5, b, 2, gone, 3), online::get));
        assertEquals("none", TimberStatusLine.perPlayerLine(Map.of(gone, 3), online::get));
        assertEquals("none", TimberStatusLine.perPlayerLine(Map.of(), online::get));
    }

    @Test void overTheServerCapATreeComesDownStraight() {
        TimberGuards.Limits limits = new TimberGuards.Limits();
        TimberOptions o = withCaps(0, 0, 3);
        List<UUID> players = new ArrayList<>();
        for (int i = 0; i < 3; i++) players.add(UUID.randomUUID());
        for (UUID p : players) assertEquals(TimberOptions.Mode.FALL, limits.admit(TimberOptions.Mode.FALL, WORLD, p, o));
        UUID late = UUID.randomUUID();
        assertEquals(TimberOptions.Mode.DROP, limits.admit(TimberOptions.Mode.FALL, WORLD, late, o), "not refused: straight down");
        assertEquals(3, limits.active(), "the straight fell holds no slot");
        // Straight-down trees never need a slot.
        assertEquals(TimberOptions.Mode.DROP, limits.admit(TimberOptions.Mode.DROP, WORLD, late, o));
        limits.release(WORLD, players.getFirst());
        assertEquals(TimberOptions.Mode.FALL, limits.admit(TimberOptions.Mode.FALL, WORLD, late, o));
    }

    @Test void keptOldPerPlayerCapAlsoFallsBackInsteadOfRefusing() {
        TimberGuards.Limits limits = new TimberGuards.Limits();
        TimberOptions o = withCaps(0, 2, 32);
        UUID player = UUID.randomUUID();
        assertEquals(TimberOptions.Mode.FALL, limits.admit(TimberOptions.Mode.FALL, WORLD, player, o));
        assertEquals(TimberOptions.Mode.FALL, limits.admit(TimberOptions.Mode.FALL, WORLD, player, o));
        assertEquals(TimberOptions.Mode.DROP, limits.admit(TimberOptions.Mode.FALL, WORLD, player, o));
        assertEquals(TimberOptions.Mode.FALL, limits.admit(TimberOptions.Mode.FALL, WORLD, UUID.randomUUID(), o));
    }

    // ---- shared blocks ----

    private static List<Long> column(int x, int z, int from, int to) {
        List<Long> list = new ArrayList<>();
        for (int y = from; y < to; y++) list.add(TimberScanner.pack(x, y, z));
        return list;
    }

    @Test void adjacentCrownsAreSplitAndEveryBlockHasOneOwner() {
        TimberClaims claims = new TimberClaims();
        Object first = new Object(), second = new Object();
        List<Long> trunkA = column(0, 0, 64, 70), trunkB = column(4, 0, 64, 70);
        List<Long> crownA = new ArrayList<>(), crownB = new ArrayList<>();
        for (int x = -2; x <= 2; x++) crownA.add(TimberScanner.pack(x, 70, 0));
        for (int x = 2; x <= 6; x++) crownB.add(TimberScanner.pack(x, 70, 0));   // x = 2 is in both crowns
        List<Long> a = new ArrayList<>(trunkA); a.addAll(crownA);
        claims.claim(first, WORLD, a);

        assertFalse(claims.anyClaimed(WORLD, trunkB), "a different tree may fall at the same time");
        List<Long> freeB = claims.free(WORLD, crownB);
        assertEquals(4, freeB.size());
        assertFalse(freeB.contains(TimberScanner.pack(2, 70, 0)), "the shared leaf stays with the first fell");
        List<Long> b = new ArrayList<>(trunkB); b.addAll(freeB);
        claims.claim(second, WORLD, b);
        for (int x = -2; x <= 6; x++) assertTrue(claims.claimed(WORLD, TimberScanner.pack(x, 70, 0)));

        // A chop at a log of the tree that is already coming down starts nothing new.
        assertTrue(claims.claimed(WORLD, trunkA.get(3)));
        assertTrue(claims.anyClaimed(WORLD, trunkA));
        assertFalse(claims.claimed(OTHER_WORLD, trunkA.get(3)));

        // A protection refused part of the first crown: those blocks are free again.
        List<Long> kept = new ArrayList<>(trunkA); kept.add(TimberScanner.pack(0, 70, 0));
        claims.shrink(first, WORLD, kept);
        assertFalse(claims.claimed(WORLD, TimberScanner.pack(-2, 70, 0)));
        assertTrue(claims.claimed(WORLD, TimberScanner.pack(0, 70, 0)));

        claims.release(first);
        assertFalse(claims.anyClaimed(WORLD, trunkA));
        assertTrue(claims.anyClaimed(WORLD, trunkB));
        claims.release(second);
        assertEquals(0, claims.size());
        assertSame(crownB, claims.free(WORLD, crownB), "no copies while nothing falls");
    }

    // ---- per-player decision table ----

    @Test void decisionTable() {
        TimberOptions.SizeClass small = TimberOptions.SizeClass.SMALL;
        TimberOptions d = TimberOptions.DEFAULTS;   // server mode fall, player-choice on
        assertEquals(TimberOptions.Mode.FALL, d.decide(true, true, TimberOptions.PlayerMode.SERVER, small));
        assertEquals(TimberOptions.Mode.FALL, d.decide(true, true, TimberOptions.PlayerMode.FALL, small));
        assertEquals(TimberOptions.Mode.DROP, d.decide(true, true, TimberOptions.PlayerMode.DROP, small));
        assertNull(d.decide(true, false, TimberOptions.PlayerMode.FALL, small), "player switched it off");
        assertNull(d.decide(false, true, TimberOptions.PlayerMode.FALL, small), "no permission");

        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("timber.enabled", false);
        assertNull(TimberOptions.read(yaml).decide(true, true, TimberOptions.PlayerMode.FALL, small), "server off beats the player");

        yaml = new YamlConfiguration();
        yaml.set("timber.player-choice", false);
        TimberOptions locked = TimberOptions.read(yaml);
        assertEquals(TimberOptions.Mode.FALL, locked.decide(true, false, TimberOptions.PlayerMode.DROP, small), "locked: server rules");

        yaml = new YamlConfiguration();
        yaml.set("timber.tree-types.giant", "disabled");
        yaml.set("timber.tree-types.colossal", "drop");
        TimberOptions types = TimberOptions.read(yaml);
        assertNull(types.decide(true, true, TimberOptions.PlayerMode.FALL, TimberOptions.SizeClass.GIANT));
        assertEquals(TimberOptions.Mode.DROP, types.decide(true, true, TimberOptions.PlayerMode.FALL, TimberOptions.SizeClass.COLOSSAL));

        yaml = new YamlConfiguration();
        yaml.set("timber.mode", "drop");
        TimberOptions dropServer = TimberOptions.read(yaml);
        assertEquals(TimberOptions.Mode.DROP, dropServer.decide(true, true, TimberOptions.PlayerMode.SERVER, small));
        assertEquals(TimberOptions.Mode.FALL, dropServer.decide(true, true, TimberOptions.PlayerMode.FALL, small),
                "with player-choice the player may pick the fall the server does not use by default");
    }
}
