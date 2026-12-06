package at.esoren.customtrees;

import Vystorm.vystorm_core.panel.Result;
import org.bukkit.entity.Player;

/** The same localized outcome is delivered in chat or in the open panel. */
record SaplingResult(boolean success, String key, Object... values) {
    void send(CustomTreesPlugin plugin, Player player) { plugin.message(player, key, values); }

    Result panel(CustomTreesPlugin plugin, Player player) {
        String message = plugin.lang().plain(player, key, values);
        return success ? Result.ok(message) : Result.error(message);
    }
}
