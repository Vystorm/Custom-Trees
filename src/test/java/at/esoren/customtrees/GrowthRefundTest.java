package at.esoren.customtrees;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructurePos;
import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.TreeSpecies;
import Vystorm.vystorm_core.schedule.TaskGroup;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.TreeType;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.junit.jupiter.api.Test;

/**
 * A growth paid with coal, glowstone or XP is queued for one tick: whatever stops it (failed growth, same saplings twice,
 * player leaves, server stops) gives the price back exactly once, and a grown tree keeps it.
 */
class GrowthRefundTest {
    private final CustomTreesPlugin plugin = mock(CustomTreesPlugin.class);
    private final TaskGroup tasks = mock(TaskGroup.class);
    private final List<Runnable> queued = new ArrayList<>();
    private final TreeSettings settings = mock(TreeSettings.class);
    private final GiantSaplingListener listener = new GiantSaplingListener(plugin, () -> settings);
    private final World world = mock(World.class);
    private final Player player = mock(Player.class);
    private final PlayerInventory inventory = mock(PlayerInventory.class);
    private final ItemStack paid = mock(ItemStack.class), single = mock(ItemStack.class);
    private final GiantSaplingListener.Refund refund = new GiantSaplingListener.Refund(player, paid, 0, 3);
    private final GiantSaplingListener.Growth growth;

    GrowthRefundTest() {
        when(plugin.tasks()).thenReturn(tasks);
        when(tasks.region(any(Location.class), any(Runnable.class))).thenAnswer(call -> { queued.add(call.getArgument(1)); return null; });
        UUID worldId = UUID.randomUUID();
        when(world.getUID()).thenReturn(worldId);
        when(world.getName()).thenReturn("world");
        when(world.getEnvironment()).thenReturn(World.Environment.NORMAL);
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.isOnline()).thenReturn(true);
        when(player.getInventory()).thenReturn(inventory);
        when(inventory.addItem(any(ItemStack[].class))).thenReturn(new java.util.HashMap<>());
        when(paid.clone()).thenReturn(single);
        growth = new GiantSaplingListener.Growth(world, TreeSpecies.OAK, new GiantSaplingListener.TreeKey(worldId, 0, 64, 0),
                List.of(new StructurePos(0, 64, 0), new StructurePos(1, 64, 0), new StructurePos(0, 64, 1), new StructurePos(1, 64, 1)),
                TreeType.TREE, 1, 64, 1, 0, 1, false, true, CoalGrowthCosts.GrowthClass.GIANT, current -> true,
                (access, builder, current) -> { }, () -> { }, 10, 1f);
    }

    private CatalystUseLimiter.Reservation reserve() {
        return listener.catalystUseLimiter.reserve(player, CatalystUseLimiter.Catalyst.GLOWSTONE, settings).orElseThrow();
    }

    private void runQueued() {
        List<Runnable> now = List.copyOf(queued);
        queued.clear();
        now.forEach(Runnable::run);
    }

    private void assertRefunds(int times) {
        verify(inventory, times(times)).addItem(single);
        verify(single, times(times)).setAmount(3);
    }

    @Test void failedGrowthGivesThePriceBackOnceAndFreesTheReservation() {
        var reservation = reserve();
        new GiantSaplingGrowth(listener).schedule(growth, GiantSaplingListener.GrowthMethod.GLOWSTONE, player, false, refund, reservation);
        assertRefunds(0);
        when(settings.enables("world", World.Environment.NORMAL)).thenReturn(false); // growth switched off meanwhile
        runQueued();
        assertRefunds(1);
        verify(plugin).actionBar(eq(player), eq("growth.refunded"), any(Object[].class));
        assertFalse(listener.catalystUseLimiter.canContinue(player, reservation, settings), "the reservation is gone");
        assertTrue(listener.pending.isEmpty());
        assertTrue(listener.pendingPlayerGrowths.isEmpty());
    }

    @Test void sameSaplingsQueuedTwiceRefundTheSecondPaymentAtOnce() {
        var first = reserve();
        var second = reserve();
        var growing = new GiantSaplingGrowth(listener);
        growing.schedule(growth, GiantSaplingListener.GrowthMethod.GLOWSTONE, player, false, refund, first);
        growing.schedule(growth, GiantSaplingListener.GrowthMethod.GLOWSTONE, player, false, refund, second);
        assertEquals(1, queued.size(), "one growth for one formation");
        assertRefunds(1);
        assertFalse(listener.catalystUseLimiter.canContinue(player, second, settings));
    }

    @Test void playerLeavingBeforeTheGrowthRunsIsRefundedOnlyOnce() {
        var reservation = reserve();
        new GiantSaplingGrowth(listener).schedule(growth, GiantSaplingListener.GrowthMethod.GLOWSTONE, player, false, refund, reservation);
        listener.onPlayerQuit(player);
        assertRefunds(1);
        when(settings.enables(anyString(), any())).thenReturn(true);
        runQueued();
        assertRefunds(1);
        verify(world, never()).getBlockAt(anyInt(), anyInt(), anyInt());
    }

    @Test void serverStopBeforeTheGrowthRunsRefundsOnlyOnce() {
        new GiantSaplingGrowth(listener).schedule(growth, GiantSaplingListener.GrowthMethod.BONEMEAL, player, true, refund, null);
        listener.clearPendingReservations();
        assertRefunds(1);
        runQueued();
        assertRefunds(1);
    }

    @Test void grownTreeKeepsThePriceAndUsesUpTheReservation() {
        var reservation = reserve();
        when(settings.enables("world", World.Environment.NORMAL)).thenReturn(true);
        GiantSaplingGrowth growing = spy(new GiantSaplingGrowth(listener));
        doReturn(true).when(growing).grow(any(), any(), any(), anyBoolean(), any(), any());
        growing.schedule(growth, GiantSaplingListener.GrowthMethod.GLOWSTONE, player, false, refund, reservation);
        runQueued();
        verify(growing).grow(eq(growth), eq(GiantSaplingListener.GrowthMethod.GLOWSTONE), eq(player), eq(false), any(), any());
        assertRefunds(0);
        assertFalse(listener.catalystUseLimiter.canContinue(player, reservation, settings), "committed, not pending any more");
    }

    @Test void refusedByAProtectionRefundsWithTheDeniedMessage() {
        when(settings.enables("world", World.Environment.NORMAL)).thenReturn(true);
        GiantSaplingGrowth growing = spy(new GiantSaplingGrowth(listener));
        doAnswer(call -> {
            PendingPlayerGrowth attempt = call.getArgument(5);
            attempt.denied = true; // what grow() does when the StructureGrowEvent was cancelled
            return false;
        }).when(growing).grow(any(), any(), any(), anyBoolean(), any(), any());
        growing.schedule(growth, GiantSaplingListener.GrowthMethod.GLOWSTONE, player, false, refund, null);
        runQueued();
        assertRefunds(1);
        verify(plugin).actionBar(eq(player), eq("growth.denied-refund"), any(Object[].class));
        assertEquals(Map.of(), listener.pendingPlayerGrowths);
    }
}
