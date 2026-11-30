package at.esoren.customtrees;

import org.bukkit.configuration.file.FileConfiguration;

/**
 * {@code master-trees.*} in config.yml (1.53.0). Placement runs in slices: per tick at most {@code blocksPerTick}
 * blocks, of them at most {@code leavesPerTick} leaves (every leaf changes the light below it), and never longer than
 * {@code maxMillisPerTick}; only the chunk being built and {@code chunksAhead} chunks after it are held loaded.
 */
record MasterSettings(boolean enabled, int blocksPerTick, int leavesPerTick, int maxMillisPerTick, int chunksAhead,
                      int maxBlocks, int maxCrownRadius, int minHeight, int coreProtectMax, boolean decorationDrops, int saveSeconds) {

    static final MasterSettings DEFAULTS = new MasterSettings(true, 1024, 768, 8, 4, 750_000, 160, 80, 25_000, false, 5);

    static MasterSettings load(FileConfiguration config) {
        return new MasterSettings(config.getBoolean("master-trees.enabled", true),
                value(config, "blocks-per-tick", 1024, 64, 8192),
                value(config, "leaves-per-tick", 768, 32, 8192),
                value(config, "max-ms-per-tick", 8, 1, 40),
                value(config, "chunks-ahead", 4, 0, 32),
                value(config, "max-blocks", 750_000, 50_000, 3_000_000),
                value(config, "max-crown-radius", 160, 40, 400),
                value(config, "min-height", 80, 48, 384),
                value(config, "coreprotect-max-entries", 25_000, 0, 1_000_000),
                config.getBoolean("master-trees.decoration-drops", false),
                value(config, "save-seconds", 5, 1, 60));
    }

    private static int value(FileConfiguration config, String key, int fallback, int min, int max) {
        Object raw = config.get("master-trees." + key, fallback);
        if (!(raw instanceof Number number) || number.doubleValue() != number.intValue() || number.intValue() < min || number.intValue() > max)
            throw new TreeSettingsException("master.invalid-setting", "setting", key, "min", min, "max", max);
        return number.intValue();
    }

    MasterPlan.Limits limits() { return new MasterPlan.Limits(maxBlocks, maxCrownRadius, minHeight); }
}
