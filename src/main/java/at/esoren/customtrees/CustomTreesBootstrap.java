package at.esoren.customtrees;

import org.bukkit.plugin.java.JavaPlugin;

/** Bukkit entry point. Checks the Core version and starts the Core-backed implementation. */
public final class CustomTreesBootstrap extends JavaPlugin {
    static final String MIN_CORE_VERSION = "0.84.0";
    private Object delegate;
    private Runnable stop;

    /** Returns the Core-backed implementation, or null before it started or after shutdown. */
    public Object fullPlugin() {
        return delegate;
    }

    @Override public void onEnable() {
        if (!Vystorm.vystorm_core.CoreApi.atLeast(MIN_CORE_VERSION)) {
            getLogger().severe("CustomTrees requires Vystorm Core " + MIN_CORE_VERSION
                    + " or newer; startup aborted. Please update Vystorm Core.");
            getServer().getPluginManager().disablePlugin(this);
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
