package at.esoren.customtrees;

import static at.esoren.customtrees.TreeFlags.Key.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructurePos;
import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.TreeSpecies;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.StructureGrowEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TreeFlagsTest {
    private final CustomTreesPlugin plugin = mock(CustomTreesPlugin.class);
    private final TreeFlags flags = mock(TreeFlags.class);
    private final World world = mock(World.class);
    private final Location at = new Location(world, 7, 64, 9);
    private final Player player = mock(Player.class);
    { when(player.getUniqueId()).thenReturn(java.util.UUID.randomUUID()); } // per-player state is concurrent (Folia): no null keys
    private final Block block = mock(Block.class);

    TreeFlagsTest() {
        plugin.treeFlags = flags;
        when(block.getLocation()).thenReturn(at);
        when(block.getWorld()).thenReturn(world);
        when(block.getX()).thenReturn(at.getBlockX());
        when(block.getY()).thenReturn(at.getBlockY());
        when(block.getZ()).thenReturn(at.getBlockZ());
    }

    @Test void withoutCapabilityAllFeaturesStayAvailable() {
        TreeFlags fallback = TreeFlags.create(plugin, false);
        for (var key : TreeFlags.Key.values()) {
            assertTrue(fallback.allowed(key, at));
            assertTrue(fallback.allowedOrTell(key, player, at));
        }
        verifyNoInteractions(plugin);
    }

    @Test void everyLanguageHasExactlyTheRegisteredLabelsAndDescriptions() throws Exception {
        Set<String> expected = new HashSet<>();
        for (var key : TreeFlags.Key.values()) {
            expected.add(key.id());
            expected.add(key.id() + "-desc");
        }
        for (String locale : List.of("de", "en", "fr", "es", "it", "pt_br", "ru", "zh_cn", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el")) {
            var yaml = new YamlConfiguration();
            yaml.loadFromString(LangFilesTest.resource("lang/" + locale + ".yml"));
            assertEquals(expected, yaml.getConfigurationSection("area-flag").getKeys(false), locale);
        }
    }

    private PlayerInteractEvent click(Material target, Material held) {
        var event = mock(PlayerInteractEvent.class);
        var item = mock(ItemStack.class);
        var inventory = mock(PlayerInventory.class);
        if (held == Material.AIR) {
            // Paper resolves Material.isAir() through a registry supplied by the running server.
            Material air = mock(Material.class);
            when(air.isAir()).thenReturn(true);
            when(item.getType()).thenReturn(air);
        } else {
            when(item.getType()).thenReturn(held);
        }
        when(block.getType()).thenReturn(target);
        when(player.getInventory()).thenReturn(inventory);
        when(inventory.getItemInMainHand()).thenReturn(item);
        when(event.getPlayer()).thenReturn(player);
        when(event.getClickedBlock()).thenReturn(block);
        when(event.getItem()).thenReturn(item);
        when(event.getAction()).thenReturn(Action.RIGHT_CLICK_BLOCK);
        when(event.getHand()).thenReturn(EquipmentSlot.HAND);
        return event;
    }

    @Test void deniedGrowthLeavesVanillaEventUntouched() {
        var event = mock(StructureGrowEvent.class);
        when(event.getLocation()).thenReturn(at);
        new GiantSaplingListener(plugin, () -> null).onVanillaTreeAttempt(event);
        verify(flags).allowed(TREE_GROWTH, at);
        verify(event, never()).setCancelled(true);
        verify(event, never()).getBlocks();
    }

    @Test void deniedGiantLeavesCatalystAndEventAlone() {
        var event = click(Material.OAK_SAPLING, Material.BONE_MEAL);
        var settings = mock(TreeSettings.class);
        when(player.hasPermission("customtrees.grow")).thenReturn(true);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenReturn(block);
        when(settings.enables(any(), any())).thenReturn(true);
        when(settings.giantSaplings()).thenReturn(true);
        when(settings.bonemealGiantGrowth()).thenReturn(true);
        when(flags.allowed(TREE_GROWTH, at)).thenReturn(true);
        new GiantSaplingListener(plugin, () -> settings).onGrowthCatalyst(event);
        verify(flags).allowed(GIANT_TREES, at);
        verify(event, never()).setCancelled(true);
        verify(event.getItem(), never()).setAmount(anyInt());
    }

    @Test void deniedGeneratorTreeCannotReserveSpacingAgainstItsNeighbour() {
        var listener = new GeneratedTreeListener(plugin, () -> null);
        var denied = candidate(7);
        var allowed = candidate(8);
        when(flags.allowed(TREE_GENERATION, new Location(world, 8, 64, 9))).thenReturn(true);
        assertEquals(List.of(allowed), listener.replacementCandidates(world, List.of(denied, allowed)));
        verify(flags).allowed(TREE_GENERATION, at);
    }

    private GeneratedTreeListener.Decision candidate(int x) {
        var base = new GeneratedTreeScanner.TreeBase(new StructurePos(x, 64, 9), TreeSpecies.OAK);
        return new GeneratedTreeListener.Decision(base, "forest", true, 0.5, 10);
    }

    @Test void deniedRegrowthQueuesNothing(@TempDir Path dir) {
        when(plugin.core()).thenReturn(TestCore.api());
        when(plugin.getDataFolder()).thenReturn(dir.toFile());
        when(plugin.getConfig()).thenReturn(new YamlConfiguration());
        var regrowth = new ForestRegrowth(plugin);
        assertFalse(regrowth.felled(world, TimberOptions.SizeClass.SMALL, List.of(TimberScanner.pack(7, 64, 9)), Material.OAK_LOG, false));
        verify(flags).allowed(TREE_REGROWTH, at);
        assertTrue(regrowth.status().contains("pending=0"));
    }

    @Test void deniedShakeLeavesTrunkAlone() {
        var event = click(Material.OAK_LOG, Material.AIR);
        when(player.hasPermission("customtrees.shake")).thenReturn(true);
        when(plugin.shakingOptions()).thenReturn(TreeShaking.Options.read(new YamlConfiguration()));
        new TreeShaking(plugin).shake(event);
        verify(flags).allowedOrTell(TREE_SHAKING, player, at);
        verify(block, never()).getRelative(any(org.bukkit.block.BlockFace.class));
        verifyNoInteractions(world);
    }

    @Test void deniedHarvestLeavesStoredFruitAndClickAlone(@TempDir Path dir) throws Exception {
        UUID id = UUID.randomUUID();
        when(world.getUID()).thenReturn(id);
        when(plugin.core()).thenReturn(TestCore.api());
        when(plugin.getDataFolder()).thenReturn(dir.toFile());
        when(plugin.getConfig()).thenReturn(new YamlConfiguration());
        Files.writeString(dir.resolve("fruittrees.yml"), "trees:\n  - world: " + id
                + "\n    fruit: APPLE\n    x: 0\n    y: 0\n    z: 0\n    leaves: [" + FruitTrees.key(7, 64, 9) + "]\n    ripe: 3\n    next: 0\n");
        var event = click(Material.OAK_LEAVES, Material.AIR);
        new FruitTrees(plugin).harvest(event);
        verify(flags).allowedOrTell(FRUIT_TREES, player, at);
        verify(event, never()).setCancelled(true);
        verify(player.getInventory(), never()).addItem(any(ItemStack[].class));
    }

    @Test void explicitClickDenialPreventsFruitHandlingBeforeInventoryOrFlags(@TempDir Path dir) {
        when(plugin.getDataFolder()).thenReturn(dir.toFile());
        when(plugin.getConfig()).thenReturn(new YamlConfiguration());
        var fruit = new FruitTrees(plugin);
        var event = mock(org.bukkit.event.player.PlayerInteractEvent.class);
        when(event.useInteractedBlock()).thenReturn(org.bukkit.event.Event.Result.DENY);
        fruit.mark(event);
        fruit.harvest(event);
        verify(event, never()).getPlayer();
        verifyNoInteractions(flags);
    }

    @Test void emptyFruitTrunkReportsTimeToNextCrop(@TempDir Path dir) throws Exception {
        UUID id = UUID.randomUUID();
        when(world.getUID()).thenReturn(id);
        when(plugin.core()).thenReturn(TestCore.api());
        when(plugin.getDataFolder()).thenReturn(dir.toFile());
        when(plugin.getConfig()).thenReturn(new YamlConfiguration());
        Files.writeString(dir.resolve("fruittrees.yml"), "trees:\n  - world: " + id
                + "\n    fruit: APPLE\n    x: 7\n    y: 64\n    z: 9\n    leaves: [1]\n    ripe: 0\n    next: " + (System.currentTimeMillis() + 60000));
        var event = click(Material.OAK_LOG, Material.AIR);
        when(flags.allowedOrTell(FRUIT_TREES, player, at)).thenReturn(true);
        new FruitTrees(plugin).harvest(event);
        verify(event).setCancelled(true);
        verify(plugin).actionBar(eq(player), eq("fruit.unripe"), eq("seconds"), longThat(seconds -> seconds > 0 && seconds <= 60));
    }

    @Test void deniedPlantCommandCannotArmPattern() {
        when(player.getLocation()).thenReturn(at);
        when(player.hasPermission("customtrees.plant")).thenReturn(true);
        var helper = new PlantingHelper(plugin, null);
        helper.command(player, new String[]{"plant", "3x3"});
        verify(flags).allowedOrTell(TREE_GARDEN, player, at);
        assertNull(helper.selection(player));
    }

    @Test void deniedTimberLeavesTheOriginalBreakAlone() {
        click(Material.OAK_LOG, Material.IRON_AXE);
        var event = new BlockBreakEvent(block, player);
        when(player.hasPermission(TimberFeature.PERMISSION)).thenReturn(true);
        var timber = new TimberFeature(plugin, null);
        timber.onBreak(event);
        verify(flags).allowedOrTell(TIMBER, player, at);
        assertFalse(event.isCancelled());
        verify(player.getInventory().getItemInMainHand(), never()).clone();
    }
}
