package at.esoren.customtrees;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;

/**
 * One master tree of {@code masters.yml} (1.53.0): the plant of its 25x25 square, its palette, its crown size, its
 * default rune and colour pair and an ordered list of named shape pieces with parameters. Parsing checks every key
 * against the piece's schema and names the path of a wrong value ({@code masters.oak.pieces[3].reach}).
 *
 * <p>Numbers may be written as expressions of the tree height {@code H}, the crown radius {@code R} and the leaf
 * scale {@code S} (square root of R / 44), for example {@code 0.17H + 14}; a list {@code [min, max]} is rolled for
 * every tree from its seed, so two trees of one species differ while one place always gives the same tree.
 */
record MasterRecipe(String key, List<Material> plants, Map<String, Material> palette, int radius, String rune,
                    Material froglight, Material terracotta, Expr runeBottom, boolean orientFacing, double orientOffset,
                    double orientJitter, List<Piece> pieces, String source) {

    /** Thrown for a broken entry; the message starts with the path of the wrong setting. */
    static final class RecipeException extends Exception {
        RecipeException(String path, String problem) { super(path + ": " + problem); }
    }

    /** A block this server does not know (newer Minecraft): the master is quietly unavailable here. */
    static final class UnknownBlock extends Exception {
        UnknownBlock(String name) { super(name); }
    }

    /** {@code c + h*H + r*R + s*S}. */
    record Expr(double c, double h, double r, double s) {
        static final Expr ZERO = new Expr(0, 0, 0, 0);
        static Expr of(double c) { return new Expr(c, 0, 0, 0); }

        double eval(double height, double radius) {
            return c + h * height + r * radius + s * Math.sqrt(radius / 44.0);
        }

        static Expr parse(Object value, String path) throws RecipeException {
            if (value instanceof Number n) return of(n.doubleValue());
            if (!(value instanceof String text)) throw new RecipeException(path, "must be a number or an expression like 0.17H + 14");
            String s = text.replace(" ", "").toUpperCase(Locale.ROOT);
            if (s.isEmpty()) throw new RecipeException(path, "is empty");
            double c = 0, h = 0, r = 0, q = 0;
            int i = 0;
            while (i < s.length()) {
                int sign = 1;
                if (s.charAt(i) == '+' || s.charAt(i) == '-') { sign = s.charAt(i) == '-' ? -1 : 1; i++; }
                int start = i;
                while (i < s.length() && (Character.isDigit(s.charAt(i)) || s.charAt(i) == '.')) i++;
                double number;
                if (start == i) number = 1;
                else {
                    try { number = Double.parseDouble(s.substring(start, i)); }
                    catch (NumberFormatException bad) { throw new RecipeException(path, "'" + text + "' is no valid number"); }
                }
                char unit = i < s.length() && Character.isLetter(s.charAt(i)) ? s.charAt(i++) : 0;
                switch (unit) {
                    case 0 -> { if (start == i) throw new RecipeException(path, "'" + text + "' is no valid expression"); c += sign * number; }
                    case 'H' -> h += sign * number;
                    case 'R' -> r += sign * number;
                    case 'S' -> q += sign * number;
                    default -> throw new RecipeException(path, "'" + text + "': only H (height), R (crown radius) and S (leaf scale) may follow a number");
                }
                if (i < s.length() && s.charAt(i) != '+' && s.charAt(i) != '-')
                    throw new RecipeException(path, "'" + text + "' is no valid expression");
            }
            return new Expr(c, h, r, q);
        }
    }

    /** A number or a {@code [min, max]} range of expressions. */
    record Value(Expr lo, Expr hi) {
        boolean range() { return hi != null; }
    }

    /** One piece (or one entry of a piece's list) with its checked values. */
    record Piece(String type, String path, Map<String, Object> values) {
        boolean has(String k) { return values.containsKey(k); }
        Object get(String k) { return values.get(k); }
    }

    /** Value kinds of the schema. */
    enum Kind { NUMBER, INT, BOOL, WORD, NUMBERS, ENTRIES }

    record Field(Kind kind, Set<String> words, Map<String, Field> entry, boolean required) {
        static Field num() { return new Field(Kind.NUMBER, null, null, false); }
        static Field req() { return new Field(Kind.NUMBER, null, null, true); }
        static Field integer() { return new Field(Kind.INT, null, null, false); }
        static Field bool() { return new Field(Kind.BOOL, null, null, false); }
        static Field word(String... words) { return new Field(Kind.WORD, Set.of(words), null, false); }
        static Field nums() { return new Field(Kind.NUMBERS, null, null, false); }
        static Field entries(Map<String, Field> entry) { return new Field(Kind.ENTRIES, null, entry, false); }
    }

    private static Map<String, Field> fields(Object... pairs) {
        Map<String, Field> m = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) m.put((String) pairs[i], (Field) pairs[i + 1]);
        return Collections.unmodifiableMap(m);
    }

    static final String[] DRAPE_BLOCKS = {"leaves", "vine", "hanging", "glow-berries", "hanging-roots", "propagule"};

    /** Every piece type with its settings (see the header of masters.yml). */
    static final Map<String, Map<String, Field>> SCHEMA;
    static {
        Map<String, Map<String, Field>> s = new LinkedHashMap<>();
        Field n = Field.num();
        s.put("stem", fields("from", n, "top", Field.req(), "base", Field.nums(), "to", Field.nums(), "lean", n, "r0", Field.req(), "r1", Field.req(),
                "flare", n, "flare-length", n, "taper", n, "lobes", Field.integer(), "lobe-amp", n, "twist", n, "gnarl", n, "fissure", n,
                "hollow", Field.bool(), "spine", Field.bool()));
        s.put("burls", fields("count", Field.integer()));
        s.put("roots", fields("gap", n, "gap-angle", n, "count", Field.integer(), "reach", n, "start", n, "r0", n, "style", Field.word("surface", "fin", "arch")));
        Map<String, Field> limb = fields("angle", n, "start", n, "reach", n, "tip", n, "dome-rx", n, "dome-ry", n, "lead", Field.bool());
        s.put("limbs", fields("list", Field.entries(limb), "count", Field.integer(), "angle", n, "jitter", n, "start", n, "reach", n, "tip", n,
                "reach-jitter", n, "sweep", n, "droop", n, "dome-rx", n, "dome-ry", n, "dome-along", n, "dome-lift", n));
        s.put("sag-limbs", fields("list", Field.entries(fields("angle", n, "reach", n, "tip", n)), "fork", n, "rise", n, "r0", n, "r1", n,
                "tip-dome-rx", n, "tip-dome-ry", n, "tip-dome-lift", n, "mid-dome-rx", n, "mid-dome-ry", n, "mid-dome-lift", n));
        s.put("dome", fields("x", n, "z", n, "angle", n, "distance", n, "y", Field.req(), "rx", Field.req(), "ry", Field.req()));
        s.put("crown", fields("points", Field.integer(), "tropism", n, "wobble", n, "from", n, "to", n, "reach", n, "lump", n, "shell", n,
                "limb-r", n, "leaf", n, "flat", n, "holes", n, "draw-seeds", Field.bool()));
        s.put("clear-zone", fields("below", Field.req(), "radius", Field.req()));
        s.put("gaps", fields("count", Field.integer(), "from", n, "to", n, "spread", n, "size", n));
        s.put("dead-limbs", fields("anchor", Field.word("trunk", "lead"), "count", Field.integer(), "from", n, "step", n, "angle", n,
                "angle-step", n, "up", n, "length", n, "r0", n, "forks", Field.integer()));
        s.put("opening", fields("angle", n, "relative", Field.word("facing", "tree"), "from", n, "to", Field.req(), "width", Field.req(),
                "shape", Field.word("rect", "arch", "taper"), "lining", Field.word("none", "charred")));
        s.put("fallen-limb", fields("angle", n, "distance", n, "length", n, "r", n));
        s.put("nests", fields("count", Field.integer(), "from", n, "to", n));
        s.put("snow", fields("from", n, "chance", n));
        s.put("whorls", fields("from", n, "top-gap", n, "spacing", n, "branches", n, "skip", n, "missing", n, "reach", n, "stagger", n));
        s.put("stubs", fields("from", n, "to", n, "step", n, "length", n));
        s.put("leaders", fields("count", Field.integer(), "start", n, "top", n, "lower-last", n, "out", n, "radius", n));
        s.put("snag-top", fields("length", n, "radius", n));
        s.put("torch-stems", fields("tops", Field.nums(), "angles", Field.nums(), "spread", n, "r-centre", n, "r", n, "foot-radius", n, "foot-height", n));
        s.put("torch-crown", fields("limbs", Field.integer(), "radius-centre", n, "radius", n, "from", n, "points", Field.integer(), "tropism", n,
                "wobble", n, "limb-r", n, "leaf", n, "flat", n, "holes", n, "tip", n, "flame-start", n));
        s.put("leaf-bands", fields("from", n, "low", n, "high", n));
        s.put("stem-cluster", fields("count", Field.integer(), "tops", n, "reach", n, "jitter", n, "base", n, "from", n, "turn", n,
                "r0", n, "r0-step", n, "r1", n, "flare", n, "twist", n, "gnarl", n, "seed-from", n,
                "dome-rx", n, "dome-ry", n, "dome-along", n, "dome-at", n, "dome-lift", n));
        s.put("lattice", fields("strands", Field.integer(), "top", Field.req(), "helix", n, "turn", n, "r", n, "fused", n, "fused-r", n,
                "lean", n, "bend", n, "taper", n, "lean-angle", n));
        s.put("strands", fields("list", Field.entries(fields("angle", n, "from", n, "reach", n, "to", n, "r0", n, "r1", n, "feet", Field.integer(), "sag", n)),
                "block", Field.word("wood", "root")));
        s.put("root-drops", fields("count", Field.integer(), "height", n, "distance", n, "mid-air", n, "drift", n, "spacing", n, "bow", n, "block", Field.word("wood", "root")));
        s.put("loops", fields("count", Field.integer(), "height", n, "span", n, "sag", n, "r", n));
        s.put("plates", fields("list", Field.entries(fields("angle", n, "offset", n, "height", n, "radius", n)), "fork", n, "lean-angle", n,
                "shift", n, "knee", n, "stem-r0", n, "stem-r1", n, "spokes", Field.integer(), "thickness", n, "holes", n, "top-scale", n));
        s.put("legs", fields("count", Field.integer(), "out", n, "to", n, "top", n, "r0", n, "r1", n, "gate-radius", n, "gate-height", n, "roots", Field.integer(), "root-reach", n));
        Map<String, Field> cap = fields("angle", n, "height", n, "offset", n, "radius", n, "thickness", n, "dome", n, "droop", n, "curl", n, "tilt", n);
        s.put("caps", fields("list", Field.entries(cap), "arm", Field.word("bezier", "stem", "none"), "arm-from", n, "arm-r0", n, "arm-r1", n,
                "base-offset", n, "sink", n, "vines-down", n, "vines-up", n, "lights", n, "holes", n, "edge", n));
        s.put("spiral-shelves", fields("count", Field.integer(), "step", n, "from", n, "to", n, "size", n, "size-swell", n, "offset", n, "tilt", n,
                "curl", n, "dome", n, "thickness", n, "vines-up", n, "lights", n, "holes", n,
                "top-radius", n, "top-height", n, "top-tilt", n, "top-dome", n, "top-thickness", n));
        s.put("tiers", fields("list", Field.entries(fields("height", n, "radius", n, "dome", n, "thickness", n)), "droop", n, "neck-from", n, "neck-r0", n, "neck-r1", n));
        s.put("skirt", fields("height", n, "width", n, "fall", n));
        s.put("spots", fields("from", n, "threshold", n));
        s.put("foot-bark", fields("to", n, "share", n));
        s.put("brackets", fields("count", Field.integer(), "from", n, "size", n, "thickness", n));
        s.put("up-vines", fields("count", Field.integer(), "distance", n, "length", n));
        s.put("aerial-roots", fields("count", Field.integer(), "style", Field.word("mangrove", "wood")));
        s.put("moss", fields("threshold", n, "to", n));
        s.put("trunk-vines", fields("density", n));
        s.put("drapes", fields("block", Field.word(DRAPE_BLOCKS), "chance", n, "length", n, "from", n, "beside", Field.bool(), "clump", n, "clear", n));
        s.put("ground-cover", fields("block", Field.word("petals", "carpet"), "from", n, "to", n, "chance", n));
        s.put("mound", fields("radius", n, "height", n, "slope", n, "dirt", n));
        s.put("leaf-mix", fields("share", n, "patch", n));
        s.put("cocoa", fields("count", Field.integer(), "from", n, "to", n));
        s.put("hearts", fields("count", Field.integer(), "from", n, "step", n, "angle", n));
        Map<String, Field> scaffoldLimb = fields("angle", n, "start", n, "reach", n, "tip", n, "r0", n, "r1", n, "forks", Field.integer(),
                "origin", Field.nums(), "dome-rx", n, "dome-ry", n);
        s.put("scaffold", fields("list", Field.entries(scaffoldLimb), "rise", n, "fork-at", n, "fork-spread", n, "fork-reach", n, "fork-rise", n,
                "dome-rx", n, "dome-ry", n, "sub-domes", Field.integer(), "sub-spread", n, "sub-size", n, "jitter", n, "fork-leaves", n));
        s.put("bark", fields());
        SCHEMA = Collections.unmodifiableMap(s);
    }

    /** Palette keys and their meaning: the block kind of the generator each one fills. */
    static final List<String> PALETTE_KEYS = List.of("log", "wood", "root", "leaves", "leaves-low", "leaves-high", "vine", "hanging",
            "carpet", "light", "spot", "petals", "glow-berries", "hanging-roots", "propagule", "snow", "nest", "heart", "up-vine",
            "moss-block", "rooted-dirt");

    static MasterRecipe parse(String key, ConfigurationSection s, String path) throws RecipeException, UnknownBlock {
        List<Material> plants = new ArrayList<>();
        Object plantValue = s.get("plant");
        List<?> plantNames = plantValue instanceof List<?> l ? l : plantValue == null ? List.of() : List.of(plantValue);
        if (plantNames.isEmpty()) throw new RecipeException(path + ".plant", "is missing (the block of the 25x25 square)");
        for (Object name : plantNames) plants.add(block(String.valueOf(name), path + ".plant"));
        Map<String, Material> palette = new LinkedHashMap<>();
        ConfigurationSection p = s.getConfigurationSection("palette");
        if (p == null) throw new RecipeException(path + ".palette", "is missing");
        for (String k : p.getKeys(false)) {
            if (!PALETTE_KEYS.contains(k)) throw new RecipeException(path + ".palette." + k, "unknown palette key (known: " + String.join(", ", PALETTE_KEYS) + ")");
            palette.put(k, block(p.getString(k), path + ".palette." + k));
        }
        for (String needed : List.of("log", "wood", "leaves"))
            if (!palette.containsKey(needed)) throw new RecipeException(path + ".palette." + needed, "is missing");
        int radius = s.getInt("radius", -1);
        if (radius < 20 || radius > 200) throw new RecipeException(path + ".radius", "must be a whole number from 20 to 200 (crown radius at height 255)");
        ConfigurationSection r = s.getConfigurationSection("rune");
        if (r == null) throw new RecipeException(path + ".rune", "is missing");
        String rune = r.getString("default", "");
        if (MasterRunes.index(rune) < 0) throw new RecipeException(path + ".rune.default", "'" + rune + "' is no Elder Futhark rune (" + String.join(", ", MasterRunes.NAMES) + ")");
        Material froglight = block(r.getString("froglight", "") + "_froglight", path + ".rune.froglight");
        if (!r.getString("froglight", "").matches("ochre|verdant|pearlescent")) throw new RecipeException(path + ".rune.froglight", "must be ochre, verdant or pearlescent");
        Material terracotta = block(r.getString("terracotta", "") + "_terracotta", path + ".rune.terracotta");
        Expr bottom = Expr.parse(r.get("bottom", 16), path + ".rune.bottom");
        String orient = s.getString("orient", "random");
        if (!orient.equals("random") && !orient.equals("facing")) throw new RecipeException(path + ".orient", "must be random or facing");
        double offset = s.getDouble("orient-offset", 0), jitter = s.getDouble("orient-jitter", 0);
        if (jitter < 0 || jitter > 360) throw new RecipeException(path + ".orient-jitter", "must be 0 to 360 degrees");
        List<?> list = s.getList("pieces");
        if (list == null || list.isEmpty()) throw new RecipeException(path + ".pieces", "is missing or empty");
        List<Piece> pieces = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            String pp = path + ".pieces[" + i + "]";
            if (!(list.get(i) instanceof Map<?, ?> raw)) throw new RecipeException(pp, "must be a map like {piece: stem, ...}");
            Object type = raw.get("piece");
            if (type == null || !SCHEMA.containsKey(String.valueOf(type)))
                throw new RecipeException(pp + ".piece", "'" + type + "' is no piece type (" + String.join(", ", SCHEMA.keySet()) + ")");
            pieces.add(piece(String.valueOf(type), raw, SCHEMA.get(String.valueOf(type)), pp, true));
        }
        if (!"stem".equals(pieces.getFirst().type()) && !"lattice".equals(pieces.getFirst().type()) && !"torch-stems".equals(pieces.getFirst().type()))
            throw new RecipeException(path + ".pieces[0]", "must be a stem, lattice or torch-stems (the trunk comes first)");
        return new MasterRecipe(key, List.copyOf(plants), Collections.unmodifiableMap(palette), radius, rune, froglight, terracotta, bottom, orient.equals("facing"), offset, jitter, List.copyOf(pieces), source(s));
    }

    private static Piece piece(String type, Map<?, ?> raw, Map<String, Field> schema, String path, boolean top) throws RecipeException {
        Map<String, Object> values = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : raw.entrySet()) {
            String k = String.valueOf(e.getKey());
            if (top && k.equals("piece")) continue;
            Field f = schema.get(k);
            String fp = path + "." + k;
            if (f == null) throw new RecipeException(fp, "unknown setting of " + type + " (known: " + String.join(", ", schema.keySet()) + ")");
            Object v = e.getValue();
            switch (f.kind()) {
                case NUMBER -> {
                    if (v instanceof List<?> range) {
                        if (range.size() != 2) throw new RecipeException(fp, "a range needs exactly two values [min, max]");
                        values.put(k, new Value(Expr.parse(range.get(0), fp + "[0]"), Expr.parse(range.get(1), fp + "[1]")));
                    } else values.put(k, new Value(Expr.parse(v, fp), null));
                }
                case INT -> {
                    if (!(v instanceof Number num) || num.doubleValue() != Math.rint(num.doubleValue()) || num.intValue() < 0 || num.intValue() > 10_000)
                        throw new RecipeException(fp, "must be a whole number from 0 to 10000");
                    values.put(k, num.intValue());
                }
                case BOOL -> {
                    if (!(v instanceof Boolean b)) throw new RecipeException(fp, "must be true or false");
                    values.put(k, b);
                }
                case WORD -> {
                    String w = String.valueOf(v).toLowerCase(Locale.ROOT);
                    if (!f.words().contains(w)) throw new RecipeException(fp, "'" + v + "' is not one of " + String.join(", ", f.words().stream().sorted().toList()));
                    values.put(k, w);
                }
                case NUMBERS -> {
                    if (!(v instanceof List<?> l) || l.isEmpty() || l.size() > 32) throw new RecipeException(fp, "must be a list of 1 to 32 numbers");
                    List<Expr> out = new ArrayList<>();
                    for (int i = 0; i < l.size(); i++) out.add(Expr.parse(l.get(i), fp + "[" + i + "]"));
                    values.put(k, List.copyOf(out));
                }
                case ENTRIES -> {
                    if (!(v instanceof List<?> l) || l.isEmpty() || l.size() > 32) throw new RecipeException(fp, "must be a list of 1 to 32 entries");
                    List<Piece> out = new ArrayList<>();
                    for (int i = 0; i < l.size(); i++) {
                        if (!(l.get(i) instanceof Map<?, ?> m)) throw new RecipeException(fp + "[" + i + "]", "must be a map");
                        out.add(piece(type, m, f.entry(), fp + "[" + i + "]", false));
                    }
                    values.put(k, List.copyOf(out));
                }
            }
        }
        for (Map.Entry<String, Field> e : schema.entrySet())
            if (e.getValue().required() && !values.containsKey(e.getKey())) throw new RecipeException(path + "." + e.getKey(), "is missing");
        return new Piece(type, path, Collections.unmodifiableMap(values));
    }

    static Material block(String name, String path) throws RecipeException, UnknownBlock {
        if (name == null || name.isBlank()) throw new RecipeException(path, "is missing");
        String n = name.trim().toLowerCase(Locale.ROOT).replace("minecraft:", "");
        if (!n.matches("[a-z0-9_]+")) throw new RecipeException(path, "'" + name + "' is no block name");
        Material m = Material.matchMaterial(n);
        if (m == null) throw new UnknownBlock(n);
        return m; // Material.isBlock() needs a running server on Paper 1.21+; a wrong item name fails when the tree is planned
    }

    /** The recipe as YAML text (stored with every grown tree, see {@link #fromSource}). */
    private static String source(ConfigurationSection s) {
        org.bukkit.configuration.file.YamlConfiguration y = new org.bukkit.configuration.file.YamlConfiguration();
        for (String k : s.getKeys(false)) y.set(k, s.get(k));
        return y.saveToString();
    }

    /** A recipe stored with a tree, parsed again. */
    static MasterRecipe fromSource(String key, String source) throws RecipeException, UnknownBlock {
        org.bukkit.configuration.file.YamlConfiguration y = new org.bukkit.configuration.file.YamlConfiguration();
        try { y.loadFromString(source); } catch (org.bukkit.configuration.InvalidConfigurationException broken) { throw new RecipeException("stored recipe", broken.getMessage()); }
        return parse(key, y, "stored " + key);
    }

    /** Whether {@code material} is one of this master's square plants. */
    boolean plant(Material material) { return plants.contains(material); }
}
