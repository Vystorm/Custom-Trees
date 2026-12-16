package at.esoren.customtrees;

import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.PanelContext;
import Vystorm.vystorm_core.panel.Ui;
import Vystorm.vystorm_core.panel.PanelOpenResult;
import Vystorm.vystorm_core.panel.PanelSpec;
import Vystorm.vystorm_core.panel.Panels;
import Vystorm.vystorm_core.panel.Result;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.bukkit.entity.Player;

/** Optional Core integration, loaded only behind the capability guard in the plugin. */
final class TreesPanels {
    record Target(UUID id, String name) {}

    private final CustomTreesPlugin plugin;
    private final Panels panels;
    private final HerbariumPanel herbariumPanel;
    private final PlantingPanel plantingPanel;
    private final Map<UUID, Target> targets = new java.util.concurrent.ConcurrentHashMap<>();

    TreesPanels(CustomTreesPlugin plugin) {
        this.plugin = plugin;
        panels = plugin.core().gui().panels().of(plugin.owner());
        herbariumPanel = new HerbariumPanel(plugin.herbarium(), plugin.planting(), herbariumActions(plugin, p -> {
            var target = target(p);
            TreeMenus.collectors(plugin, p, null, 0, () -> plugin.herbarium().open(p, target.id(), target.name()));
        }));
        plantingPanel = new PlantingPanel(plugin.planting(), plugin.herbarium(), plantingActions(plugin), plugin.masters(), MasterPanel.actions(plugin));
    }

    void register() {
        Lang lang = plugin.lang();
        // Keep the existing /vmenu registrations: their openers reset the target to self and handle open failures.
        panels.register("hub", PanelSpec.builder(lang.ref("qol.hub")).access(p -> plugin.isEnabled())
                .render(ctx -> TreeMenus.hubButtons(plugin, ctx.player()).panel(ctx))
                .dialogFallback(true).fallback(p -> TreeMenus.hub(plugin, p)).build());
        panels.register("saplings", PanelSpec.builder(lang.ref("planting.sapling-tab"))
                .access(p -> plugin.isEnabled() && (plugin.planting().saplingUsable(p) || plugin.planting().breedUsable(p)))
                .render(ctx -> withHub(plantingPanel.saplings(ctx), ctx)).dialogFallback(true)
                .fallback(plugin.planting()::openSaplings).build());
        panels.register(HerbariumPanel.NAME, PanelSpec.builder(lang.ref("herbarium.menu-title"))
                .access(p -> plugin.isEnabled() && plugin.herbarium().usable(p))
                .render(ctx -> {
                    Target target = target(ctx.player());
                    return withHub(herbariumPanel.render(ctx, target.id(), target.name()), ctx);
                })
                .fallback(p -> {
                    Target target = target(p);
                    plugin.herbarium().openChest(p, target.id(), target.name());
                }).build());
        panels.register(PlantingPanel.NAME, PanelSpec.builder(lang.ref("planting.menu-title"))
                .access(p -> plugin.isEnabled() && plugin.planting().usable(p))
                .render(ctx -> withHub(plantingPanel.render(ctx), ctx)).fallback(plugin.planting()::openChest).build());
        // master trees (1.53.0): the same page as the planting menu's master tab, opened by bone meal on a square
        MasterPanel.Actions master = MasterPanel.actions(plugin);
        panels.register(MasterPanel.NAME, PanelSpec.builder(lang.ref("master.menu-title"))
                .access(p -> plugin.isEnabled() && plugin.masters() != null && plugin.masters().usable(p))
                .render(ctx -> MasterPanel.page(ctx, MasterPanel.view(plugin.masters(), ctx.player()), master))
                .fallback(p -> plugin.masters().openChest(p)).build());
    }

    private Target target(Player player) {
        return targets.getOrDefault(player.getUniqueId(), new Target(player.getUniqueId(), player.getName()));
    }

    boolean openHerbarium(Player viewer, UUID target, String name) {
        targets.put(viewer.getUniqueId(), new Target(target, name == null ? viewer.getName() : name));
        return panels.open(viewer, HerbariumPanel.NAME) != PanelOpenResult.NONE;
    }

    boolean openPlanting(Player player) { return panels.open(player, PlantingPanel.NAME) != PanelOpenResult.NONE; }

    private Panel withHub(Panel panel, PanelContext ctx) {
        return panel.footer(Ui.button("hub").label(ctx.text("qol.hub")).onClick(a -> {
            a.closeAndThen(plugin::commandHub);
            return Result.ok();
        }));
    }

    boolean openHub(Player player) { return panels.open(player, "hub") != PanelOpenResult.NONE; }
    boolean openSaplings(Player player) { return panels.open(player, "saplings") != PanelOpenResult.NONE; }

    boolean openMaster(Player player) { return panels.open(player, MasterPanel.NAME) != PanelOpenResult.NONE; }

    void forget(UUID player) {
        targets.remove(player);
        herbariumPanel.forget(player);
    }

    void close() {
        plugin.core().gui().panels().release(plugin.owner());
        targets.clear();
    }

    private static Result herbariumCheck(CustomTreesPlugin plugin, Player player) {
        if (!plugin.isEnabled() || !player.isOnline() || !plugin.herbarium().enabled())
            return Result.error(plugin.lang().plain(player, "feature-off"));
        if (!player.hasPermission("customtrees.herbarium"))
            return Result.error(plugin.lang().plain(player, "command.no-permission"));
        return Result.ok();
    }

    private static Result plantingCheck(CustomTreesPlugin plugin, Player player) {
        if (!plugin.isEnabled() || !player.isOnline() || !plugin.planting().options().enabled())
            return Result.error(plugin.lang().plain(player, "feature-off"));
        if (!player.hasPermission("customtrees.plant"))
            return Result.error(plugin.lang().plain(player, "command.no-permission"));
        return Result.ok();
    }

    /** Sapling editing is available independently of formation planting. */
    private static Result saplingCheck(CustomTreesPlugin plugin, Player player) {
        if (!plugin.isEnabled() || !player.isOnline()) return Result.error(plugin.lang().plain(player, "feature-off"));
        if (!CustomTreesPlugin.enabled(plugin, Feature.CROWN_CHOICE)) return Result.error(plugin.lang().plain(player, "feature-off"));
        if (!player.hasPermission("customtrees.grow")) return Result.error(plugin.lang().plain(player, "command.no-permission"));
        return Result.ok();
    }

    static HerbariumPanel.Actions herbariumActions(CustomTreesPlugin plugin) {
        return herbariumActions(plugin, p -> plugin.herbarium().sendTop(p));
    }

    private static HerbariumPanel.Actions herbariumActions(CustomTreesPlugin plugin, java.util.function.Consumer<Player> standings) {
        return new HerbariumPanel.Actions() {
            public Result check(Player player) { return herbariumCheck(plugin, player); }
            public void suggest(Player player, String plant) {
                if (check(player).success()) plugin.herbarium().suggest(player, plant);
            }
            public void top(Player player) {
                if (check(player).success()) standings.accept(player);
            }
            public void planting(Player player) {
                if (check(player).success() && plantingCheck(plugin, player).success()) plugin.planting().openMenu(player);
            }
        };
    }

    static PlantingPanel.Actions plantingActions(CustomTreesPlugin plugin) {
        return new PlantingPanel.Actions() {
            public Result check(Player player) { return plantingCheck(plugin, player); }
            public Result arm(Player player, PlantingStencil.Pattern pattern) {
                Result check = check(player);
                if (!check.success()) return check;
                if (!plugin.planting().menuPatterns().contains(pattern) || !pattern.allowed(plugin.planting().options()))
                    return Result.error(plugin.lang().plain(player, "planting.disabled"));
                plugin.planting().arm(player, pattern);
                return Result.ok();
            }
            public Result disarm(Player player) {
                Result check = check(player);
                if (!check.success()) return check;
                plugin.planting().disarm(player);
                return Result.ok();
            }
            public void herbarium(Player player) {
                if (check(player).success() && herbariumCheck(plugin, player).success())
                    plugin.herbarium().open(player, player.getUniqueId(), player.getName());
            }
            public Result chooseForm(Player player, GrowthSapling.CrownForm form) {
                Result check = saplingCheck(plugin, player);
                if (!check.success()) return check;
                plugin.planting().saplingChoice(player, plugin.planting().saplingChoice(player).withForm(form));
                return Result.ok();
            }
            public Result chooseSize(Player player, GrowthSapling.GrowthClass size) {
                Result check = saplingCheck(plugin, player);
                if (!check.success()) return check;
                plugin.planting().saplingChoice(player, plugin.planting().saplingChoice(player).withSize(size));
                return Result.ok();
            }
            public Result makeSapling(Player player) {
                Result check = saplingCheck(plugin, player);
                if (!check.success()) return check;
                return plugin.planting().makeSapling(player).panel(plugin, player);
            }
            public SaplingBreeding.Parents parents(Player player) { return SaplingBreeding.Parents.held(player); }
            public String description(Player player, SaplingBreeding.Parents parents) { return parents.description(plugin, player); }
            public Result breed(Player player, SaplingBreeding.Parents parents) {
                if (!plugin.isEnabled() || !player.isOnline() || !plugin.planting().breedUsable(player))
                    return Result.error(plugin.lang().plain(player, "breeding.unavailable"));
                return plugin.planting().breed(player, parents).panel(plugin, player);
            }
            public String status(Player player) { return plugin.planting().selectionStatus(player); }
            public int hedgeLength(Player player) { return plugin.planting().hedgeLength(player); }
            public Result hedgeLength(Player player, int length) {
                Result check = check(player);
                if (!check.success()) return check;
                plugin.planting().hedgeLength(player, length);
                return Result.ok();
            }
        };
    }
}
