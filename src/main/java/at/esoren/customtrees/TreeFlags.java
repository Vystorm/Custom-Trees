package at.esoren.customtrees;

import Vystorm.vystorm_core.region.AreaFlag;
import java.util.EnumMap;
import java.util.Locale;
import org.bukkit.Location;
import org.bukkit.entity.Player;

/** Optional Core integration. Only Registered links to the API added in Core 0.74.0. */
interface TreeFlags {
    enum Key {
        TIMBER(true), TREE_GROWTH(false), GIANT_TREES(false), TREE_GENERATION(false),
        TREE_REGROWTH(false), TREE_SHAKING(true), FRUIT_TREES(true), TREE_GARDEN(true);

        final boolean playerAction;
        Key(boolean playerAction) { this.playerAction = playerAction; }
        String id() { return name().toLowerCase(Locale.ROOT).replace('_', '-'); }
    }

    TreeFlags NONE = new TreeFlags() {};
    default boolean allowed(Key key, Location at) { return true; }
    default boolean allowedOrTell(Key key, Player player, Location at) { return true; }

    static TreeFlags create(CustomTreesPlugin plugin, boolean supported) {
        return supported ? new Registered(plugin) : NONE;
    }

    final class Registered implements TreeFlags {
        private final EnumMap<Key, AreaFlag> flags = new EnumMap<>(Key.class);

        private Registered(CustomTreesPlugin plugin) {
            var registry = plugin.core().area().flags();
            for (Key key : Key.values()) {
                String label = "area-flag." + key.id();
                flags.put(key, registry.register(plugin.owner(), key.id(), key.playerAction ? AreaFlag.Kind.PLAYER : AreaFlag.Kind.WORLD,
                        plugin.lang().ref(label), plugin.lang().ref(label + "-desc")));
            }
        }

        @Override public boolean allowed(Key key, Location at) { return flags.get(key).allowed(at); }
        @Override public boolean allowedOrTell(Key key, Player player, Location at) {
            return flags.get(key).allowedOrTell(player, at);
        }
    }
}
