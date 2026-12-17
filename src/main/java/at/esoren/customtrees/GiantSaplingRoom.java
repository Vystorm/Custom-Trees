package at.esoren.customtrees;


import java.util.Map;
import org.bukkit.GameMode;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/** Room and price of a sapling growth: whether the tree fits (clearance, protected blocks), preparing the site, taking the catalyst and giving it back when the growth fails. Runs on the sapling's region (Folia). */
final class GiantSaplingRoom {
    private final GiantSaplingListener listener;

    GiantSaplingRoom(GiantSaplingListener listener) { this.listener = listener; }

    boolean canFit(GiantSaplingListener.SaplingPlan plan) {
        World world = plan.world();
        int maximumHeight = plan.width() == 2 ? plan.species().maxHeight + 10 : plan.species().maxHeight;
        maximumHeight += listener.plugin.core().structureGenerator().heightBonus(plan.species(), plan.width());
        int top = plan.y() + maximumHeight;
        if (top >= world.getMaxHeight()) {
            return false;
        }
        for (int dx = 0; dx < plan.width(); dx++) {
            for (int dz = 0; dz < plan.width(); dz++) {
                for (int y = plan.y() + 1; y <= top; y++) {
                    if (!GiantSaplingListener.isClearanceReplaceable(
                            world.getBlockAt(plan.x() + dx, y, plan.z() + dz).getType(), plan.species())) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    boolean canFit(GiantSaplingListener.GiantGrid grid, TreeSettings settings) {
        World world = grid.world();
        int top = grid.y() + settings.giantMaxHeight() + listener.plugin.core().structureGenerator().heightBonus(grid.species(), 3);
        if (top >= world.getMaxHeight()) {
            return false;
        }
        for (int dx = 0; dx < 3; dx++) {
            for (int dz = 0; dz < 3; dz++) {
                for (int y = grid.y() + 1; y <= top; y++) {
                    if (!GiantSaplingListener.isClearanceReplaceable(
                            world.getBlockAt(grid.x() + dx, y, grid.z() + dz).getType(), grid.species())) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    boolean canFit(GiantSaplingListener.ColossalGrid grid, TreeSettings settings) {
        World world = grid.world();
        int top = grid.y() + settings.colossalMaxHeight()
                + listener.plugin.core().structureGenerator().heightBonus(grid.species(), 5);
        if (top >= world.getMaxHeight()) {
            return false;
        }
        for (int dx = 0; dx < 5; dx++) {
            for (int dz = 0; dz < 5; dz++) {
                for (int y = grid.y() + 1; y <= top; y++) {
                    if (!GiantSaplingListener.isClearanceReplaceable(
                            world.getBlockAt(grid.x() + dx, y, grid.z() + dz).getType(),
                            grid.species())) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    /**
     * Takes the catalyst (and XP for glowstone) and returns what to give back
     * if the growth is aborted later, or null when the player cannot pay.
     */
    GiantSaplingListener.Refund prepareGrowth(PlayerInteractEvent event, Player player,
            GiantSaplingListener.GrowthMethod method, TreeSettings settings, int amount) {
        GiantSaplingListener.cancelCatalyst(event);
        ItemStack held = event.getHand() == EquipmentSlot.OFF_HAND
                ? player.getInventory().getItemInOffHand() : player.getInventory().getItemInMainHand();
        if (player.getGameMode() != GameMode.CREATIVE
                && (held == null || held.getAmount() < amount || GiantSaplingListener.GrowthMethod.from(held.getType()) != method)) {
            if (method == GiantSaplingListener.GrowthMethod.COAL) listener.plugin.message(player, "growth.coal-missing", "coal", amount);
            return null;
        }
        int experience = 0;
        if (player.getGameMode() != GameMode.CREATIVE && method == GiantSaplingListener.GrowthMethod.GLOWSTONE) {
            if (!listener.plugin.core().player().withdrawExperience(player, settings.glowstoneXpCost())) {
                listener.plugin.actionBar(player, "growth.glowstone-missing-xp", "xp", settings.glowstoneXpCost());
                return null;
            }
            experience = settings.glowstoneXpCost();
            listener.plugin.actionBar(player, "growth.glowstone-xp-used", "xp", settings.glowstoneXpCost());
        }
        ItemStack consumed = consumeCatalyst(player, event.getHand(), amount);
        if (method == GiantSaplingListener.GrowthMethod.COAL && amount > 1 && consumed != null) listener.plugin.message(player, "growth.coal-cost-confirm", "coal", amount);
        return new GiantSaplingListener.Refund(player, consumed, experience, amount);
    }

    /** Removes the quoted number of catalysts from the hand; returns a snapshot of the stack before use, or null. */
    ItemStack consumeCatalyst(Player player, EquipmentSlot hand, int amount) {
        if (player.getGameMode() == GameMode.CREATIVE || hand == null) {
            return null;
        }
        boolean mainHand = hand == EquipmentSlot.HAND;
        if (!mainHand && hand != EquipmentSlot.OFF_HAND) {
            return null;
        }
        ItemStack item = mainHand
                ? player.getInventory().getItemInMainHand()
                : player.getInventory().getItemInOffHand();
        if (item == null || item.getAmount() <= 0) {
            return null;
        }
        ItemStack beforeUse = item.clone();
        int slot = mainHand ? player.getInventory().getHeldItemSlot() : 40;
        item.setAmount(Math.max(0, beforeUse.getAmount() - amount));
        // CustomTrees cancelled the native use and consumed this catalyst itself.
        listener.plugin.core().inventoryEvents().observeUse(player, slot, beforeUse, () -> true);
        return beforeUse;
    }

    /** Gives back catalyst and XP of an aborted growth. */
    void refund(GiantSaplingListener.Refund refund) { refund(refund, false); }

    void refund(GiantSaplingListener.Refund refund, boolean denied) {
        Player player = refund.player();
        if (player == null || (refund.item() == null && refund.experience() <= 0) || !player.isOnline()) {
            return;
        }
        if (refund.item() != null) {
            ItemStack single = refund.item().clone();
            if (single != null) {
                single.setAmount(refund.amount());
                Map<Integer, ItemStack> leftover = player.getInventory().addItem(single);
                if (leftover != null) {
                    for (ItemStack rest : leftover.values()) {
                        player.getWorld().dropItemNaturally(player.getLocation(), rest);
                    }
                }
            }
        }
        if (refund.experience() > 0) {
            listener.plugin.core().player().depositExperience(player, refund.experience());
        }
        listener.plugin.actionBar(player, denied ? "growth.denied-refund" : "growth.refunded",
                "amount", refund.item() == null ? 0 : refund.amount(), "xp", refund.experience());
    }

    void rejectNoRoom(PlayerInteractEvent event, Player player) {
        GiantSaplingListener.cancelCatalyst(event);
        listener.plugin.actionBar(player, "growth.no-room");
        listener.plugin.tutorialHint(player);
    }}
