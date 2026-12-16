package at.esoren.customtrees;

import Vystorm.vystorm_core._uiMethods.autoGui.GuiCallbacks;
import Vystorm.vystorm_core.lang.Lang;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

/**
 * The chest version of the master tree menu (1.53.0), used when Core's panels cannot open (Spigot without screens, or
 * screens switched off). It carries the same choices as the panel: the 24 runes, rings and their style, veins, the
 * facing, the default rune, finding the square, the 25x25 planting pattern, the preview and "Grow" (click twice).
 */
final class MasterChest {
    static final int RINGS = 36, STYLE = 37, VEINS = 38, FACING = 39, DEFAULT = 40, FIND = 42, ARM = 43, SQUARE = 45, PREVIEW = 49, GROW = 53;
    private static final Map<UUID, Long> growArmed = new ConcurrentHashMap<>();

    private MasterChest() {}

    static void open(CustomTreesPlugin plugin, MasterTrees trees, Lang lang, Player player) {
        open(plugin, trees, lang, player, () -> plugin.commandHub(player));
    }

    static void open(CustomTreesPlugin plugin, MasterTrees trees, Lang lang, Player player, Runnable previous) {
        if (!trees.usable(player)) { lang.send(player, "command.no-permission"); return; }
        MasterPanel.Actions actions = MasterPanel.actions(plugin);
        Inventory inventory = plugin.core().gui().createInventory(plugin.owner(), null, player.getUniqueId(), 54, lang.text(player, "master.menu-title"), new GuiCallbacks() {
            @Override public void click(InventoryClickEvent event) {
                event.setCancelled(true);
                if (event.getClickedInventory() != plugin.core().compat().inventory().top(event.getView())) return;
                int slot = event.getRawSlot();
                boolean back = event.isRightClick();
                Inventory top = event.getInventory();
                CustomTreesPlugin.tasks(plugin).entity(player, () -> {
                    MasterTrees.Choices c = trees.choices(player);
                    if (slot == 46) { previous.run(); return; }
                    if (slot == 47) { trees.list(player); return; }
                    if (slot >= 0 && slot < MasterRunes.NAMES.size()) actions.toggleRune(player, MasterRunes.NAMES.get(slot));
                    else if (slot == RINGS) actions.rings(player, !c.effectiveRings(recipe(trees, player)));
                    else if (slot == STYLE) actions.ringStyle(player, cycle(MasterRunes.RingStyle.values(), c.ringStyle(), back).id());
                    else if (slot == VEINS) actions.veins(player, !c.veins());
                    else if (slot == FACING) actions.facing(player, cycle(MasterTrees.Facing.values(), c.facing(), back).id());
                    else if (slot == DEFAULT) actions.defaultRunes(player);
                    else if (slot == FIND) { var r = actions.find(player); if (!r.success()) player.sendMessage(String.valueOf(r.message())); }
                    else if (slot == ARM) { player.closeInventory(); actions.arm(player); return; }
                    else if (slot == GROW) {
                        Long armed = growArmed.get(player.getUniqueId());
                        if (armed == null || System.currentTimeMillis() - armed > 10_000) { growArmed.put(player.getUniqueId(), System.currentTimeMillis()); }
                        else {
                            growArmed.remove(player.getUniqueId());
                            player.closeInventory();
                            var r = actions.grow(player);
                            if (!r.success()) player.sendMessage(String.valueOf(r.message()));
                            return;
                        }
                    } else return;
                    fill(plugin, trees, lang, player, top);
                });
            }
        });
        fill(plugin, trees, lang, player, inventory);
        player.openInventory(inventory);
    }

    private static MasterRecipe recipe(MasterTrees trees, Player p) {
        MasterTrees.Formation f = trees.pending(p);
        return f == null ? null : f.recipe();
    }

    private static <E extends Enum<E>> E cycle(E[] values, E current, boolean back) {
        return values[Math.floorMod(current.ordinal() + (back ? -1 : 1), values.length)];
    }

    static void fill(CustomTreesPlugin plugin, MasterTrees trees, Lang lang, Player p, Inventory inv) {
        inv.clear();
        TreeMenus.tile(plugin, p, inv, 46, Material.ARROW, "qol.back");
        TreeMenus.tile(plugin, p, inv, 47, Material.BOOK, "qol.registry");
        MasterPanel.View v = MasterPanel.view(trees, p);
        var platform = plugin.core().compat().platform();
        for (int i = 0; i < MasterRunes.NAMES.size(); i++) {
            String rune = MasterRunes.NAMES.get(i);
            int at = v.runes().indexOf(rune);
            ItemStack item = HerbariumFeature.item(platform, at >= 0 ? Material.OCHRE_FROGLIGHT : Material.BLACK_TERRACOTTA,
                    lang.component(p, "master.rune." + rune + ".name"),
                    List.of(line(lang, p, "master.rune." + rune + ".meaning"), line(lang, p, at >= 0 ? "master.chest-rune-chosen" : "master.chest-rune-pick", "n", at + 1)), at >= 0);
            if (at >= 0) item.setAmount(at + 1);
            inv.setItem(i, item);
        }
        inv.setItem(RINGS, HerbariumFeature.item(platform, Material.LANTERN, lang.component(p, "master.menu-rings"),
                List.of(line(lang, p, v.rings() ? "master.state-on" : "master.state-off"), line(lang, p, "master.menu-rings-hint")), v.rings()));
        inv.setItem(STYLE, HerbariumFeature.item(platform, Material.BASALT, lang.component(p, "master.menu-ring-style"),
                List.of(line(lang, p, "master.ring-style." + v.ringStyle()), line(lang, p, "planting.choice-hint")), false));
        inv.setItem(VEINS, HerbariumFeature.item(platform, Material.GLOWSTONE_DUST, lang.component(p, "master.menu-veins"),
                List.of(line(lang, p, v.veins() ? "master.state-on" : "master.state-off"), line(lang, p, "master.menu-veins-hint")), v.veins()));
        inv.setItem(FACING, HerbariumFeature.item(platform, Material.COMPASS, lang.component(p, "master.menu-facing"),
                List.of(line(lang, p, "master.facing." + v.facing()), line(lang, p, "planting.choice-hint")), false));
        inv.setItem(DEFAULT, HerbariumFeature.item(platform, Material.BOOK, lang.component(p, "master.menu-default-rune", "rune",
                v.defaultRune() == null ? "-" : lang.plain(p, "master.rune." + v.defaultRune() + ".name")), List.of(), false));
        inv.setItem(FIND, HerbariumFeature.item(platform, Material.SPYGLASS, lang.component(p, "master.menu-find"), List.of(line(lang, p, "master.menu-find-hint")), false));
        inv.setItem(ARM, HerbariumFeature.item(platform, Material.OAK_SAPLING, lang.component(p, "master.menu-arm"), List.of(line(lang, p, "master.menu-arm-hint")), false));
        inv.setItem(SQUARE, HerbariumFeature.item(platform, Material.FILLED_MAP, v.species() == null ? lang.component(p, "master.menu-no-square")
                : lang.component(p, "master.menu-square", "species", v.species(), "where", v.where()), List.of(), v.species() != null));
        inv.setItem(PREVIEW, HerbariumFeature.item(platform, Material.PAPER, Component.text(v.preview()).decoration(TextDecoration.ITALIC, false), List.of(), false));
        Long armed = growArmed.get(p.getUniqueId());
        boolean confirm = armed != null && System.currentTimeMillis() - armed <= 10_000;
        List<Component> growLore = new ArrayList<>(List.of(line(lang, p, "master.grow-confirm")));
        growLore.add(line(lang, p, confirm ? "master.chest-grow-again" : "master.chest-grow-twice"));
        inv.setItem(GROW, HerbariumFeature.item(platform, Material.BONE_MEAL, lang.component(p, v.busy() ? "master.menu-busy" : "master.menu-grow"), growLore, confirm));
    }

    private static Component line(Lang lang, Player p, String key, Object... args) {
        return lang.component(p, key, args).decoration(TextDecoration.ITALIC, false);
    }
}
