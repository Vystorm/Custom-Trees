package at.esoren.customtrees;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;

/**
 * One wild tree variant described by settings (1.52.0, {@code forms.yml}): trunk, branches, crown pieces, roots, extras,
 * block palette and limits. {@link FormGenerator} turns it into a {@link BlockPlan}; every range is rolled per tree from
 * the tree's own random (seeded by world seed and position), so the same world grows the same trees.
 * <p>
 * The model is meant to carry the plugin's other builders later (2x2, 3x3, 5x5 and the world forms): a builder is a
 * trunk with a width, branches and crown pieces; what those need on top is listed in the CHANGELOG of 1.52.0.
 */
record TreeForm(String species, String id, double weight, Map<String, Double> biomes, Palette palette, Trunk trunk,
        Branches branches, List<Crown> crown, Roots roots, Extras extras, Limits limits) {

    /** A closed range of whole or decimal numbers; {@code roll} gives one value per tree. */
    record Range(double min, double max) {
        static Range of(double value) { return new Range(value, value); }

        double roll(Random random) { return max <= min ? min : min + random.nextDouble() * (max - min); }

        int rollInt(Random random) {
            int lo = (int) Math.round(min), hi = (int) Math.round(max);
            return hi <= lo ? lo : lo + random.nextInt(hi - lo + 1);
        }

        @Override public String toString() { return min == max ? fmt(min) : "[" + fmt(min) + ", " + fmt(max) + "]"; }

        private static String fmt(double v) { return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v); }
    }

    /**
     * Blocks of the form. {@code flowering} (optional) replaces {@code floweringShare} of the leaves (azalea, cherry);
     * {@code root} is the root block of arching roots, {@code hanging} what hangs under leaves (propagules, pale moss).
     */
    record Palette(Material log, Material wood, Material leaves, Material flowering, double floweringShare, Material root,
            Material hanging, Material light, Material rising) {
        Palette(Material log, Material wood, Material leaves, Material flowering, double floweringShare, Material root, Material hanging) {
            this(log, wood, leaves, flowering, floweringShare, root, hanging, null, null);
        }

        /**
         * 1.52.0: the crown is made of cap blocks (huge mushroom blocks, nether wart blocks), not leaves: they do not
         * decay, so no leaf distance applies, but they must hang together with the stem.
         */
        boolean caps() { return !leaves.name().endsWith("_LEAVES"); }
    }

    /**
     * Trunk: {@code height} in blocks from the base; {@code width} 1 or 2 (0 = as the replaced tree); {@code lean} =
     * how far the top leans out in blocks, reached in diagonal steps from {@code leanFrom} (share of the height);
     * {@code forks} top forks (dark oak, acacia) going out {@code forkLength} blocks at {@code forkRise} (blocks up
     * per block out).
     */
    record Trunk(Range height, Range heightWide, int width, Range lean, Range leanFrom, Range forks, Range forkLength, Range forkRise) { }

    /** Side branches: count, start (share of trunk height), length in blocks, rise per block out, sub-branches each. */
    record Branches(Range count, Range start, Range length, Range rise, Range sub) {
        static final Branches NONE = new Branches(Range.of(0), Range.of(0.5), Range.of(0), Range.of(0), Range.of(0));
    }

    /**
     * Crown shapes. DOME = a cap with a closed top and walls hanging down (red huge mushroom), HAT = a fungus hat: full
     * on top, widening downwards as a shell (crimson and warped fungi), DIAMOND = a rhombus seen from above, pointed at
     * top and bottom (poplar).
     */
    enum Shape { BLOB, DISC, TIERS, CONE, UMBRELLA, WEEPING, PADS, DOME, HAT, DIAMOND }

    enum Anchor { TOP, BRANCHES, TRUNK, FORKS }

    /**
     * One crown piece. {@code radius} and {@code height} in blocks, {@code offset} up from the anchor, {@code ragged}
     * = chance to leave out a cell of the outer shell. TIERS uses {@code from}/{@code to} (share of trunk height) and
     * {@code spacing}; WEEPING {@code hang} (strand length); PADS are flat discs at each anchor. Since the second 1.52.0
     * run: {@code radiusWide} replaces the radius on a 2x2 trunk (null = radius plus 1.2 for tiers, the radius else),
     * {@code sparse} = chance to leave out any cell (airy crowns), {@code taper} = how much each layer of an umbrella
     * or disc shrinks, {@code width} = the piece only on a trunk of that width (0 = always); anchor {@code trunk} on a
     * shape other than tiers sits on the trunk at {@code from} of its height.
     */
    record Crown(Shape shape, Anchor anchor, Range radius, Range height, Range offset, double ragged, Range from, Range to,
            Range spacing, Range hang, Range radiusWide, double sparse, double taper, int width) {
        Crown(Shape shape, Anchor anchor, Range radius, Range height, Range offset, double ragged, Range from, Range to,
                Range spacing, Range hang) {
            this(shape, anchor, radius, height, offset, ragged, from, to, spacing, hang, null, 0, -1, 0);
        }
    }

    enum RootStyle { NONE, BUTTRESS, ARCH }

    /**
     * Roots: BUTTRESS = short logs flaring out at the foot; ARCH = the trunk starts {@code lift} blocks above the ground
     * and stands on {@code count} arches of the palette's root block reaching {@code reach} blocks out (mangrove).
     */
    record Roots(RootStyle style, Range count, Range reach, Range lift) {
        static final Roots NONE = new Roots(RootStyle.NONE, Range.of(0), Range.of(0), Range.of(0));
    }

    /**
     * Extras as chances: {@code trunkVines} per open trunk side, {@code crownVines} per crown edge cell (hanging 1-3),
     * {@code hanging} per leaf with air below (palette's hanging block), {@code beeNest} once per tree.
     */
    record Extras(double trunkVines, double crownVines, double hanging, double beeNest, Range hangingLength, double lights,
            double rising, Range risingLength) {
        Extras(double trunkVines, double crownVines, double hanging, double beeNest) {
            this(trunkVines, crownVines, hanging, beeNest, Range.of(1), 0, 0, Range.of(1));
        }

        static final Extras NONE = new Extras(0, 0, 0, 0);
    }

    /** Hard limits the generator never exceeds: logs (with roots), horizontal reach from the trunk, height. */
    record Limits(int maxLogs, int maxRadius, int maxHeight) { }

    // ------------------------------------------------------------------------------------------------ parsing

    /** Problem in one form: {@code path} names the setting, {@code message} what is wrong. */
    static class FormException extends IllegalArgumentException {
        final String path;

        FormException(String path, String message) {
            super(path + ": " + message);
            this.path = path;
        }
    }

    static final List<String> KEYS = List.of("weight", "biomes", "palette", "trunk", "branches", "crown", "roots", "extras", "limits");

    /** Reads one variant ({@code species.<species>.variants.<id>}); throws {@link FormException} with a clear path. */
    static TreeForm parse(String species, String id, ConfigurationSection s, Palette speciesPalette) {
        String at = "species." + species + ".variants." + id;
        for (String key : s.getKeys(false)) if (!KEYS.contains(key)) throw new FormException(at + "." + key, "unknown setting (known: " + KEYS + ")");
        double weight = number(s, at, "weight", 1, 0, 1000);
        Map<String, Double> biomes = new LinkedHashMap<>();
        ConfigurationSection b = s.getConfigurationSection("biomes");
        if (b != null) for (String biome : b.getKeys(false)) biomes.put(biome.toLowerCase(Locale.ROOT).replace("minecraft:", ""), number(b, at + ".biomes", biome, 1, 0, 1000));
        Palette palette = palette(s.getConfigurationSection("palette"), at + ".palette", speciesPalette);
        ConfigurationSection t = section(s, at, "trunk", true);
        String ta = at + ".trunk";
        Range height = range(t, ta, "height", null, 1, 4096);
        Trunk trunk = new Trunk(height, range(t, ta, "height-wide", height, 1, 4096), (int) number(t, ta, "width", 0, 0, 25),
                range(t, ta, "lean", Range.of(0), 0, 12), range(t, ta, "lean-from", Range.of(0.3), 0, 1),
                range(t, ta, "forks", Range.of(0), 0, 6), range(t, ta, "fork-length", Range.of(2), 0, 12),
                range(t, ta, "fork-rise", Range.of(1), 0, 4));
        Branches branches = Branches.NONE;
        ConfigurationSection br = s.getConfigurationSection("branches");
        if (br != null) {
            String a = at + ".branches";
            branches = new Branches(range(br, a, "count", Range.of(0), 0, 16), range(br, a, "start", Range.of(0.5), 0, 1),
                    range(br, a, "length", Range.of(2), 0, 16), range(br, a, "rise", Range.of(0.4), -1, 3), range(br, a, "sub", Range.of(0), 0, 4));
        }
        List<Crown> crown = new ArrayList<>();
        List<?> pieces = s.getList("crown");
        if (pieces == null || pieces.isEmpty()) throw new FormException(at + ".crown", "needs at least one crown piece");
        for (int i = 0; i < pieces.size(); i++) {
            String a = at + ".crown[" + (i + 1) + "]";
            if (!(pieces.get(i) instanceof Map<?, ?> map)) throw new FormException(a, "must be a block like {shape: blob, radius: [2, 3]}");
            crown.add(crown(map, a));
        }
        Roots roots = Roots.NONE;
        ConfigurationSection r = s.getConfigurationSection("roots");
        if (r != null) {
            String a = at + ".roots";
            RootStyle style = choice(r.getString("style", "none"), RootStyle.class, a + ".style");
            roots = new Roots(style, range(r, a, "count", Range.of(0), 0, 16), range(r, a, "reach", Range.of(2), 0, 12), range(r, a, "lift", Range.of(0), 0, 8));
            if (style == RootStyle.ARCH && palette.root() == null) throw new FormException(a + ".style", "arch roots need palette.root");
        }
        Extras extras = Extras.NONE;
        ConfigurationSection e = s.getConfigurationSection("extras");
        if (e != null) {
            String a = at + ".extras";
            List<String> known = List.of("trunk-vines", "crown-vines", "hanging", "hanging-length", "bee-nest", "lights", "rising", "rising-length");
            for (String key : e.getKeys(false)) if (!known.contains(key)) throw new FormException(a + "." + key, "unknown setting (known: " + known + ")");
            extras = new Extras(number(e, a, "trunk-vines", 0, 0, 1), number(e, a, "crown-vines", 0, 0, 1), number(e, a, "hanging", 0, 0, 1), number(e, a, "bee-nest", 0, 0, 1),
                    range(e, a, "hanging-length", Range.of(1), 1, 12), number(e, a, "lights", 0, 0, 1), number(e, a, "rising", 0, 0, 1),
                    range(e, a, "rising-length", Range.of(1), 1, 12));
            if (extras.hanging() > 0 && palette.hanging() == null) throw new FormException(a + ".hanging", "needs palette.hanging");
            if (extras.lights() > 0 && palette.light() == null) throw new FormException(a + ".lights", "needs palette.light");
            if (extras.rising() > 0 && palette.rising() == null) throw new FormException(a + ".rising", "needs palette.rising");
        }
        ConfigurationSection l = section(s, at, "limits", true);
        String la = at + ".limits";
        Limits limits = new Limits((int) number(l, la, "max-logs", 0, 1, 10_000_000), (int) number(l, la, "max-radius", 0, 1, 256), (int) number(l, la, "max-height", 0, 2, 4096));
        if (Math.max(trunk.height().max(), trunk.heightWide().max()) > limits.maxHeight()) throw new FormException(ta + ".height", "is higher than limits.max-height " + limits.maxHeight());
        return new TreeForm(species, id, weight, Map.copyOf(biomes), palette, trunk, branches, List.copyOf(crown), roots, extras, limits);
    }

    static Palette palette(ConfigurationSection p, String at, Palette fallback) {
        if (p == null) {
            if (fallback == null) throw new FormException(at, "missing (log and leaves are needed)");
            return fallback;
        }
        Material log = material(p, at, "log", fallback == null ? null : fallback.log(), true);
        Material leaves = material(p, at, "leaves", fallback == null ? null : fallback.leaves(), true);
        Material wood = material(p, at, "wood", fallback == null ? log : fallback.wood(), false);
        Material flowering = material(p, at, "flowering", fallback == null ? null : fallback.flowering(), false);
        Material root = material(p, at, "root", fallback == null ? null : fallback.root(), false);
        Material hanging = material(p, at, "hanging", fallback == null ? null : fallback.hanging(), false);
        Material light = material(p, at, "light", fallback == null ? null : fallback.light(), false);
        Material rising = material(p, at, "rising", fallback == null ? null : fallback.rising(), false);
        double share = number(p, at, "flowering-share", fallback == null ? 0 : fallback.floweringShare(), 0, 1);
        if (log == null) throw new FormException(at + ".log", "missing");
        if (leaves == null) throw new FormException(at + ".leaves", "missing");
        return new Palette(log, wood == null ? log : wood, leaves, flowering, share, root, hanging, light, rising);
    }

    /**
     * A block by name. A name this server does not know (a newer block on an older server, for example poplar before
     * 26.3) makes the form unavailable instead of broken: {@link UnknownBlock}.
     */
    static Material material(ConfigurationSection s, String at, String key, Material fallback, boolean needed) {
        String name = s.getString(key);
        if (name == null) return fallback;
        Material m = Material.matchMaterial(name.trim().toUpperCase(Locale.ROOT).replace("MINECRAFT:", ""));
        if (m == null) {
            String bare = name.trim().toLowerCase(Locale.ROOT).replace("minecraft:", "");
            // blocks of newer versions (pale garden 1.21.4, poplar 26.3): the form is left out quietly on older servers
            if (bare.contains("poplar") || bare.startsWith("pale_")) throw new UnknownBlock(at + "." + key, name);
            throw new FormException(at + "." + key, "unknown block '" + name + "'");
        }
        return m;
    }

    /** A block name the running server does not have (newer version): the form is left out without an error. */
    static final class UnknownBlock extends FormException {
        UnknownBlock(String path, String name) { super(path, "unknown block '" + name + "' on this server"); }
    }

    private static Crown crown(Map<?, ?> map, String at) {
        org.bukkit.configuration.MemoryConfiguration c = new org.bukkit.configuration.MemoryConfiguration();
        for (Map.Entry<?, ?> e : map.entrySet()) c.set(String.valueOf(e.getKey()), e.getValue());
        List<String> known = List.of("shape", "anchor", "radius", "radius-wide", "height", "offset", "ragged", "sparse", "taper", "width",
                "from", "to", "spacing", "hang");
        for (String key : c.getKeys(false)) if (!known.contains(key)) throw new FormException(at + "." + key, "unknown setting (known: " + known + ")");
        Shape shape = choice(c.getString("shape"), Shape.class, at + ".shape");
        Anchor anchor = choice(c.getString("anchor", shape == Shape.TIERS ? "trunk" : "top"), Anchor.class, at + ".anchor");
        return new Crown(shape, anchor, range(c, at, "radius", null, 0.5, 12), range(c, at, "height", Range.of(2), 1, 24),
                range(c, at, "offset", Range.of(0), -12, 12), number(c, at, "ragged", 0.15, 0, 0.9), range(c, at, "from", Range.of(0.3), 0, 1),
                range(c, at, "to", Range.of(1), 0, 1.2), range(c, at, "spacing", Range.of(2), 1, 6), range(c, at, "hang", Range.of(0), 0, 12),
                range(c, at, "radius-wide", null, 0.5, 14, true), number(c, at, "sparse", 0, 0, 0.6), number(c, at, "taper", -1, -1, 4),
                (int) number(c, at, "width", 0, 0, 2));
    }

    static <E extends Enum<E>> E choice(String value, Class<E> type, String at) {
        if (value == null) throw new FormException(at, "missing");
        try { return Enum.valueOf(type, value.trim().toUpperCase(Locale.ROOT).replace('-', '_')); }
        catch (IllegalArgumentException wrong) {
            List<String> names = new ArrayList<>();
            for (E e : type.getEnumConstants()) names.add(e.name().toLowerCase(Locale.ROOT).replace('_', '-'));
            throw new FormException(at, "'" + value + "' is none of " + names);
        }
    }

    private static ConfigurationSection section(ConfigurationSection s, String at, String key, boolean needed) {
        ConfigurationSection c = s.getConfigurationSection(key);
        if (c == null && needed) throw new FormException(at + "." + key, "missing");
        return c;
    }

    static double number(ConfigurationSection s, String at, String key, double fallback, double min, double max) {
        Object v = s.get(key);
        if (v == null) {
            if (fallback < min || fallback > max) throw new FormException(at + "." + key, "missing");
            return fallback;
        }
        if (!(v instanceof Number n)) throw new FormException(at + "." + key, "'" + v + "' is no number");
        double d = n.doubleValue();
        if (d < min || d > max) throw new FormException(at + "." + key, Range.fmt(d) + " is outside " + Range.fmt(min) + " to " + Range.fmt(max));
        return d;
    }

    /** A number or a list {@code [min, max]}; {@code fallback} null = required. */
    static Range range(ConfigurationSection s, String at, String key, Range fallback, double min, double max) {
        return range(s, at, key, fallback, min, max, false);
    }

    /** As {@link #range(ConfigurationSection, String, String, Range, double, double)}; {@code optional}: null when missing. */
    static Range range(ConfigurationSection s, String at, String key, Range fallback, double min, double max, boolean optional) {
        Object v = s.get(key);
        String path = at + "." + key;
        if (v == null) {
            if (fallback == null && !optional) throw new FormException(path, "missing");
            return fallback;
        }
        Range r;
        if (v instanceof Number n) r = Range.of(n.doubleValue());
        else if (v instanceof List<?> list && list.size() == 2 && list.get(0) instanceof Number a && list.get(1) instanceof Number b)
            r = new Range(a.doubleValue(), b.doubleValue());
        else throw new FormException(path, "'" + v + "' must be a number or [min, max]");
        if (r.min() > r.max()) throw new FormException(path, "min " + Range.fmt(r.min()) + " is above max " + Range.fmt(r.max()));
        if (r.min() < min || r.max() > max) throw new FormException(path, r + " is outside " + Range.fmt(min) + " to " + Range.fmt(max));
        return r;
    }
}
