package at.esoren.customtrees;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.junit.jupiter.api.Test;

class TreeMenuFlowTest {
    @Test void removalRequiresThePreviewedTreeAndWorldWithinThirtySeconds() {
        var world = UUID.randomUUID();
        var preview = new MasterTrees.Removal("oak", world, 1000);
        assertTrue(preview.matches("oak", world, 31_000));
        assertFalse(preview.matches("spruce", world, 2000));
        assertFalse(preview.matches("oak", UUID.randomUUID(), 2000));
        assertFalse(preview.matches("oak", world, 31_001));
    }

    @Test void loadedRepairConfirmationIsScopedToTheSenderWorldsAndExpiry() {
        var player = mock(Player.class);
        var areas = List.of(new TreesRepair.Area(mock(World.class), 0, 0, -1));
        var scan = new TreesRepair.Preview(player, areas, List.of(), Map.of(), 2000);
        assertTrue(scan.matches(player, areas, 2000));
        assertFalse(scan.matches(player, List.of(), 1999));
        assertFalse(scan.matches(mock(Player.class), areas, 1999));
        assertFalse(scan.matches(player, areas, 2001));
    }

    @Test void loadedApplyFirstPreviewsEveryWorldThenConsumesOnlyItsDisplayIds() {
        var plugin = TestCore.plugin();
        var lang = mock(Vystorm.vystorm_core.lang.Lang.class);
        var timber = mock(TimberFeature.class);
        var sender = mock(org.bukkit.command.ConsoleCommandSender.class);
        var scheduler = mock(org.bukkit.scheduler.BukkitScheduler.class);
        var task = mock(org.bukkit.scheduler.BukkitTask.class);
        var first = mock(World.class);
        var second = mock(World.class);
        var ids = java.util.Set.of(UUID.randomUUID());
        when(first.getName()).thenReturn("first");
        when(second.getName()).thenReturn("second");
        when(first.getLoadedChunks()).thenReturn(new org.bukkit.Chunk[0]);
        when(second.getLoadedChunks()).thenReturn(new org.bukkit.Chunk[0]);
        when(plugin.lang()).thenReturn(lang);
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.timber()).thenReturn(timber);
        when(sender.hasPermission(TreeSettingsEditor.PERMISSION)).thenReturn(true);
        when(timber.leftoverIds(eq(first), any())).thenReturn(ids);
        var scheduled = new java.util.ArrayDeque<Runnable>();
        org.mockito.stubbing.Answer<org.bukkit.scheduler.BukkitTask> schedule = call -> {
            scheduled.add(call.getArgument(1));
            return task;
        };
        when(scheduler.runTaskTimer(eq(plugin.owner()), any(Runnable.class), anyLong(), anyLong())).thenAnswer(schedule);
        when(scheduler.runTaskAsynchronously(eq(plugin.owner()), any(Runnable.class))).thenAnswer(schedule);
        when(scheduler.runTask(eq(plugin.owner()), any(Runnable.class))).thenAnswer(schedule);
        try (var bukkit = mockStatic(org.bukkit.Bukkit.class)) {
            bukkit.when(org.bukkit.Bukkit::getScheduler).thenReturn(scheduler);
            bukkit.when(org.bukkit.Bukkit::getWorlds).thenReturn(List.of(first, second));
            var repair = new TreesRepair(plugin);
            repair.command(sender, "loaded", true);
            while (!scheduled.isEmpty()) scheduled.remove().run();
            verify(timber, never()).removeLeftovers(any(), any(), any());
            verify(lang).send(sender, "qol.world-scan", "world", "first", "floating", 0, "gaps", 0, "displays", 1);
            verify(lang).send(sender, "qol.world-scan", "world", "second", "floating", 0, "gaps", 0, "displays", 0);
            repair.command(sender, "loaded", true);
            verify(timber).removeLeftovers(eq(first), eq(ids), any());
            verify(timber, times(1)).leftoverIds(eq(first), any());
        }
    }

    @Test void changedOffhandRefusesBreedingBeforeModifyingInventory() {
        var player = mock(Player.class);
        var inventory = mock(PlayerInventory.class);
        var main = mock(ItemStack.class);
        when(player.getInventory()).thenReturn(inventory);
        when(inventory.getItemInMainHand()).thenReturn(main);
        when(inventory.getItemInOffHand()).thenReturn(mock(ItemStack.class));
        var parents = new SaplingBreeding.Parents(main, mock(ItemStack.class));
        var result = new SaplingBreeding(TestCore.plugin()).breed(player, parents);
        assertFalse(result.success());
        assertEquals("qol.changed", result.key());
        verify(inventory, never()).setItemInMainHand(any());
        verify(inventory, never()).setItemInOffHand(any());
    }

    @Test void pagesClampToRemainingRowsAfterAFilterChange() {
        assertEquals(0, TreeMenus.page(9, 0));
        assertEquals(0, TreeMenus.page(1, 18));
        assertEquals(1, TreeMenus.page(9, 19));
        assertEquals(2, TreeMenus.page(2, 37));
        assertEquals(0, TreeMenus.page(-1, 100));
    }

    @Test void hubRoutesEachAvailableEntryToTheExistingService() {
        var plugin = TestCore.plugin();
        var player = mock(Player.class);
        var planting = mock(PlantingHelper.class);
        var herbarium = mock(HerbariumFeature.class);
        var timber = mock(TimberFeature.class);
        when(plugin.lang()).thenReturn(PanelTestSupport.lang());
        when(plugin.planting()).thenReturn(planting);
        when(plugin.herbarium()).thenReturn(herbarium);
        when(plugin.timber()).thenReturn(timber);
        when(planting.breedUsable(player)).thenReturn(true);
        var hub = TreeMenus.hubButtons(plugin, player);
        assertEquals(1, hub.entries.size());
        hub.entries.getFirst().action().run();
        verify(plugin).openSaplings(player);
        when(planting.usable(player)).thenReturn(true);
        when(herbarium.usable(player)).thenReturn(true);
        when(plugin.on(Feature.GUIDE)).thenReturn(true);
        when(plugin.on(Feature.TIMBER)).thenReturn(true);
        when(player.hasPermission(TimberFeature.PERMISSION)).thenReturn(true);
        hub = TreeMenus.hubButtons(plugin, player);
        assertEquals(5, hub.entries.size());
        hub.entries.forEach(button -> button.action().run());
        verify(plugin).commandPlant(player, null);
        verify(plugin).commandHerbarium(player, null);
        verify(plugin).commandGuide(player, null);
        verify(timber).personalCommand(player, null);
    }

    @Test void hubListsHerbariumBeforeSaplingsAndOffersMasterTreesToAdmins() {
        var plugin = TestCore.plugin();
        var player = mock(Player.class);
        var planting = mock(PlantingHelper.class);
        var herbarium = mock(HerbariumFeature.class);
        var masters = mock(MasterTrees.class);
        when(plugin.lang()).thenReturn(PanelTestSupport.lang());
        when(plugin.planting()).thenReturn(planting);
        when(plugin.herbarium()).thenReturn(herbarium);
        when(planting.usable(player)).thenReturn(true);
        when(planting.saplingUsable(player)).thenReturn(true);
        when(herbarium.usable(player)).thenReturn(true);
        var hub = TreeMenus.hubButtons(plugin, player);
        assertEquals(3, hub.entries.size());
        assertEquals(org.bukkit.Material.BOOK, hub.entries.get(1).icon());
        when(plugin.masters()).thenReturn(masters);
        when(masters.usable(player)).thenReturn(true);
        hub = TreeMenus.hubButtons(plugin, player);
        assertEquals(4, hub.entries.size());
        hub.entries.getLast().action().run();
        verify(masters).openMenu(player);
    }

    @Test void chestPlantingBackRestoresTheViewedOfflineCollection() {
        var plugin = TestCore.plugin();
        var api = mock(Vystorm.vystorm_core.API.class, RETURNS_DEEP_STUBS);
        var viewer = mock(Player.class);
        when(viewer.isOnline()).thenReturn(true); // menu clicks run on the player's thread (Core entity task) while he is online
        var planting = mock(PlantingHelper.class);
        var top = mock(org.bukkit.inventory.Inventory.class);
        var click = mock(org.bukkit.event.inventory.InventoryClickEvent.class);
        var scheduler = mock(org.bukkit.scheduler.BukkitScheduler.class);
        var lang = PanelTestSupport.lang();
        var target = UUID.randomUUID();
        when(plugin.core()).thenReturn(api);
        when(plugin.lang()).thenReturn(lang);
        when(plugin.getDataFolder()).thenReturn(new java.io.File("build/menu-tests"));
        when(plugin.planting()).thenReturn(planting);
        when(planting.usable(viewer)).thenReturn(true);
        when(viewer.hasPermission("customtrees.herbarium")).thenReturn(true);
        when(viewer.getUniqueId()).thenReturn(UUID.randomUUID());
        when(click.getRawSlot()).thenReturn(53);
        when(click.getClickedInventory()).thenReturn(top);
        when(api.compat().inventory().top(click.getView())).thenReturn(top);
        var callbacks = org.mockito.ArgumentCaptor.forClass(Vystorm.vystorm_core._uiMethods.autoGui.GuiCallbacks.class);
        when(api.gui().createInventory(any(), isNull(), any(), eq(54), anyString(), callbacks.capture())).thenReturn(top);
        when(scheduler.runTask(any(), any(Runnable.class))).thenAnswer(call -> { call.<Runnable>getArgument(1).run(); return null; });
        var feature = spy(new HerbariumFeature(plugin, lang));
        try (var bukkit = mockStatic(org.bukkit.Bukkit.class);
             var icons = mockStatic(HerbariumFeature.class)) {
            bukkit.when(org.bukkit.Bukkit::getScheduler).thenReturn(scheduler);
            icons.when(() -> HerbariumFeature.plantSlots(any())).thenCallRealMethod();
            var icon = mock(ItemStack.class);
            icons.when(() -> HerbariumFeature.item(any(), any(), any(), anyList(), anyBoolean())).thenReturn(icon);
            feature.openChest(viewer, target, "Alex");
            callbacks.getValue().click(click);
            var back = org.mockito.ArgumentCaptor.forClass(Runnable.class);
            verify(planting).openChest(eq(viewer), back.capture());
            back.getValue().run();
            verify(feature, times(2)).openChest(viewer, target, "Alex");
        }
    }

    @Test void savedCollectorSearchIncludesPlayersOutsideStandings() {
        var data = new Herbarium();
        var id = UUID.randomUUID();
        data.giantGrown(id, "OfflineForester");
        assertTrue(data.top(10).isEmpty());
        assertEquals(id, data.savedPlayers().getFirst().id());
        assertEquals("OfflineForester", data.savedPlayers().getFirst().name());
    }

    @Test void masterSquareAndLimitRefusalsFollowPlayerAccessAndLiveSettings() {
        var plugin = TestCore.plugin();
        var player = mock(Player.class);
        var masters = mock(MasterTrees.class);
        var lang = mock(Vystorm.vystorm_core.lang.Lang.class);
        when(plugin.masters()).thenReturn(masters);
        when(player.hasPermission("customtrees.plant")).thenReturn(true);
        var helper = new PlantingHelper(plugin, lang);
        helper.apply(new PlantingStencil.Options(true, 3, false, 30000, 8));
        assertFalse(helper.sizeNames(player).contains("25x25"));
        when(masters.usable(player)).thenReturn(true);
        assertTrue(helper.sizeNames(player).contains("25x25"));
        helper.command(player, new String[]{"plant", "hedge12"});
        verify(lang).send(player, "qol.limit", "setting", "planting-helper.max-hedge-length");
        helper.command(player, new String[]{"plant", "5x5"});
        verify(lang).send(player, "qol.limit", "setting", "planting-helper.max-size");
    }

    @Test void hedgeSelectionRespectsReloadedLimitAndRejectsOutOfRangeInput() {
        var p = mock(Player.class);
        when(p.getUniqueId()).thenReturn(UUID.randomUUID());
        var helper = new PlantingHelper(TestCore.plugin(), null);
        helper.hedgeLength(p, 12);
        helper.hedgeLength(p, 99);
        assertEquals(12, helper.hedgeLength(p));
        helper.apply(new PlantingStencil.Options(true, 3, true, 10000, 7));
        assertEquals(7, helper.hedgeLength(p));
    }
}
