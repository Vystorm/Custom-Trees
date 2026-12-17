package at.esoren.customtrees;

import Vystorm.vystorm_core._uiMethods.settings.Setting;
import Vystorm.vystorm_core._uiMethods.settings.SettingsSection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import org.bukkit.entity.Player;

/** Settings of Timber: the admin settings section and each player's own choice (on/off and fell mode) with the /trees timber command. Runs on the player's thread for the personal parts. */
final class TimberSettings {
    private final TimberFeature feature;

    TimberSettings(TimberFeature feature) { this.feature = feature; }

    void registerSettings() {
        if (feature.settingsRegistered) return;
        try {
            LinkedHashMap<String, String> modes = new LinkedHashMap<>();
            modes.put("server", feature.lang.ref("timber.player.mode-server"));
            modes.put("drop", feature.lang.ref("timber.player.mode-drop"));
            modes.put("fall", feature.lang.ref("timber.player.mode-fall"));
            SettingsSection section = SettingsSection.player(TimberFeature.SECTION_ID, feature.lang.ref("timber.player.title"),
                    feature.lang.ref("timber.player.description"), List.of(
                            Setting.toggle(TimberFeature.PREF_USE, feature.lang.ref("timber.player.use.label"), feature.lang.ref("timber.player.use.description"),
                                    this::personalPreference,
                                    (player, value) -> {
                                        if (!feature.options.playerChoice()) return feature.lang.ref("timber.player.locked");
                                        feature.plugin.core().settings().prefs().setBool(feature.plugin.owner(), player, TimberFeature.PREF_USE, value);
                                        if (value) TimberFeature.singleLogHint(feature, player);
                                        return null;
                                    }).permission(TimberFeature.PERMISSION),
                            Setting.choice(TimberFeature.PREF_MODE, feature.lang.ref("timber.player.mode.label"), feature.lang.ref("timber.player.mode.description"), modes,
                                    player -> TimberOptions.PlayerMode.parse(feature.plugin.core().settings().prefs().text(feature.plugin.owner(), player, TimberFeature.PREF_MODE, "server")).id(),
                                    (player, value) -> {
                                        if (!feature.options.playerChoice()) return feature.lang.ref("timber.player.locked");
                                        feature.plugin.core().settings().prefs().setText(feature.plugin.owner(), player, TimberFeature.PREF_MODE, TimberOptions.PlayerMode.parse(value).id());
                                        return null;
                                    }).permission(TimberFeature.PERMISSION),
                            Setting.toggle("inventory-saplings", feature.lang.ref("timber.inventory-saplings"), feature.lang.ref("timber.inventory-saplings-help"),
                                    p -> TimberFeature.inventorySaplings(feature, p), (player, value) -> {
                                        feature.plugin.core().settings().prefs().setBool(feature.plugin.owner(), player, "inventory-saplings", value);
                                        return null;
                                    }).permission(TimberFeature.PERMISSION)));
            feature.plugin.core().settings().register(feature.plugin.owner(), section);
            feature.settingsRegistered = true;
        } catch (RuntimeException failure) {
            feature.plugin.debug().mid("[CustomTrees/Timber] Personal timber settings unavailable: " + failure);
        }
    }

    boolean personalPreference(Player player) {
        var data = player.getPersistentDataContainer();
        // Timber stays on by default for everyone, new players included (released behaviour since 1.0)
        boolean fallback = true;
        try { return feature.plugin.core().settings().prefs().bool(feature.plugin.owner(), player, TimberFeature.PREF_USE, fallback); }
        catch (RuntimeException unavailable) { return fallback; }
    }

    boolean personallyEnabled(Player player) {
        if (!feature.options.playerChoice()) return true;
        return personalPreference(player);
    }

    TimberOptions.PlayerMode personalMode(Player player) {
        if (!feature.options.playerChoice()) return TimberOptions.PlayerMode.SERVER;
        try { return TimberOptions.PlayerMode.parse(feature.plugin.core().settings().prefs().text(feature.plugin.owner(), player, TimberFeature.PREF_MODE, "server")); }
        catch (RuntimeException failure) { return TimberOptions.PlayerMode.SERVER; }
    }

    /**
     * {@code /customtrees timber [on|off|fall|drop|server]}: the player's own timber switch and mode (same store as
     * /vsettings → Timber). Without a word it shows the current choice. Locked while {@code player-choice} is false.
     */
    void personalCommand(Player player, String word) {
        String choice = word == null ? null : word.trim().toLowerCase(Locale.ROOT);
        if (choice != null && !TimberFeature.PERSONAL_WORDS.contains(choice)) { feature.lang.send(player, "timber.player.usage"); return; }
        if (choice != null) {
            if (!feature.options.playerChoice()) { feature.lang.send(player, "timber.player.locked-chat"); return; }
            var prefs = feature.plugin.core().settings().prefs();
            switch (choice) {
                case "on" -> prefs.setBool(feature.plugin.owner(), player, TimberFeature.PREF_USE, true);
                case "off" -> prefs.setBool(feature.plugin.owner(), player, TimberFeature.PREF_USE, false);
                default -> {
                    prefs.setBool(feature.plugin.owner(), player, TimberFeature.PREF_USE, true);
                    prefs.setText(feature.plugin.owner(), player, TimberFeature.PREF_MODE, TimberOptions.PlayerMode.parse(choice).id());
                }
            }
        }
        if (choice != null && !"off".equals(choice)) TimberFeature.singleLogHint(feature, player);
        String key = !personallyEnabled(player) ? "timber.player.state-off" : switch (personalMode(player)) {
            case DROP -> "timber.player.mode-drop";
            case FALL -> "timber.player.mode-fall";
            case SERVER -> "timber.player.mode-server";
        };
        String state = feature.lang.plain(player, key);
        feature.lang.send(player, "timber.player.now", "state", state);
    }}
