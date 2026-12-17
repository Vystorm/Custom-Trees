package at.esoren.customtrees;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.CoreApi;
import Vystorm.vystorm_core._parsersDebuggerEtc.debugger.DebugMessagesInterface;
import Vystorm.vystorm_core.commands.Arg;
import Vystorm.vystorm_core.commands.CommandSpec;
import Vystorm.vystorm_core.lang.Lang;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.logging.Level;
import java.util.Locale;
import Vystorm.vystorm_core._uiMethods.menu.MenuCategory;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.World;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;

/** The {@code /customtrees} command tree for Vystorm Core. Built on the server thread; handlers run where Core calls them. */
final class CustomTreesCommands {
    private CustomTreesCommands() {}

    // ---- command --------------------------------------------------------------------------------------------------

    /**
     * {@code /customtrees} as a Vystorm Core command tree (Core 0.45.0): names, aliases, usage and help come from
     * {@code commands.customtrees.*} in the language files ({@code /baumgarten setzling}, {@code /自定义树木 种植});
     * English always works. Without arguments it opens the tree guide like {@code guide}. {@code p} may be a mock or
     * {@code null} in tests that only look at names and help.
     */
    /**
     * Lists a subcommand in help and tab completion only while its switch (and trees.enabled) is on, asked at every
     * completion so a switch applies at once; while off it still answers the off message.
     */
    static CommandSpec.Builder gate(CommandSpec.Builder sub, CustomTreesPlugin p, Feature feature) {
        return p == null ? sub : sub.visibleWhen(() -> CustomTreesPlugin.enabled(p, feature));
    }

    static CommandSpec commandSpec(CustomTreesPlugin p) {
        return CommandSpec.command("customtrees").aliases("vtrees")
                .executes(ctx -> { if (ctx.sender() instanceof Player player) p.commandHub(player); else p.commandGuide(ctx.sender(), null); })
                .sub("guide", s -> gate(s, p, Feature.GUIDE).aliases("web")
                        .arg(Arg.word("page").optional().suggests((ctx, prefix) -> {
                            List<String> pages = new ArrayList<>();
                            for (String page : CustomTreesPlugin.GUIDE_PAGES)
                                if (!page.equals("admin") || ctx.sender().hasPermission(TreeSettingsEditor.PERMISSION)) pages.add(ctx.valueName(page));
                            return pages;
                        }))
                        .executes(ctx -> {
                            String input = ctx.get("page");
                            String page = input == null ? null : ctx.keyword(input, CustomTreesPlugin.GUIDE_PAGES.toArray(String[]::new));
                            if (!p.off(ctx.sender(), Feature.GUIDE)) p.commandGuide(ctx.sender(), page != null ? page : input);
                        }))
                .sub("sapling", s -> gate(s, p, Feature.CROWN_CHOICE).permission("customtrees.grow").playerOnly()
                        .arg(Arg.word("form").optional().suggests((ctx, prefix) -> {
                            List<String> forms = new ArrayList<>();
                            forms.add("inspect");
                            for (var form : GrowthSapling.CrownForm.values()) forms.add(form.name().toLowerCase(Locale.ROOT));
                            return forms;
                        }))
                        .arg(Arg.word("size").optional().suggests((ctx, prefix) -> {
                            List<String> sizes = new ArrayList<>();
                            for (var size : GrowthSapling.GrowthClass.values()) sizes.add(size.name().toLowerCase(Locale.ROOT));
                            return sizes;
                        }))
                        .executes(ctx -> { if (!p.off(ctx.player(), Feature.CROWN_CHOICE)) p.commandSapling(ctx.player(), ctx.get("form"), ctx.get("size")); }))
                .sub("breed", s -> gate(s, p, Feature.BREEDING).permission("customtrees.breed").playerOnly().executes(ctx -> new SaplingBreeding(p).breed(ctx.player())))
                .sub("prune", s -> gate(s, p, Feature.GARDEN).permission("customtrees.garden").playerOnly().executes(ctx -> { if (!p.off(ctx.player(), Feature.GARDEN)) p.commandPrune(ctx.player()); }))
                .sub("plant", s -> gate(s, p, Feature.PLANTING).permission("customtrees.plant")
                        .arg(Arg.word("size").optional().suggests((ctx, prefix) -> {
                            List<String> sizes = new ArrayList<>();
                            if (ctx.sender() instanceof Player player && p.planting() != null) sizes.addAll(p.planting().sizeNames(player));
                            sizes.add("repeat");
                            sizes.add("retry");
                            sizes.add(ctx.valueName("off"));
                            sizes.add(ctx.valueName("status"));
                            return sizes;
                        }))
                        .executes(ctx -> {
                            String size = ctx.get("size");
                            String keyword = size == null ? null : ctx.keyword(size, "off", "status");
                            if (!p.off(ctx.sender(), Feature.PLANTING)) p.commandPlant(ctx.sender(), keyword == null ? size : keyword);
                        }))
                .sub("herbarium", s -> gate(s, p, Feature.HERBARIUM).permission("customtrees.herbarium")
                        .arg(Arg.word("player").optional().suggests((ctx, prefix) -> {
                            List<String> options = new ArrayList<>(List.of(ctx.valueName("top")));
                            if (Bukkit.getServer() != null) for (Player online : Bukkit.getOnlinePlayers()) options.add(online.getName());
                            if (p.herbarium() != null) for (var row : p.herbarium().data().savedPlayers())
                                if (!options.contains(row.name())) options.add(row.name());
                            return options;
                        }))
                        .executes(ctx -> {
                            String target = ctx.get("player");
                            if (!p.off(ctx.sender(), Feature.HERBARIUM)) p.commandHerbarium(ctx.sender(), target != null && ctx.keyword(target, "top") != null ? "top" : target);
                        }))
                .sub("next", s -> gate(s, p, Feature.HERBARIUM).permission("customtrees.herbarium").playerOnly()
                        .arg(Arg.word("plant").optional().suggests((ctx, prefix) ->
                                java.util.Arrays.stream(Herbarium.Plant.available()).map(Herbarium.Plant::id).toList()))
                        .executes(ctx -> { if (!p.off(ctx.player(), Feature.HERBARIUM)) p.commandNext(ctx.player(), ctx.get("plant")); }))
                .sub("timber", s -> gate(s, p, Feature.TIMBER).permission(TimberFeature.PERMISSION).playerOnly()
                        .arg(Arg.word("choice").optional().suggests((ctx, prefix) -> TimberFeature.PERSONAL_WORDS))
                        .executes(ctx -> { if (!p.off(ctx.player(), Feature.TIMBER) && p.timber() != null) p.timber().personalCommand(ctx.player(), ctx.get("choice")); }))
                .sub("master", s -> s.permission(MasterTrees.PERMISSION).visibleWhen(() -> p == null || p.masters() == null || p.masters().settings().enabled())
                        .arg(Arg.word("action").optional().suggests((ctx, prefix) -> List.of(ctx.valueName("remove"), ctx.valueName("list"))))
                        .arg(Arg.word("confirm").optional().suggests((ctx, prefix) -> ctx.keyword(ctx.get("action"), "remove") != null ? List.of(ctx.valueName("confirm")) : List.of()))
                        .executes(ctx -> {
                            String action = ctx.get("action"), confirm = ctx.get("confirm");
                            String word = action == null ? null : ctx.keyword(action, "remove", "list");
                            if (confirm != null && (!"remove".equals(word) || ctx.keyword(confirm, "confirm") == null)) {
                                p.lang().send(ctx.sender(), "master.usage");
                                return;
                            }
                            p.commandMaster(ctx.sender(), action == null ? "" : word == null ? "?" : word, confirm != null && ctx.keyword(confirm, "confirm") != null);
                        }))
                .sub("status", s -> s.permission(TreeSettingsEditor.PERMISSION)
                        .arg(Arg.word("view").optional().suggests((ctx, prefix) -> List.of("details")))
                        .executes(ctx -> {
                            // console and RCON keep the full status lines (released output, scripts and monitoring read them)
                            if ("details".equalsIgnoreCase(ctx.get("view")) || !(ctx.sender() instanceof org.bukkit.entity.Player))
                                p.commandDiagnostics(ctx.sender());
                            else p.commandStatus(ctx.sender());
                        }))
                .sub("reload", s -> s.permission(TreeSettingsEditor.PERMISSION).executes(ctx -> p.commandReload(ctx.sender())))
                .sub("repair", s -> s.permission(TreeSettingsEditor.PERMISSION)
                        .arg(Arg.word("scope").optional().suggests((ctx, prefix) -> List.of("64", "128", ctx.valueName("loaded"))))
                        .arg(Arg.word("apply").optional().suggests((ctx, prefix) -> List.of(ctx.valueName("apply"))))
                        .executes(ctx -> {
                            String scope = ctx.get("scope"), apply = ctx.get("apply");
                            if (scope != null && ctx.keyword(scope, "apply") != null) { apply = scope; scope = null; }
                            if (scope != null && ctx.keyword(scope, "loaded") != null) scope = "loaded";
                            boolean applying = apply != null && ctx.keyword(apply, "apply") != null;
                            if (apply != null && !applying) { p.lang().send(ctx.sender(), "repair.usage"); return; }
                            p.repair.command(ctx.sender(), scope, applying);
                        }))
                .build();
    }
}
