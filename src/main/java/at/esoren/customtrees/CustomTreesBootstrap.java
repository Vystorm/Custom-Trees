package at.esoren.customtrees;

import java.util.Arrays;
import java.util.regex.Pattern;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/** The Bukkit entry point can start even when the optional Core jar is absent. */
public final class CustomTreesBootstrap extends JavaPlugin {
    static final String MIN_CORE_VERSION = "0.65.0";
    private static final Pattern CORE_VERSION = Pattern.compile("([0-9]+(?:\\.[0-9]+){0,2})(?:[-+].*)?");
    private Object delegate;
    private Runnable stop;

    static boolean supportsCore(String version) {
        var match = CORE_VERSION.matcher(version);
        if (!match.matches()) return false;
        try {
            return Arrays.compare(parts(match.group(1)), parts(MIN_CORE_VERSION)) >= 0;
        } catch (NumberFormatException invalid) {
            return false;
        }
    }

    private static int[] parts(String version) {
        int[] numbers = Arrays.stream(version.split("\\.")).mapToInt(Integer::parseInt).toArray();
        return Arrays.copyOf(numbers, 3);
    }

    /** Returns the Core-backed implementation, or null in Lite mode or after shutdown. */
    public Object fullPlugin() {
        return delegate;
    }

    @Override public void onEnable() {
        Plugin core = getServer().getPluginManager().getPlugin("vystorm_core");
        if (core == null || !core.isEnabled() || !supportsCore(core.getDescription().getVersion())) {
            new LiteMode().start(this);
            return;
        }
        CustomTreesPlugin full = new CustomTreesPlugin(this);
        delegate = full;
        stop = full::onDisable;
        full.onEnable();
    }

    @Override public void onDisable() {
        delegate = null;
        if (stop != null) {
            stop.run();
            stop = null;
        }
    }
}