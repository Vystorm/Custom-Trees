package at.esoren.customtrees;

import Vystorm.vystorm_core._uiMethods.autoGui.GuiCallbacks;
import Vystorm.vystorm_core.compat.dialog.DialogBody;
import Vystorm.vystorm_core.compat.dialog.DialogButton;
import Vystorm.vystorm_core.compat.dialog.DialogInput;
import Vystorm.vystorm_core.compat.dialog.DialogRequest;
import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.PanelContext;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.IntConsumer;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;

/** Shared menu entries for the Core hub and the paged chest browsers. */
final class TreeMenus {
    private TreeMenus() {}
    static final int PAGE_SIZE = 18;

    static int page(int requested, int count) {
        return Math.clamp(requested, 0, Math.max(0, (count - 1) / PAGE_SIZE));
    }

    record Button(Material icon, String label, Runnable action) {}

    static final class Buttons {
        final CustomTreesPlugin plugin;
        final Player viewer;
        final String title;
        final List<Button> entries = new ArrayList<>();

        Buttons(CustomTreesPlugin plugin, Player viewer, String title) {
            this.plugin = plugin;
            this.viewer = viewer;
            this.title = title;
        }
        void key(Material icon, String key, Runnable action) {
            add(icon, plugin.lang().plain(viewer, key), action);
        }
        void add(Material icon, String label, Runnable action) { entries.add(new Button(icon, label, action)); }

        void pages(int current, int count, IntConsumer open) {
            if (current > 0) key(Material.ARROW, "qol.previous", () -> open.accept(current - 1));
            if ((current + 1) * PAGE_SIZE < count) key(Material.ARROW, "qol.next", () -> open.accept(current + 1));
        }

        void open() {
            var inv = plugin.core().gui().createInventory(plugin.owner(), null, viewer.getUniqueId(),
                    Math.max(9, ((entries.size() + 8) / 9) * 9), plugin.lang().text(viewer, title), new GuiCallbacks() {
                @Override public void click(InventoryClickEvent event) {
                    event.setCancelled(true);
                    int slot = event.getRawSlot();
                    if (event.getClickedInventory() != event.getInventory() || slot < 0 || slot >= entries.size()) return;
                    Button selected = entries.get(slot);
                    if (selected.action == null) return;
                    CustomTreesPlugin.tasks(plugin).entity(viewer, () -> {
                        if (viewer.isOnline() && plugin.core().compat().inventory().top(viewer.getOpenInventory()) == event.getInventory()) {
                            viewer.closeInventory();
                            selected.action.run();
                        }
                    });
                }
            });
            for (int i = 0; i < entries.size(); i++) {
                Button b = entries.get(i);
                inv.setItem(i, HerbariumFeature.item(plugin.core().compat().platform(), b.icon, Component.text(b.label), List.of(), false));
            }
            viewer.openInventory(inv);
        }

        Panel panel(PanelContext ctx) {
            Panel panel = Panel.page(ctx.text(title));
            for (int i = 0; i < entries.size(); i++) {
                Button b = entries.get(i);
                panel.child(Ui.button("destination-" + i).label(b.label).icon(Ui.item(b.icon)).onClick(a -> {
                    a.closeAndThen(p -> b.action.run());
                    return Result.ok();
                }));
            }
            return panel;
        }
    }

    /** Core's portable dialog request also works on Paper versions without native dialog classes. */
    static void confirm(CustomTreesPlugin plugin, Player player, String title, String detail,
                        Runnable accept, Runnable back, java.util.function.Predicate<Player> valid) {
        Component label = Component.text(title);
        var request = new DialogRequest(label, List.of(DialogBody.plainMessage(Component.text(detail))), List.of(),
                List.of(new DialogButton(label, (p, response) -> accept.run())), valid, back);
        plugin.core().dialogs().open(plugin.owner(), player, request);
    }

    static void tile(CustomTreesPlugin plugin, Player player, Inventory inv, int slot, Material icon, String key, Object... args) {
        inv.setItem(slot, HerbariumFeature.item(plugin.core().compat().platform(), icon, plugin.lang().component(player, key, args), List.of(), false));
    }

    static Buttons hubButtons(CustomTreesPlugin plugin, Player p) {
        var buttons = new Buttons(plugin, p, "qol.hub");
        if (plugin.planting().usable(p)) buttons.key(Material.DARK_OAK_SAPLING, "planting.menu-title", () -> plugin.commandPlant(p, null));
        // 1.61.0: most-used first (planting, herbarium), then the sapling tools
        if (plugin.herbarium().usable(p)) buttons.key(Material.BOOK, "herbarium.menu-title", () -> plugin.commandHerbarium(p, null));
        if (plugin.planting().saplingUsable(p) || plugin.planting().breedUsable(p))
            buttons.key(Material.OAK_SAPLING, "planting.sapling-tab", () -> plugin.openSaplings(p));
        if (plugin.on(Feature.TIMBER) && p.hasPermission(TimberFeature.PERMISSION)) buttons.key(Material.IRON_AXE, "switch-names.timber", () -> {
            if (!plugin.off(p, Feature.TIMBER) && p.hasPermission(TimberFeature.PERMISSION)) plugin.timber().personalCommand(p, null);
        });
        if (plugin.on(Feature.GUIDE)) buttons.key(Material.WRITTEN_BOOK, "switch-names.guide", () -> {
            if (!plugin.off(p, Feature.GUIDE)) plugin.commandGuide(p, null);
        });
        // 1.61.0: admins reach the master tree page from the hub, not only by command or bone meal on a square
        MasterTrees masters = plugin.masters();
        if (masters != null && masters.usable(p)) buttons.key(Material.BONE_MEAL, "master.tab", () -> {
            MasterTrees current = plugin.masters();
            if (current != null && current.usable(p)) current.openMenu(p);
        });
        return buttons;
    }

    static void hub(CustomTreesPlugin plugin, Player p) { hubButtons(plugin, p).open(); }

    static void collectors(CustomTreesPlugin plugin, Player p, String search, int requested, Runnable back) {
        var feature = plugin.herbarium();
        if (!feature.usable(p)) return;
        var data = feature.data();
        var rows = search == null ? data.top(Integer.MAX_VALUE) : data.savedPlayers().stream()
                .filter(row -> row.name().toLowerCase(Locale.ROOT).contains(search.toLowerCase(Locale.ROOT))).toList();
        var buttons = new Buttons(plugin, p, search == null ? "herbarium.top-button" : "qol.search");
        int current = page(requested, rows.size());
        for (int i = current * PAGE_SIZE; i < Math.min(rows.size(), (current + 1) * PAGE_SIZE); i++) {
            var row = rows.get(i);
            String label = plugin.lang().plain(p, "herbarium.top-line", "place", i + 1, "player", row.name(),
                    "count", row.found(), "rank", feature.rankName(p, Herbarium.Rank.of(row.found())));
            buttons.add(Material.BOOK, label, () -> feature.open(p, row.id(), row.name()));
        }
        if (rows.isEmpty()) buttons.key(Material.PAPER, "herbarium.top-empty", null);
        buttons.pages(current, rows.size(), n -> collectors(plugin, p, search, n, back));
        buttons.key(Material.SPYGLASS, "qol.search", () -> {
            var title = plugin.lang().component(p, "qol.search");
            var input = DialogInput.text("name", plugin.lang().component(p, "qol.filter")).initial(search == null ? "" : search).build();
            var submit = new DialogButton(title, (viewer, response) -> {
                var value = response.getText("name");
                collectors(plugin, viewer, value == null ? "" : value.trim(), 0, back);
            });
            plugin.core().dialogs().open(plugin.owner(), p, new DialogRequest(title, List.of(), List.of(input), List.of(submit),
                    feature::usable, () -> collectors(plugin, p, search, current, back)));
        });
        buttons.key(Material.ARROW, "qol.back", back);
        buttons.open();
    }

    static void registry(CustomTreesPlugin plugin, Player p, String world, int requested) {
        var trees = plugin.masters();
        if (!trees.usable(p)) return;
        var all = trees.registry().all();
        var worlds = all.stream().map(e -> e.worldName).distinct().sorted().toList();
        var rows = all.stream().filter(e -> world == null || world.equals(e.worldName))
                .sorted(java.util.Comparator.comparing(e -> e.id)).toList();
        var buttons = new Buttons(plugin, p, "qol.registry");
        int current = page(requested, rows.size());
        var near = trees.nearby(p);
        for (int i = current * PAGE_SIZE; i < Math.min(rows.size(), (current + 1) * PAGE_SIZE); i++) {
            var e = rows.get(i);
            String line = plugin.lang().plain(p, "master.list-line", "id", e.id, "species", trees.speciesName(p, e.species),
                    "world", e.worldName, "x", e.cx, "y", e.y, "z", e.cz, "blocks", e.placed,
                    "status", plugin.lang().plain(p, "master.status." + e.status.name().toLowerCase(Locale.ROOT)));
            buttons.add(e == near ? Material.IRON_AXE : Material.OAK_LOG, line, e != near ? null : () -> trees.reviewRemoval(p, e));
        }
        if (rows.isEmpty()) buttons.key(Material.PAPER, "master.list-empty", null);
        buttons.pages(current, rows.size(), n -> registry(plugin, p, world, n));
        int next = world == null ? 0 : worlds.indexOf(world) + 1;
        buttons.add(Material.COMPASS, plugin.lang().plain(p, "qol.world", "world", world == null ? plugin.lang().plain(p, "command.all-worlds") : world),
                () -> registry(plugin, p, next < worlds.size() ? worlds.get(next) : null, 0));
        buttons.key(Material.ARROW, "qol.back", () -> trees.openMenu(p));
        buttons.open();
    }
}
