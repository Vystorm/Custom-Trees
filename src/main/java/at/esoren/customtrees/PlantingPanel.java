package at.esoren.customtrees;

import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.PanelAction;
import Vystorm.vystorm_core.panel.PanelContext;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import java.util.List;
import java.util.Locale;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/** Arming a formation only changes the helper selection; planting keeps its existing protection checks. */
final class PlantingPanel {
    static final String NAME = "planting";

    /**
     * {@code sapling} is the player's form and size for "Make sapling", null while that button is hidden (switch or
     * permission of {@code /customtrees sapling}); {@code breed} shows "Breed saplings"; {@code listLayout} draws the
     * sapling rows as a settings list (Core 0.66.0+, capability {@code panel-list-layout}).
     */
    record Overview(List<PlantingStencil.Pattern> patterns, PlantingStencil.Pattern active, boolean herbarium,
                    PlantingHelper.SaplingChoice sapling, boolean breed, boolean listLayout, MasterPanel.View master) {
        Overview(List<PlantingStencil.Pattern> patterns, PlantingStencil.Pattern active, boolean herbarium,
                 PlantingHelper.SaplingChoice sapling, boolean breed, boolean listLayout) {
            this(patterns, active, herbarium, sapling, breed, listLayout, null);
        }
        Overview(List<PlantingStencil.Pattern> patterns, PlantingStencil.Pattern active, boolean herbarium) {
            this(patterns, active, herbarium, null, false, false);
        }
    }

    interface Actions {
        Result arm(Player player, PlantingStencil.Pattern pattern);
        Result disarm(Player player);
        Result check(Player player);
        void herbarium(Player player);
        /** Remembers the crown form for "Make sapling". */
        Result chooseForm(Player player, GrowthSapling.CrownForm form);
        /** Remembers the growth size for "Make sapling". */
        Result chooseSize(Player player, GrowthSapling.GrowthClass size);
        /** Runs {@code /customtrees sapling <form> <size>} with the remembered choice on the held sapling. */
        Result makeSapling(Player player);
        /** Runs {@code /customtrees breed} on the saplings in both hands. */
        SaplingBreeding.Parents parents(Player player);
        String description(Player player, SaplingBreeding.Parents parents);
        Result breed(Player player, SaplingBreeding.Parents parents);
        String status(Player player);
        int hedgeLength(Player player);
        Result hedgeLength(Player player, int length);
    }

    private final PlantingHelper helper;
    private final HerbariumFeature herbarium;
    private final Actions actions;
    private final MasterTrees masters;
    private final MasterPanel.Actions masterActions;

    PlantingPanel(PlantingHelper helper, HerbariumFeature herbarium, Actions actions) { this(helper, herbarium, actions, null, null); }

    PlantingPanel(PlantingHelper helper, HerbariumFeature herbarium, Actions actions, MasterTrees masters, MasterPanel.Actions masterActions) {
        this.helper = helper;
        this.herbarium = herbarium;
        this.actions = actions;
        this.masters = masters;
        this.masterActions = masterActions;
    }

    Panel render(PanelContext ctx) {
        Player player = ctx.player();
        return panel(ctx, overview(player), actions, masterActions);
    }

    Panel saplings(PanelContext ctx) {
        return Panel.page(ctx.text("planting.sapling-tab")).child(saplingTab(ctx, overview(ctx.player()), actions));
    }

    private Overview overview(Player player) {
        return new Overview(helper.menuPatterns(), helper.activePattern(player), herbarium.usable(player),
                helper.saplingUsable(player) ? helper.saplingChoice(player) : null, helper.breedUsable(player),
                Vystorm.vystorm_core.CoreApi.has("panel-list-layout"), masters != null && masters.usable(player) ? MasterPanel.view(masters, player) : null);
    }

    /** Tab "Sapling": crown form and growth size for the held sapling, the make button and the breed button. */
    static Ui.Box saplingTab(PanelContext ctx, Overview o, Actions actions) {
        Ui.Section rows = Ui.section(ctx.text("planting.sapling-title"));
        if (o.listLayout()) rows.list();
        PlantingHelper.SaplingChoice choice = o.sapling();
        if (choice != null) {
            Ui.Select form = Ui.select("sapling-form", ctx.text("planting.sapling-form")).value(choice.formWord());
            for (var value : GrowthSapling.CrownForm.values()) {
                String word = value.name().toLowerCase(Locale.ROOT);
                form.option(word, ctx.text("growth-sapling.crown." + word));
            }
            Ui.Select size = Ui.select("sapling-size", ctx.text("planting.sapling-size")).value(choice.sizeWord());
            for (var value : GrowthSapling.GrowthClass.values()) {
                String word = value.name().toLowerCase(Locale.ROOT);
                size.option(word, ctx.text("growth-sapling.class." + word));
            }
            rows.child(form.onChange((a, value) -> refreshed(a, actions.chooseForm(a.player(), GrowthSapling.CrownForm.parseCommand(value)))))
                .child(size.onChange((a, value) -> refreshed(a, actions.chooseSize(a.player(), GrowthSapling.GrowthClass.valueOf(value.toUpperCase(Locale.ROOT))))))
                // 1.61.0: no tooltip, the same how-to line stands above the rows
                .child(Ui.button("sapling-make").label(ctx.text("planting.sapling-make"))
                        .icon(Ui.item(Material.OAK_SAPLING)).primary().onClick(a -> actions.makeSapling(a.player())));
        }
        if (o.breed()) {
            var parents = actions.parents(ctx.player());
            Ui.Button breed = Ui.button("breed").label(ctx.text("planting.breed"))
                .icon(Ui.item(Material.FLOWERING_AZALEA)).confirm(ctx.text("planting.breed"), actions.description(ctx.player(), parents))
                .onClick(a -> actions.breed(a.player(), parents));
            // the how-to line above already explains breeding when there is no sapling profile part
            rows.child(choice != null ? breed.tooltip(ctx.text("planting.breed-how")) : breed);
        }
        return Ui.col().gap(8).child(Ui.text(ctx.text(choice != null ? "planting.sapling-how" : "planting.breed-how"))).child(rows);
    }

    private static Result refreshed(PanelAction a, Result result) {
        if (result.success()) a.refresh();
        return result;
    }

    static Panel panel(PanelContext ctx, Overview o, Actions actions) { return panel(ctx, o, actions, null); }

    /** {@code master} (1.53.0) adds the master tree tab, only when the overview carries a master view (admins). */
    static Panel panel(PanelContext ctx, Overview o, Actions actions, MasterPanel.Actions master) {
        Ui.Tabs tabs = Ui.tabs("formations");
        for (boolean hedge : new boolean[]{false, true}) {
            String group = hedge ? "hedges" : "squares";
            List<PlantingStencil.Pattern> patterns = o.patterns().stream().filter(pattern -> pattern.hedge() == hedge).toList();
            if (patterns.isEmpty()) continue;
            Ui.Box choices = Ui.col().gap(8);
            choices.child(Ui.text(ctx.text(hedge ? "planting.hedge-how" : "planting.how")));
            if (hedge && patterns.size() > 1) {
                int selected = actions.hedgeLength(ctx.player());
                var selector = Ui.select("hedge-length", ctx.text("planting.hedge-length")).value(String.valueOf(selected));
                for (var length : patterns) selector.option(String.valueOf(length.size()), String.valueOf(length.size()));
                choices.child(selector.onChange((a, value) -> refreshed(a, actions.hedgeLength(a.player(), Integer.parseInt(value)))));
                patterns = List.of(new PlantingStencil.Pattern(selected, true));
            }
            for (var pattern : patterns) {
                String id = key(pattern);
                Ui.Box choice = Ui.row().gap(8).id("choice-" + id);
                choice.child(Ui.button("arm-" + id).label(ctx.text(pattern.key("size"), "size", pattern.size()))
                        .icon(Ui.item(hedge ? Material.OAK_LEAVES : PlantingHelper.icon(pattern.size()))).primary()
                        .onClick(a -> {
                            Result result = actions.arm(a.player(), pattern);
                            if (result.success()) a.refresh();
                            return result;
                        }));
                Ui.Box description = Ui.col().child(Ui.text(ctx.text("planting.size-count", "count",
                        hedge ? pattern.size() : pattern.size() * pattern.size())));
                if (!hedge) description.child(Ui.text(ctx.text("planting.size-grows", "result", ctx.text("planting.result." + id))));
                if (pattern.equals(o.active())) description.child(Ui.badge(ctx.text("panel.active")).id("active-" + id).color("accent"));
                choices.child(choice.child(description));
            }
            tabs.tab(group, ctx.text("panel." + group), choices);
        }
        if (o.sapling() != null || o.breed()) tabs.tab("sapling", ctx.text("planting.sapling-tab"), saplingTab(ctx, o, actions));
        if (o.master() != null && master != null) tabs.tab("master", ctx.text("master.tab"), MasterPanel.tab(ctx, o.master(), master));
        if (o.active() != null && o.patterns().contains(o.active())) tabs.select(o.active().hedge() ? "hedges" : "squares");
        // 1.61.0: no subtitle (the tabs and their how-to lines say it); "Switch off" only clickable while a pattern is active
        Panel panel = Panel.page(ctx.text("planting.title"))
                .icon(Ui.item(Material.DARK_OAK_SAPLING)).size(Panel.Size.MEDIUM)
                .children(Ui.text(o.active() == null ? ctx.text("planting.status-none") : actions.status(ctx.player())).id("selection"), tabs)
                .footer(Ui.button("off").label(ctx.text("planting.off")).icon(Ui.item(Material.BARRIER)).ghost()
                        .disabled(o.active() == null).onClick(a -> {
                    Result result = actions.disarm(a.player());
                    if (result.success()) a.refresh();
                    return result;
                }));
        if (o.herbarium()) panel.footer(Ui.button("herbarium").label(ctx.text("herbarium.menu-title"))
                .icon(Ui.item(Material.BOOK)).ghost().onClick(a -> {
                    Result check = actions.check(a.player());
                    if (check.success()) a.closeAndThen(actions::herbarium);
                    return check;
                }));
        return panel;
    }

    static String key(PlantingStencil.Pattern pattern) {
        return pattern.hedge() ? "hedge" + pattern.size() : pattern.size() + "x" + pattern.size();
    }
}
