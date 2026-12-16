package at.esoren.customtrees;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Every master tree on the server (1.53.0), one small record file each in {@code plugins/CustomTrees/masters/}: where
 * it stands, its seed, the recipe it was grown from (a copy, so a later edit of masters.yml never changes a grown tree),
 * the planting choices, the growth progress and the burnt decoration blocks. Next to it {@code <id>.orig} lists the
 * blocks the tree replaced, including air for new trees, so {@code /customtrees master remove} can restore them.
 *
 * <p>A growth interrupted by a server stop is resumed from its record: the plan is generated again from seed and
 * recipe (it is deterministic) and placement continues at the saved block index. Server thread except file writes.
 */
final class MasterRegistry {
    enum Status { GROWING, GROWN, REMOVING }

    /** One master tree. Positions are world coordinates; {@code cx, cz} is the trunk axis, {@code y} the planting level. */
    static final class Entry {
        final String id;
        final UUID world;
        final String worldName, species, recipeYaml;
        final int cx, y, cz, room, depth;
        final long seed;
        final double facing;
        final List<String> runes;
        final boolean rings, veins;
        final String ringStyle;
        final String planter;
        UUID collector;
        int minX, maxX, minY, maxY, minZ, maxZ;
        Status status;
        int removalIndex, originalRows = -1;
        int index, placed, skipped, logged;
        long created;
        /** Decoration blocks (rune, ring, vein, charred lining): packed world positions, drop nothing when broken. */
        final Set<Long> decoration = new HashSet<>();

        Entry(String id, UUID world, String worldName, String species, String recipeYaml, int cx, int y, int cz, int room, int depth, long seed,
              double facing, List<String> runes, boolean rings, String ringStyle, boolean veins, String planter) {
            this.id = id; this.world = world; this.worldName = worldName; this.species = species; this.recipeYaml = recipeYaml;
            this.cx = cx; this.y = y; this.cz = cz; this.room = room; this.depth = depth; this.seed = seed; this.facing = facing;
            this.runes = List.copyOf(runes); this.rings = rings; this.ringStyle = ringStyle; this.veins = veins; this.planter = planter;
        }

        boolean contains(UUID w, int x, int yy, int z) {
            return world.equals(w) && x >= minX && x <= maxX && z >= minZ && z <= maxZ && yy >= minY && yy <= maxY;
        }

        MasterRunes.Burn burn() {
            MasterRunes.RingStyle style = MasterRunes.RingStyle.of(ringStyle);
            return new MasterRunes.Burn(runes, rings, style == null ? MasterRunes.RingStyle.ROUGH : style, veins, facing);
        }
    }

    static long pos(int x, int y, int z) { return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF); }

    private final File folder;
    private final Consumer<String> log;
    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private final Map<String, BufferedWriter> originals = new HashMap<>();

    MasterRegistry(File dataFolder, Consumer<String> log) {
        this.folder = new File(dataFolder, "masters");
        this.log = log;
    }

    synchronized Collection<Entry> all() { return List.copyOf(entries.values()); }
    synchronized Entry get(String id) { return entries.get(id); }

    /** The tree whose box holds this position, or null. */
    synchronized Entry at(UUID world, int x, int y, int z) {
        for (Entry e : entries.values()) if (e.contains(world, x, y, z)) return e;
        return null;
    }

    /** Nearest tree whose box (grown by {@code margin}) holds the position horizontally. */
    synchronized Entry near(UUID world, int x, int y, int z, int margin) {
        Entry best = null; double bestD = Double.MAX_VALUE;
        for (Entry e : entries.values()) {
            if (!e.world.equals(world) || x < e.minX - margin || x > e.maxX + margin || z < e.minZ - margin || z > e.maxZ + margin) continue;
            double d = Math.hypot(x - e.cx, z - e.cz);
            if (d < bestD) { bestD = d; best = e; }
        }
        return best;
    }

    synchronized boolean decoration(UUID world, int x, int y, int z) {
        long p = pos(x, y, z);
        for (Entry e : entries.values()) if (e.world.equals(world) && e.decoration.contains(p)) return true;
        return false;
    }

    // ------------------------------------------------------------------ files
    synchronized void load() {
        entries.clear();
        File[] files = folder.listFiles((d, n) -> n.endsWith(".yml"));
        if (files == null) return;
        for (File f : files) {
            try {
                YamlConfiguration y = new YamlConfiguration();
                y.load(f);
                Entry e = new Entry(y.getString("id", f.getName().replace(".yml", "")), UUID.fromString(y.getString("world")), y.getString("world-name", "?"),
                        y.getString("species"), y.getString("recipe"), y.getInt("x"), y.getInt("y"), y.getInt("z"), y.getInt("room"), y.getInt("depth"),
                        y.getLong("seed"), y.getDouble("facing"), y.getStringList("runes"), y.getBoolean("rings"), y.getString("ring-style", "rough"),
                        y.getBoolean("veins"), y.getString("planter", "?"));
                e.status = Status.valueOf(y.getString("status", "GROWN"));
                e.removalIndex = y.getInt("removal-index");
                e.originalRows = y.getInt("original-rows", -1);
                e.index = y.getInt("index"); e.placed = y.getInt("placed"); e.skipped = y.getInt("skipped"); e.logged = y.getInt("logged");
                if (y.isString("collector")) e.collector = UUID.fromString(y.getString("collector"));
                e.created = y.getLong("created");
                List<Integer> box = y.getIntegerList("box");
                if (box.size() == 6) { e.minX = box.get(0); e.minY = box.get(1); e.minZ = box.get(2); e.maxX = box.get(3); e.maxY = box.get(4); e.maxZ = box.get(5); }
                for (String p : y.getString("decoration", "").split(";")) if (!p.isBlank()) e.decoration.add(Long.parseLong(p, 36));
                entries.put(e.id, e);
            } catch (IOException | InvalidConfigurationException | RuntimeException broken) {
                log.accept("masters/" + f.getName() + " is unreadable (" + broken.getMessage() + "); that master tree is not managed until the file is fixed.");
            }
        }
    }

    synchronized void add(Entry e) { entries.put(e.id, e); save(e); }

    /** Writes the record (atomically: temp file, then move). */
    synchronized void save(Entry e) {
        YamlConfiguration y = new YamlConfiguration();
        y.set("id", e.id); y.set("world", e.world.toString()); y.set("world-name", e.worldName); y.set("species", e.species);
        y.set("x", e.cx); y.set("y", e.y); y.set("z", e.cz); y.set("room", e.room); y.set("depth", e.depth); y.set("seed", e.seed);
        y.set("facing", e.facing); y.set("runes", e.runes); y.set("rings", e.rings); y.set("ring-style", e.ringStyle); y.set("veins", e.veins);
        if (e.collector != null) y.set("collector", e.collector.toString());
        y.set("planter", e.planter); y.set("status", e.status.name()); y.set("index", e.index); y.set("placed", e.placed); y.set("skipped", e.skipped);
        y.set("removal-index", e.removalIndex); y.set("original-rows", e.originalRows);
        y.set("logged", e.logged); y.set("created", e.created);
        y.set("box", List.of(e.minX, e.minY, e.minZ, e.maxX, e.maxY, e.maxZ));
        StringBuilder d = new StringBuilder();
        for (long p : e.decoration) { if (!d.isEmpty()) d.append(';'); d.append(Long.toString(p, 36)); }
        y.set("decoration", d.toString());
        y.set("recipe", e.recipeYaml);
        try {
            folder.mkdirs();
            File tmp = new File(folder, e.id + ".yml.tmp");
            Files.writeString(tmp.toPath(), y.saveToString(), StandardCharsets.UTF_8);
            Files.move(tmp.toPath(), new File(folder, e.id + ".yml").toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException failure) {
            log.accept("masters/" + e.id + ".yml could not be written: " + failure.getMessage());
        }
    }

    /** Appends one replaced block ("x y z state") to the tree's originals file. */
    synchronized void original(Entry e, int x, int y, int z, String state) {
        try {
            BufferedWriter w = originals.get(e.id);
            if (w == null) {
                folder.mkdirs();
                w = Files.newBufferedWriter(new File(folder, e.id + ".orig").toPath(), StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                originals.put(e.id, w);
            }
            w.write(x + " " + y + " " + z + " " + state);
            w.newLine();
            if (e.originalRows >= 0) e.originalRows++;
        } catch (IOException failure) {
            throw new java.io.UncheckedIOException(failure);
        }
    }

    /** Flushes the originals before the progress that relies on them is saved. */
    synchronized void flush(Entry e) {
        BufferedWriter w = originals.get(e.id);
        if (w != null) try { w.flush(); } catch (IOException failure) { throw new java.io.UncheckedIOException(failure); }
    }

    synchronized void closeFiles() {
        for (BufferedWriter w : originals.values()) try { w.close(); } catch (IOException ignored) { }
        originals.clear();
    }

    /** The replaced blocks of a tree: packed position to block state (the first state written wins). */
    Map<Long, String> originals(Entry e) {
        Map<Long, String> out = new HashMap<>();
        int count = journalRows(e, out);
        return count < 0 || e.originalRows >= 0 && count != e.originalRows ? null : out;
    }

    /** A crash can flush additional complete journal rows before the corresponding growth cursor reaches disk. */
    synchronized int resumeRows(Entry e) {
        if (e.originalRows < 0) return -1;
        int actual = journalRows(e, null);
        if (actual < e.originalRows) throw new IllegalStateException("Restore masters/" + e.id + ".orig from backup before resuming.");
        return actual;
    }

    private int journalRows(Entry e, Map<Long, String> states) {
        flush(e);
        File f = new File(folder, e.id + ".orig");
        if (!f.isFile()) return !f.exists() && e.originalRows == 0 ? 0 : -1;
        int rows = 0;
        try (BufferedReader r = Files.newBufferedReader(f.toPath(), StandardCharsets.UTF_8)) {
            String line;
            while ((line = r.readLine()) != null) {
                String[] parts = line.split(" ", 4);
                if (parts.length < 4 || parts[3].isBlank()) return -1;
                long position = pos(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
                if (states != null) states.putIfAbsent(position, parts[3]);
                rows++;
            }
        } catch (IOException | RuntimeException failure) {
            log.accept("masters/" + e.id + ".orig could not be read completely: " + failure.getMessage());
            return -1;
        }
        return rows;
    }

    synchronized boolean archived(String id) { return !entries.containsKey(id) && new File(new File(folder, "removed"), id + ".yml").isFile(); }

    /** Removes the tree's files (after a removal); the files are moved into masters/removed/, never deleted. */
    synchronized void forget(Entry e) {
        BufferedWriter w = originals.remove(e.id);
        if (w != null) try { w.close(); } catch (IOException ignored) { }
        entries.remove(e.id);
        File removed = new File(folder, "removed");
        removed.mkdirs();
        for (String ext : new String[]{".yml", ".orig"}) {
            File f = new File(folder, e.id + ext);
            if (f.isFile()) try { Files.move(f.toPath(), new File(removed, e.id + ext).toPath(), StandardCopyOption.REPLACE_EXISTING); }
            catch (IOException failure) { log.accept("masters/" + e.id + ext + " could not be moved aside: " + failure.getMessage()); }
        }
    }

    synchronized List<Entry> growing() {
        List<Entry> out = new ArrayList<>();
        for (Entry e : entries.values()) if (e.status != Status.GROWN) out.add(e);
        return out;
    }
}
