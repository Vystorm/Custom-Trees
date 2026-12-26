package at.esoren.customtrees;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.region.Region;
import Vystorm.vystorm_core.region.RegionShape;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

/**
 * One tree coming down straight (the mode without displays): what protection refuses stays, a changed block is neither
 * removed nor dropped, every removed block drops once, and a fell that stops gives back its slot and its blocks.
 */
class TimberFellTest {
    // Paper answers Material.isAir() from the running server's registry: the world here holds stand-ins with names
    private static final Material LOG = material("OAK_LOG", false), LEAVES = material("OAK_LEAVES", false),
            STONE = material("STONE", false), AIR = material("AIR", true), WATER = material("WATER", false);
    private final UUID worldId = UUID.randomUUID();
    private final World world = mock(World.class);
    private final Map<Long, Material> types = new HashMap<>();
    private final Map<Long, Block> blocks = new HashMap<>();
    private final Set<Long> protectedBlocks = new HashSet<>();
    private final List<ItemStack> dropped = new ArrayList<>();
    private final CustomTreesPlugin plugin = mock(CustomTreesPlugin.class);
    private final Vystorm.vystorm_core.API core = mock(Vystorm.vystorm_core.API.class, RETURNS_DEEP_STUBS);
    private final PluginManager events = mock(PluginManager.class);
    private final Player player = mock(Player.class);
    private final UUID playerId = UUID.randomUUID();
    private final ItemStack axe = mock(ItemStack.class);
    private final TimberFeature feature;

    // a small oak: three logs, three leaves
    private final List<Long> logs = List.of(TimberScanner.pack(0, 64, 0), TimberScanner.pack(0, 65, 0), TimberScanner.pack(0, 66, 0));
    private final List<Long> crown = List.of(TimberScanner.pack(1, 66, 0), TimberScanner.pack(-1, 66, 0), TimberScanner.pack(0, 67, 0));

    TimberFellTest() {
        when(plugin.core()).thenReturn(core);
        when(core.area().regions().intersecting(any(), anyInt(), anyInt(), anyInt(), anyInt())).thenReturn(List.of());
        when(world.getUID()).thenReturn(worldId);
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
        when(world.getMinHeight()).thenReturn(-64);
        when(world.getMaxHeight()).thenReturn(320);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(call -> block(call.getArgument(0), call.getArgument(1), call.getArgument(2)));
        when(world.dropItem(any(Location.class), any(ItemStack.class))).thenAnswer(call -> { dropped.add(call.getArgument(1)); return null; });
        when(player.getUniqueId()).thenReturn(playerId);
        when(player.getName()).thenReturn("Alex");
        when(player.isOnline()).thenReturn(true);
        for (long p : logs) types.put(p, LOG);
        for (long p : crown) types.put(p, LEAVES);
        doAnswer(call -> {
            Event event = call.getArgument(0);
            if (event instanceof BlockBreakEvent breaking) {
                Block b = breaking.getBlock();
                if (protectedBlocks.contains(TimberScanner.pack(b.getX(), b.getY(), b.getZ()))) breaking.setCancelled(true);
            }
            return null;
        }).when(events).callEvent(any(Event.class));
        feature = new TimberFeature(plugin, null);
    }

    private Block block(int x, int y, int z) {
        long p = TimberScanner.pack(x, y, z);
        return blocks.computeIfAbsent(p, key -> {
            Block b = mock(Block.class);
            when(b.getX()).thenReturn(x);
            when(b.getY()).thenReturn(y);
            when(b.getZ()).thenReturn(z);
            when(b.getWorld()).thenReturn(world);
            when(b.getLocation()).thenAnswer(call -> new Location(world, x, y, z));
            when(b.getType()).thenAnswer(call -> types.getOrDefault(p, AIR));
            when(b.getBlockData()).thenAnswer(call -> data(types.getOrDefault(p, AIR)));
            doAnswer(call -> {
                Material placed = call.getArgument(0);
                types.put(p, placed == Material.AIR ? AIR : placed == Material.WATER ? WATER : placed);
                return null;
            }).when(b).setType(any(Material.class), anyBoolean());
            when(b.getRelative(BlockFace.UP)).thenAnswer(call -> block(x, y + 1, z));
            when(b.getDrops(any(), any())).thenAnswer(call -> List.of(item(types.getOrDefault(p, AIR))));
            return b;
        });
    }

    private static Material material(String name, boolean air) {
        Material material = mock(Material.class);
        when(material.name()).thenReturn(name);
        when(material.isAir()).thenReturn(air);
        return material;
    }

    private static BlockData data(Material type) {
        BlockData data = mock(BlockData.class);
        when(data.getMaterial()).thenReturn(type);
        return data;
    }

    private static ItemStack item(Material type) {
        ItemStack item = mock(ItemStack.class);
        when(item.getType()).thenReturn(type);
        when(item.getAmount()).thenReturn(1);
        when(item.getMaxStackSize()).thenReturn(64);
        when(item.clone()).thenAnswer(call -> item(type));
        return item;
    }

    private static TimberOptions options(boolean intoInventory) {
        YamlConfiguration config = new YamlConfiguration();
        config.set("timber.mode", "drop");
        config.set("timber.replant", false);
        config.set("timber.tool.durability-per-log", 0);
        config.set("timber.drops.into-inventory", intoInventory);
        return TimberOptions.read(config);
    }

    /** Starts a fell the way TimberFeature does: blocks claimed, fell registered, optionally holding a fall slot. */
    private TimberFell fell(boolean creative, boolean slot, TimberOptions o) {
        var plan = new TimberScanner.Result(TimberScanner.Verdict.TREE, "OAK", logs, crown, List.of(), List.of(logs.getFirst()),
                64, 0.5, 0.5, 0, TimberOptions.SizeClass.SMALL);
        TimberFell fell = new TimberFell(feature, player, axe, world, plan, feature.claims.free(worldId, crown), List.of(),
                TimberOptions.Mode.DROP, slot, creative, o);
        feature.claims.claim(fell, worldId, fell.order);
        feature.fells.add(fell);
        return fell;
    }

    private void checkAll(TimberFell fell) {
        for (int i = 0; i < 100 && fell.phase == TimberFeature.Phase.CHECK; i++) fell.step(new int[] {1000, 1000, 100});
    }

    /** The real "end now" path of TimberFeature (server stop, chunk unload): removes what is left, then lands. */
    private void finishNow(TimberFell fell) throws Exception {
        var method = TimberFeature.class.getDeclaredMethod("finishNow", TimberFell.class);
        method.setAccessible(true);
        method.invoke(feature, fell);
    }

    private MockedStatic<Bukkit> server() {
        MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getPluginManager).thenReturn(events);
        return bukkit;
    }

    private long dropsOf(Material type) { return dropped.stream().filter(i -> i.getType() == type).mapToInt(ItemStack::getAmount).sum(); }

    @Test void leafRefusedByAProtectionStaysAndTheRestDropsExactlyOnce() throws Exception {
        long guarded = crown.getFirst();
        protectedBlocks.add(guarded);
        try (var bukkit = server()) {
            TimberFell fell = fell(false, false, options(false));
            checkAll(fell);
            assertEquals(TimberFeature.Phase.REMOVE, fell.phase);
            assertFalse(feature.claims.claimed(worldId, guarded), "a refused block is free for other fells again");
            assertTrue(feature.claims.claimed(worldId, logs.getFirst()));
            finishNow(fell);
            assertEquals(TimberFeature.Phase.DONE, fell.phase);
        }
        assertEquals(LEAVES, types.get(guarded));
        for (long p : logs) assertEquals(AIR, types.get(p));
        for (long p : crown.subList(1, crown.size())) assertEquals(AIR, types.get(p));
        assertEquals(3, dropsOf(LOG));
        assertEquals(2, dropsOf(LEAVES));
        assertFalse(feature.fells.stream().findAny().isPresent());
        for (long p : logs) assertFalse(feature.claims.claimed(worldId, p), "a finished fell gives its blocks back");
    }

    @Test void protectedTrunkStopsTheFellBeforeAnyBlockChanges() {
        protectedBlocks.add(logs.get(1));
        feature.limits.acquire(worldId, playerId, 0, 1, 10);
        try (var bukkit = server()) {
            TimberFell fell = fell(false, true, options(false));
            checkAll(fell);
            assertEquals(TimberFeature.Phase.DONE, fell.phase);
        }
        verify(plugin).actionBar(player, "timber.protected");
        for (Block b : blocks.values()) verify(b, never()).setType(any(Material.class), anyBoolean());
        assertTrue(dropped.isEmpty());
        assertFalse(feature.claims.claimed(worldId, logs.getFirst()));
        assertEquals(TimberGuards.Slot.GRANTED, feature.limits.acquire(worldId, playerId, 0, 1, 10), "the fall slot came back");
    }

    @Test void coreRegionGuardingTheTrunkRefusesWithoutAskingOtherPlugins() {
        Region spawn = new Region("spawn", "spawn-1", "", 1000, new RegionShape.Box(worldId, -10, -64, -10, 10, 320, 10), Set.of(), Map.of(), Map.of());
        when(core.area().regions().intersecting(eq(worldId), anyInt(), anyInt(), anyInt(), anyInt())).thenReturn(List.of(spawn));
        try (var bukkit = server()) {
            TimberFell fell = fell(false, false, options(false));
            checkAll(fell);
            assertEquals(TimberFeature.Phase.DONE, fell.phase);
        }
        verify(events, never()).callEvent(any());
        verify(plugin).actionBar(player, "timber.protected");
        for (long p : logs) assertEquals(LOG, types.get(p));
    }

    @Test void blockChangedOrTakenAfterTheCheckIsNeitherRemovedNorDropped() throws Exception {
        try (var bukkit = server()) {
            TimberFell fell = fell(false, false, options(false));
            checkAll(fell);
            types.put(logs.get(2), STONE); // replaced by someone while the tree was coming down
            types.put(crown.get(1), AIR);  // a leaf the player broke by hand (it dropped already)
            finishNow(fell);
        }
        assertEquals(STONE, types.get(logs.get(2)));
        assertEquals(2, dropsOf(LOG));
        assertEquals(2, dropsOf(LEAVES));
        assertEquals(0, dropsOf(STONE));
    }

    @Test void creativeFellRemovesTheTreeButDropsNothing() throws Exception {
        try (var bukkit = server()) {
            TimberFell fell = fell(true, false, options(false));
            checkAll(fell);
            finishNow(fell);
        }
        for (long p : logs) assertEquals(AIR, types.get(p));
        assertTrue(dropped.isEmpty());
    }

    @Test void itemsThatDoNotFitIntoAFullInventoryLandOnTheGround() throws Exception {
        PlayerInventory inventory = mock(PlayerInventory.class);
        when(player.getInventory()).thenReturn(inventory);
        when(inventory.addItem(any(ItemStack[].class))).thenAnswer(call -> {
            Map<Integer, ItemStack> left = new HashMap<>();
            Object[] stacks = call.getArguments();
            for (int i = 0; i < stacks.length; i++) left.put(i, (ItemStack) stacks[i]);
            return left;
        });
        try (var bukkit = server()) {
            TimberFell fell = fell(false, false, options(true));
            checkAll(fell);
            finishNow(fell);
        }
        verify(inventory, atLeastOnce()).addItem(any(ItemStack[].class));
        assertEquals(3, dropsOf(LOG), "nothing is lost when the inventory is full");
        assertEquals(3, dropsOf(LEAVES));
    }
}
