package at.esoren.customtrees;

import static org.junit.jupiter.api.Assertions.*;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TimberStatusLineTest {
    private final UUID ann = UUID.randomUUID(), bob = UUID.randomUUID(), gone = UUID.randomUUID();

    @Test void givenNoFalls_whenWritingTheLine_thenItSaysNone() {
        assertEquals("none", TimberStatusLine.perPlayerLine(Map.of(), id -> "x"));
    }

    @Test void givenSeveralPlayers_whenWritingTheLine_thenNamesAreSortedWithoutCase() {
        Map<UUID, Integer> counts = new LinkedHashMap<>();
        counts.put(bob, 2);
        counts.put(ann, 1);
        assertEquals("ann=1 Bob=2", TimberStatusLine.perPlayerLine(counts, id -> id.equals(ann) ? "ann" : "Bob"));
    }

    @Test void givenAPlayerWhoLeftOrHasNoFalls_whenWritingTheLine_thenTheyAreLeftOut() {
        Map<UUID, Integer> counts = new LinkedHashMap<>();
        counts.put(gone, 3);
        counts.put(bob, 0);
        assertEquals("none", TimberStatusLine.perPlayerLine(counts, id -> id.equals(bob) ? "Bob" : null));
    }
}
