package at.esoren.customtrees;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.bukkit.configuration.ConfigurationSection;

/**
 * Settings of the built-in timber ({@code timber.*} in config.yml). Every value is clamped or falls back to its
 * default, so a typo never stops the plugin; the choice values avoid YAML's on/off/yes/no booleans.
 */
record TimberOptions(boolean enabled, Mode mode, Trigger trigger, int trunkPercent, Sneaking sneaking,
        boolean requireAxe, List<String> worlds, boolean playerChoice, Map<SizeClass, TypeMode> treeTypes,
        double durabilityPerLog, boolean spareTool, boolean leafDrops, boolean intoInventory,
        int maxBlocks, int maxRadius, int maxHeight, int minLeaves, boolean naturalGround,
        boolean coreProtectCheck, boolean onlyGeneratedTrees, int maxDisplays, int fallTicks,
        int blocksPerTick, int checksPerTick, int fallsPerWorld, int fallsPerPlayer, int maxFallingTrees, int maxFallingTreesPerPlayer, boolean pauseForOtherTimber,
        int percentMemorySeconds, List<String> protectedRegionKinds, boolean replant,
        int maxFallBlocks, int displaysPerTick, int viewDistance, int tickBudgetMillis) {

    /** How a felled tree comes down. */
    enum Mode {
        /** Straight down: the tree breaks layer by layer from the cut upwards, items land under each block. */
        DROP,
        /** A real tree fall: the tree topples away from the player around its stump and turns into items. */
        FALL;

        String id() { return name().toLowerCase(Locale.ROOT); }

        static Mode parse(String value, Mode fallback) {
            if (value == null) return fallback;
            return switch (value.trim().toLowerCase(Locale.ROOT)) {
                case "drop" -> DROP;
                case "fall" -> FALL;
                default -> fallback;
            };
        }
    }

    /** When a tree comes down. */
    enum Trigger {
        /** Breaking any log of the tree fells the whole tree. */
        FIRST_LOG,
        /** The tree falls once {@code trunk-percent} of the trunk cross-section at the chopped height is cut. */
        PERCENT;

        String id() { return this == FIRST_LOG ? "first-log" : "percent"; }

        static Trigger parse(String value, Trigger fallback) {
            if (value == null) return fallback;
            return switch (value.trim().toLowerCase(Locale.ROOT)) {
                case "first-log", "first_log" -> FIRST_LOG;
                case "percent" -> PERCENT;
                default -> fallback;
            };
        }
    }

    /** Whether the player has to sneak (or must not sneak) for the timber to work. */
    enum Sneaking {
        STANDING, SNEAKING, ANY;

        String id() { return name().toLowerCase(Locale.ROOT); }

        boolean allows(boolean sneaking) {
            return this == ANY || (this == SNEAKING) == sneaking;
        }

        static Sneaking parse(String value, Sneaking fallback) {
            if (value == null) return fallback;
            return switch (value.trim().toLowerCase(Locale.ROOT)) {
                case "standing" -> STANDING;
                case "sneaking" -> SNEAKING;
                case "any" -> ANY;
                default -> fallback;
            };
        }
    }

    /** Size class of a detected tree, from the trunk cross-section and the block count. */
    enum SizeClass {
        /** Single trees, 2x2 trees, shrubs and hedges. */
        SMALL,
        /** 3x3 giants. */
        GIANT,
        /** 5x5 colossi. */
        COLOSSAL,
        /** 10x10 world trees and everything bigger. */
        WORLD;

        String id() { return name().toLowerCase(Locale.ROOT); }

        /** @param trunk logs in the cut cross-section; @param blocks all blocks of the tree */
        static SizeClass of(int trunk, int blocks) {
            if (trunk > 48 || blocks > 20_000) return WORLD;
            if (trunk > 12) return COLOSSAL;
            if (trunk > 4) return GIANT;
            return SMALL;
        }
    }

    /** Per tree type: follow the server/player mode, force one mode, or keep the timber away from this type. */
    enum TypeMode {
        SERVER_MODE, DROP, FALL, DISABLED;

        String id() { return this == SERVER_MODE ? "server-mode" : name().toLowerCase(Locale.ROOT); }

        static TypeMode parse(String value, TypeMode fallback) {
            if (value == null) return fallback;
            return switch (value.trim().toLowerCase(Locale.ROOT)) {
                case "server-mode", "server_mode", "server" -> SERVER_MODE;
                case "drop" -> DROP;
                case "fall" -> FALL;
                case "disabled" -> DISABLED;
                default -> fallback;
            };
        }
    }

    /** What a player picked in /vsettings (or {@link #SERVER} = no own choice). */
    enum PlayerMode {
        SERVER, DROP, FALL;

        String id() { return name().toLowerCase(Locale.ROOT); }

        static PlayerMode parse(String value) {
            if (value == null) return SERVER;
            return switch (value.trim().toLowerCase(Locale.ROOT)) {
                case "drop" -> DROP;
                case "fall" -> FALL;
                default -> SERVER;
            };
        }
    }

    static final List<String> DEFAULT_REGION_KINDS = List.of("spawn", "safe", "arena", "arena-zone", "market", "dungeon", "structure");

    /**
     * Values that config.yml files of 1.49.0 and older carry for keys this version no longer ships: they were copied from
     * the jar, so a file with exactly these values was never changed by the admin and gets the new behaviour. Any other
     * value was set on purpose and is kept (see {@link #fallDuration} and {@link #legacyCap}).
     */
    static final int LEGACY_FALL_TICKS = 40, LEGACY_FALLS_PER_WORLD = 4, LEGACY_FALLS_PER_PLAYER = 1;

    /**
     * {@code performance.max-falling-trees} of the unreleased 1.50.0 candidate (one server-wide cap, default 32). The
     * candidate ran on test servers, and Core's config update may have written that default into their files: exactly 32
     * counts as the copied default and is ignored; any other value was set on purpose and stays the server-wide safety
     * net while {@code max-falling-trees-total} keeps its default (see {@link #totalFalls}).
     */
    static final int CANDIDATE_MAX_FALLING_TREES = 32;

    /**
     * Animated-fall limits. Per player is the real limit. The total is only a safety net against a tick collapse:
     * an animated tree costs about 0.18 ms per tick on the server thread (20 trees in one tick measured at about
     * 3.5 ms/tick without viewers), so 128 at once is about 22 ms of the 50 ms tick, and 6 per player is about 1 ms.
     */
    static final int DEFAULT_PER_PLAYER = 6, MAX_PER_PLAYER = 64, DEFAULT_TOTAL = 128, MAX_TOTAL = 512;

    /**
     * Blocks removed per tick, shared by all fells. Removing a block with its drops costs about 10 µs on the server
     * thread (measured on Purpur 26.3), so 500 keep a giant's removal near 5 ms per tick. Up to 1.49.0 and in the 1.50.0
     * test builds the default was 1500 (about 15 ms per tick): a file with exactly 1500 counts as the copied old default.
     */
    static final int DEFAULT_BLOCKS_PER_TICK = 500, LEGACY_BLOCKS_PER_TICK = 1500;

    static int blocksPerTick(ConfigurationSection c, int fallback) {
        int value = c.getInt("performance.blocks-per-tick", fallback);
        return value == LEGACY_BLOCKS_PER_TICK ? fallback : value;
    }

    /** {@code fallsPerWorld}/{@code fallsPerPlayer} value for "no own cap" (only {@code maxFallingTrees} counts). */
    static final int NO_CAP = 0;

    static final TimberOptions DEFAULTS = new TimberOptions(true, Mode.FALL, Trigger.FIRST_LOG, 80, Sneaking.STANDING,
            true, List.of(), true, defaultTypes(), 1.0, true, true, false,
            150_000, 64, 200, 4, true, true, false, 400, 70, DEFAULT_BLOCKS_PER_TICK, 1000, NO_CAP, NO_CAP, DEFAULT_TOTAL, DEFAULT_PER_PLAYER, true, 600, DEFAULT_REGION_KINDS, true,
            8000, 150, 80, 4);

    TimberOptions {
        worlds = List.copyOf(worlds);
        treeTypes = Map.copyOf(treeTypes);
        protectedRegionKinds = List.copyOf(protectedRegionKinds);
    }

    private static Map<SizeClass, TypeMode> defaultTypes() {
        Map<SizeClass, TypeMode> types = new EnumMap<>(SizeClass.class);
        for (SizeClass size : SizeClass.values()) types.put(size, TypeMode.SERVER_MODE);
        return types;
    }

    /** Reads {@code timber.*}; missing or broken values use the defaults, numbers are clamped to their range. */
    static TimberOptions read(ConfigurationSection root) {
        TimberOptions d = DEFAULTS;
        ConfigurationSection c = root == null ? null : root.getConfigurationSection("timber");
        if (c == null) {
            if (root == null || !root.getBoolean("settings.share-growth-worlds")) return d;
            c = new org.bukkit.configuration.file.YamlConfiguration();
        }
        Map<SizeClass, TypeMode> types = new EnumMap<>(SizeClass.class);
        for (SizeClass size : SizeClass.values()) {
            types.put(size, TypeMode.parse(c.getString("tree-types." + size.id()), TypeMode.SERVER_MODE));
        }
        List<String> worlds = WorldScope.worlds(root, "timber");
        List<String> kinds = new ArrayList<>();
        if (c.isList("protected-region-kinds")) {
            for (String kind : c.getStringList("protected-region-kinds"))
                if (kind != null && !kind.isBlank()) kinds.add(kind.trim().toLowerCase(Locale.ROOT));
        } else kinds.addAll(DEFAULT_REGION_KINDS);
        double durability = c.getDouble("tool.durability-per-log", d.durabilityPerLog());
        if (!Double.isFinite(durability)) durability = d.durabilityPerLog();
        String leaves = c.getString("drops.leaves", "vanilla");
        return new TimberOptions(
                c.getBoolean("enabled", d.enabled()),
                Mode.parse(c.getString("mode"), d.mode()),
                Trigger.parse(c.getString("trigger"), d.trigger()),
                Math.clamp(c.getInt("trunk-percent", d.trunkPercent()), 1, 100),
                Sneaking.parse(c.getString("sneaking"), d.sneaking()),
                c.getBoolean("require-axe", d.requireAxe()),
                worlds,
                c.getBoolean("player-choice", d.playerChoice()),
                types,
                Math.clamp(durability, 0.0, 10.0),
                c.getBoolean("tool.spare-tool", d.spareTool()),
                !"none".equalsIgnoreCase(leaves == null ? "" : leaves.trim()),
                c.getBoolean("drops.into-inventory", d.intoInventory()),
                Math.clamp(c.getInt("detection.max-blocks", d.maxBlocks()), 16, 250_000),
                Math.clamp(c.getInt("detection.max-radius", d.maxRadius()), 4, 96),
                Math.clamp(c.getInt("detection.max-height", d.maxHeight()), 8, 384),
                Math.clamp(c.getInt("detection.min-leaves", d.minLeaves()), 0, 1000),
                c.getBoolean("detection.natural-ground", d.naturalGround()),
                c.getBoolean("detection.coreprotect-check", d.coreProtectCheck()),
                c.getBoolean("detection.only-generated-trees", d.onlyGeneratedTrees()),
                Math.clamp(c.getInt("fall.max-displays", d.maxDisplays()), 16, 2000),
                Math.clamp(fallDuration(c, d.fallTicks()), 10, 200),
                Math.clamp(blocksPerTick(c, d.blocksPerTick()), 64, 20_000),
                Math.clamp(c.getInt("performance.checks-per-tick", d.checksPerTick()), 64, 20_000),
                legacyCap(c, "performance.falls-per-world", LEGACY_FALLS_PER_WORLD, 64),
                legacyCap(c, "performance.falls-per-player", LEGACY_FALLS_PER_PLAYER, 16),
                Math.clamp(totalFalls(c, d.maxFallingTrees()), 1, MAX_TOTAL),
                Math.clamp(c.getInt("performance.max-falling-trees-per-player", d.maxFallingTreesPerPlayer()), 1, MAX_PER_PLAYER),
                !"run-both".equalsIgnoreCase(String.valueOf(c.getString("other-timber-plugins", "pause")).trim()),
                Math.clamp(c.getInt("percent-memory-seconds", d.percentMemorySeconds()), 10, 86_400),
                kinds,
                c.getBoolean("replant", d.replant()),
                Math.clamp(c.getInt("fall.max-tree-blocks", d.maxFallBlocks()), 0, 250_000),
                Math.clamp(c.getInt("performance.displays-per-tick", d.displaysPerTick()), 16, 5000),
                Math.clamp(c.getInt("fall.view-distance", d.viewDistance()), 0, 256),
                Math.clamp(c.getInt("performance.max-ms-per-tick", d.tickBudgetMillis()), 1, 50));
    }

    /**
     * {@code fall.duration-ticks}, except that an old {@code fall.fall-ticks} other than its old default 40 (set on
     * purpose) is kept while {@code duration-ticks} still has its default: Core's config update writes the new key with
     * its default into old files on the first start, so "key missing" cannot tell an upgrade apart.
     */
    static int fallDuration(ConfigurationSection c, int fallback) {
        int duration = c.getInt("fall.duration-ticks", fallback);
        if (c.isSet("fall.fall-ticks") && duration == fallback) {
            int legacy = c.getInt("fall.fall-ticks", LEGACY_FALL_TICKS);
            if (legacy != LEGACY_FALL_TICKS) return legacy;
        }
        return duration;
    }

    /**
     * {@code performance.max-falling-trees-total}, except that the candidate key {@code max-falling-trees} with a value
     * other than its copied default 32 is kept while the new key still has its default.
     */
    static int totalFalls(ConfigurationSection c, int fallback) {
        int total = c.getInt("performance.max-falling-trees-total", fallback);
        if (c.isSet("performance.max-falling-trees") && total == fallback) {
            int candidate = c.getInt("performance.max-falling-trees", CANDIDATE_MAX_FALLING_TREES);
            if (candidate != CANDIDATE_MAX_FALLING_TREES) return candidate;
        }
        return total;
    }

    /**
     * How many trees one player may have falling with animation at once: {@code max-falling-trees-per-player}, or a
     * kept old {@code falls-per-player} when that is lower. The only place this number is worked out (a
     * permission-based override would hook in where {@code TimberFeature} asks for it).
     */
    int playerFallLimit() {
        return fallsPerPlayer > 0 ? Math.min(fallsPerPlayer, maxFallingTreesPerPlayer) : maxFallingTreesPerPlayer;
    }

    /**
     * Old per-world/per-player fall limits (1.49.0 and older refused further trees there). A value other than the old
     * default stays an own cap for animated falls (further trees come down without animation); the old default, 0 or a
     * missing key means no own cap.
     */
    static int legacyCap(ConfigurationSection c, String path, int legacyDefault, int max) {
        if (!c.isSet(path)) return NO_CAP;
        int value = c.getInt(path, legacyDefault);
        if (value == legacyDefault || value <= 0) return NO_CAP;
        return Math.min(value, max);
    }

    /** Whether the timber may run in this world ({@code worlds} empty = every world). */
    boolean worldAllowed(String world) {
        if (worlds.isEmpty()) return true;
        for (String name : worlds) if (name.equalsIgnoreCase(world)) return true;
        return false;
    }

    /**
     * The mode a tree comes down with, or null when the timber must not touch this tree type. A tree type set to
     * {@code disabled} always wins, then a forced type mode, then the player's own choice (when allowed), then the
     * server mode.
     */
    Mode effectiveMode(SizeClass size, PlayerMode playerMode) {
        TypeMode type = treeTypes.getOrDefault(size, TypeMode.SERVER_MODE);
        return switch (type) {
            case DISABLED -> null;
            case DROP -> Mode.DROP;
            case FALL -> Mode.FALL;
            case SERVER_MODE -> !playerChoice || playerMode == null || playerMode == PlayerMode.SERVER ? mode
                    : playerMode == PlayerMode.DROP ? Mode.DROP : Mode.FALL;
        };
    }

    /**
     * The whole decision for one chop by the player who broke the log (with several players at one tree, only the
     * breaker counts): null = only the chopped log breaks, like vanilla. The server stays above the player: timber
     * off, no permission or a tree type set to {@code disabled} always mean null, a forced type mode beats the player's
     * mode, and with {@code player-choice: false} the player's own switch and mode are ignored (server rules apply).
     *
     * @param personalUse the player's on/off switch in /vsettings (or /customtrees timber on|off)
     * @param personalMode the player's fall/drop choice ({@link PlayerMode#SERVER} = none)
     */
    Mode decide(boolean permitted, boolean personalUse, PlayerMode personalMode, SizeClass size) {
        if (!enabled || !permitted) return null;
        if (playerChoice && !personalUse) return null;
        return effectiveMode(size, personalMode);
    }

    /** Logs of the trunk cross-section that must be cut before the tree falls (at least one). */
    static int requiredCuts(int trunk, int percent) {
        if (trunk <= 0) return 1;
        return Math.max(1, Math.min(trunk, (int) Math.ceil(trunk * Math.clamp(percent, 1, 100) / 100.0 - 1e-9)));
    }
}
