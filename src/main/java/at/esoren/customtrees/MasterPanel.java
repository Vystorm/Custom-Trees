package at.esoren.customtrees;

import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.PanelAction;
import Vystorm.vystorm_core.panel.PanelContext;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/**
 * The master tree part of the planting menu (1.53.0), only for players with {@code customtrees.master}: the square and
 * its species, a picker of the 24 runes (species default preselected, up to four, one per trunk face), rings on/off and
 * their style, veins on/off, the facing, a preview line and "Grow". Everything is chosen before the tree grows and is
 * fixed afterwards. The same page opens on its own when an admin right-clicks a square with bone meal.
 */
final class MasterPanel {
    static final String NAME = "master";

    /** What the page shows; {@code species} null while no square is chosen. */
    record View(String species, String where, List<String> runes, String defaultRune, boolean rings, String ringStyle,
                boolean veins, String facing, String preview, boolean busy) {}

    interface Actions {
        Result toggleRune(Player player, String rune);
        Result defaultRunes(Player player);
        Result rings(Player player, boolean on);
        Result ringStyle(Player player, String style);
        Result veins(Player player, boolean on);
        Result facing(Player player, String facing);
        Result find(Player player);
        Result arm(Player player);
        Result grow(Player player);
        void list(Player player);
    }

    private MasterPanel() {}

    static View view(MasterTrees trees, Player player) {
        MasterTrees.Formation f = trees.pending(player);
        MasterTrees.Choices c = trees.choices(player);
        MasterRecipe r = f == null ? null : f.recipe();
        return new View(f == null ? null : trees.speciesName(player, r.key()), f == null ? null : f.cx() + " " + f.origin().y() + " " + f.cz(),
                c.effectiveRunes(r), r == null ? null : r.rune(), c.effectiveRings(r), c.ringStyle().id(), c.veins(), c.facing().id(),
                trees.preview(player, f, c), trees.busy());
    }

    static Panel page(PanelContext ctx, View v, Actions a) {
        return Panel.page(ctx.text("master.menu-title")).subtitle(ctx.text("master.menu-description"))
                .icon(Ui.item(Material.OAK_SAPLING)).size(Panel.Size.LARGE).children(tab(ctx, v, a));
    }

    static Ui.Box tab(PanelContext ctx, View v, Actions a) {
        Ui.Box box = Ui.col().gap(8);
        box.child(Ui.text(v.species() == null ? ctx.text("master.menu-no-square") : ctx.text("master.menu-square", "species", v.species(), "where", v.where())).id("master-square"));
        box.child(Ui.row().gap(8)
                .child(Ui.button("master-find").label(ctx.text("master.menu-find")).icon(Ui.item(Material.SPYGLASS)).tooltip(ctx.text("master.menu-find-hint"))
                        .onClick(x -> refreshed(x, a.find(x.player()))))
                .child(Ui.button("master-arm").label(ctx.text("master.menu-arm")).icon(Ui.item(Material.OAK_SAPLING)).tooltip(ctx.text("master.menu-arm-hint"))
                        .onClick(x -> a.arm(x.player()))));
        Ui.Section runes = Ui.section(ctx.text("master.menu-runes"));
        List<String> names = new ArrayList<>();
        for (String r : v.runes()) names.add(ctx.text("master.rune." + r + ".name"));
        runes.child(Ui.text(ctx.text("master.menu-runes-chosen", "runes", String.join(", ", names))).id("master-chosen"));
        Ui.Grid grid = Ui.grid(6).gap(4).id("master-runes");
        for (String rune : MasterRunes.NAMES) {
            int at = v.runes().indexOf(rune);
            String label = (at >= 0 ? (at + 1) + ". " : "") + ctx.text("master.rune." + rune + ".name");
            Ui.Button b = Ui.button("rune-" + rune).label(label).tooltip(ctx.text("master.rune." + rune + ".meaning"))
                    .onClick(x -> refreshed(x, a.toggleRune(x.player(), rune)));
            grid.child(at >= 0 ? b.primary() : b.ghost());
        }
        runes.child(grid);
        runes.child(Ui.button("rune-default").label(ctx.text("master.menu-default-rune", "rune", v.defaultRune() == null ? "-" : ctx.text("master.rune." + v.defaultRune() + ".name")))
                .icon(Ui.item(Material.BOOK)).ghost().onClick(x -> refreshed(x, a.defaultRunes(x.player()))));
        box.child(runes);
        Ui.Section look = Ui.section(ctx.text("master.menu-look"));
        look.child(Ui.toggle("master-rings", ctx.text("master.menu-rings")).description(ctx.text("master.menu-rings-hint")).value(v.rings())
                .onChange((x, on) -> refreshed(x, a.rings(x.player(), on))));
        Ui.Select style = Ui.select("master-ring-style", ctx.text("master.menu-ring-style")).value(v.ringStyle());
        for (MasterRunes.RingStyle s : MasterRunes.RingStyle.values()) style.option(s.id(), ctx.text("master.ring-style." + s.id()));
        look.child(style.onChange((x, value) -> refreshed(x, a.ringStyle(x.player(), value))));
        look.child(Ui.toggle("master-veins", ctx.text("master.menu-veins")).description(ctx.text("master.menu-veins-hint")).value(v.veins())
                .onChange((x, on) -> refreshed(x, a.veins(x.player(), on))));
        Ui.Select facing = Ui.select("master-facing", ctx.text("master.menu-facing")).value(v.facing());
        for (MasterTrees.Facing f : MasterTrees.Facing.values()) facing.option(f.id(), ctx.text("master.facing." + f.id()));
        look.child(facing.onChange((x, value) -> refreshed(x, a.facing(x.player(), value))));
        box.child(look);
        box.child(Ui.text(v.preview()).id("master-preview"));
        Ui.Button grow = Ui.button("master-grow").label(ctx.text(v.busy() ? "master.menu-busy" : "master.menu-grow")).icon(Ui.item(Material.BONE_MEAL))
                .primary().confirm(ctx.text("master.grow-confirm-title"), ctx.text("master.grow-confirm"))
                .onClick(x -> { Result r = a.grow(x.player()); if (r.success()) x.closeAndThen(p -> { }); return r; });
        if (v.species() == null || v.busy()) grow.disabled(true);
        box.child(grow);
        // 1.61.0: same tile style as the other secondary buttons (icon, ghost)
        box.child(Ui.button("registry").label(ctx.text("qol.registry")).icon(Ui.item(Material.OAK_LOG)).ghost().onClick(x -> {
            x.closeAndThen(a::list);
            return Result.ok();
        }));
        return box;
    }

    private static Result refreshed(PanelAction a, Result result) {
        if (result.success()) a.refresh();
        return result;
    }

    /** The menu's actions on the real feature (all checked again: switch, permission, choices). */
    static Actions actions(CustomTreesPlugin plugin) {
        return new Actions() {
            MasterTrees t() { return plugin.masters(); }
            Result check(Player p) {
                if (t() == null || !plugin.isEnabled() || !t().usable(p)) return Result.error(plugin.lang().plain(p, "command.no-permission"));
                return null;
            }
            Result change(Player p, java.util.function.UnaryOperator<MasterTrees.Choices> f) {
                Result no = check(p); if (no != null) return no;
                t().choices(p, f.apply(t().choices(p)));
                return Result.ok();
            }
            MasterRecipe recipe(Player p) { MasterTrees.Formation f = t().pending(p); return f == null ? null : f.recipe(); }
            public Result toggleRune(Player p, String rune) {
                if (MasterRunes.index(rune) < 0) return Result.error(rune);
                return change(p, c -> c.toggle(rune, recipe(p)));
            }
            public Result defaultRunes(Player p) { return change(p, c -> c.withRunes(null).withRings(null)); }
            public Result rings(Player p, boolean on) { return change(p, c -> c.withRings(on)); }
            public Result ringStyle(Player p, String style) {
                MasterRunes.RingStyle s = MasterRunes.RingStyle.of(style);
                return s == null ? Result.error(style) : change(p, c -> c.withStyle(s));
            }
            public Result veins(Player p, boolean on) { return change(p, c -> c.withVeins(on)); }
            public Result facing(Player p, String facing) {
                MasterTrees.Facing f = MasterTrees.Facing.of(facing);
                return f == null ? Result.error(facing) : change(p, c -> c.withFacing(f));
            }
            public Result find(Player p) {
                Result no = check(p); if (no != null) return no;
                MasterTrees.Formation f = t().findNear(p);
                if (f == null) return Result.error(plugin.lang().plain(p, "master.no-square"));
                t().setPending(p, f);
                return Result.ok();
            }
            public Result arm(Player p) {
                Result no = check(p); if (no != null) return no;
                plugin.planting().arm(p, new PlantingStencil.Pattern(MasterTrees.SIZE, false));
                return Result.ok();
            }
            public void list(Player p) { t().list(p); }
            public Result grow(Player p) {
                Result no = check(p); if (no != null) return no;
                String refusal = t().grow(p);
                return refusal == null ? Result.ok() : Result.error(refusal);
            }
        };
    }
}
