package at.esoren.customtrees;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FruitTreesTest {
    @TempDir Path folder;

    @Test void firstTrunkClickAfterLoadingAwardsElapsedFruitOnlyOnce() throws Exception {
        UUID worldId = UUID.randomUUID();
        Files.writeString(folder.resolve("fruittrees.yml"), """
                trees:
                - world: '%s'
                  x: 0
                  y: 0
                  z: 0
                  fruit: APPLE
                  leaves: ['1']
                  ripe: 0
                  next: 1
                """.formatted(worldId));
        var plugin = TestCore.plugin();
        when(plugin.getConfig()).thenReturn(new YamlConfiguration());
        when(plugin.getDataFolder()).thenReturn(folder.toFile());
        var orchard = new FruitTrees(plugin);
        var world = mock(World.class);
        when(world.getUID()).thenReturn(worldId);
        var trunk = mock(Block.class);
        when(trunk.getType()).thenReturn(Material.OAK_LOG);
        when(trunk.getWorld()).thenReturn(world);
        var player = mock(Player.class);
        var inventory = mock(PlayerInventory.class);
        when(player.getInventory()).thenReturn(inventory);
        var event = mock(PlayerInteractEvent.class);
        when(event.getPlayer()).thenReturn(player);
        when(event.getAction()).thenReturn(Action.RIGHT_CLICK_BLOCK);
        when(event.getHand()).thenReturn(EquipmentSlot.HAND);
        when(event.getClickedBlock()).thenReturn(trunk);
        when(event.useInteractedBlock()).thenReturn(Event.Result.DENY);
        orchard.mark(event);
        orchard.harvest(event);
        verifyNoInteractions(inventory);
        when(event.useInteractedBlock()).thenReturn(Event.Result.ALLOW);
        try (var items = mockConstruction(ItemStack.class)) {
            orchard.harvest(event);
            orchard.harvest(event);
            verify(plugin).actionBar(player, "fruit.harvested", "amount", 6);
            verify(inventory, times(1)).addItem(any(ItemStack[].class));
            assertEquals(1, items.constructed().size());
        }
    }

    @Test
    void givenGrowthTime_whenRipen_thenOneMoreUpToMax() {
        assertEquals(0, FruitTrees.ripen(0, 1000, 999, 100, 6));
        assertEquals(4, FruitTrees.ripen(1, 1000, 1200, 100, 6));
        assertEquals(1, FruitTrees.ripen(0, 1000, 1000, 100, 6));
        assertEquals(6, FruitTrees.ripen(6, 0, 5000, 100, 6));
        assertEquals(3, FruitTrees.ripen(9, 0, 5000, 100, 3), "a lowered max caps the stored fruit");
    }
}
