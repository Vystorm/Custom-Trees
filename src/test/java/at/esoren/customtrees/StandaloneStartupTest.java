package at.esoren.customtrees;

import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.logging.Logger;
import org.bukkit.Server;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class StandaloneStartupTest {
    @Test void comparesCoreReleaseNumbersBeforeLoadingFullMode() {
        assertTrue(CustomTreesBootstrap.supportsCore("0.65.0"));
        assertTrue(CustomTreesBootstrap.supportsCore("0.79.0-Vystorm-Core-26.2"));
        assertTrue(CustomTreesBootstrap.supportsCore("1.0"));
        assertFalse(CustomTreesBootstrap.supportsCore("0.9.9"));
        assertFalse(CustomTreesBootstrap.supportsCore("unknown"));
    }

    @Test void startsAndStopsFullModeWithCompatibleCore() {
        var bootstrap = mock(CustomTreesBootstrap.class, CALLS_REAL_METHODS);
        var server = mock(Server.class);
        var manager = mock(PluginManager.class);
        var core = mock(org.bukkit.plugin.Plugin.class);
        doReturn(server).when(bootstrap).getServer();
        when(server.getPluginManager()).thenReturn(manager);
        when(manager.getPlugin("vystorm_core")).thenReturn(core);
        when(core.isEnabled()).thenReturn(true);
        when(core.getDescription()).thenReturn(new org.bukkit.plugin.PluginDescriptionFile(
                "vystorm_core", "0.79.0-Vystorm-Core-26.2", "test.Core"));
        try (var full = mockConstruction(CustomTreesPlugin.class)) {
            bootstrap.onEnable();
            var services = full.constructed().getFirst();
            assertSame(services, bootstrap.fullPlugin());
            verify(services).onEnable();
            bootstrap.onDisable();
            verify(services).onDisable();
            verify(manager, never()).registerEvents(any(), any());
        }
    }

    @Test void enablesWithoutCoreAndOnlyNotifiesOperators() throws Exception {
        var classes = CustomTreesBootstrap.class.getProtectionDomain().getCodeSource().getLocation();
        try (var loader = new java.net.URLClassLoader(new java.net.URL[]{classes}, getClass().getClassLoader()) {
            @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (name.startsWith("Vystorm.")) throw new ClassNotFoundException(name);
                if (!name.startsWith("at.esoren.customtrees.")) return super.loadClass(name, resolve);
                Class<?> type = findLoadedClass(name);
                if (type == null) type = findClass(name);
                if (resolve) resolveClass(type);
                return type;
            }
        }) {
            assertThrows(ClassNotFoundException.class, () -> loader.loadClass("Vystorm.vystorm_core.CoreApi"));
            for (String version : new String[]{null, "0.64.99-Vystorm-Core-26.2"}) {
                var descriptor = new org.bukkit.plugin.PluginDescriptionFile(
                        getClass().getResourceAsStream("/plugin.yml"));
                assertTrue(descriptor.getSoftDepend().contains("vystorm_core"));
                var main = loader.loadClass(descriptor.getMain()).asSubclass(JavaPlugin.class);
                JavaPlugin plugin = mock(main, CALLS_REAL_METHODS);
                Server server = mock(Server.class);
                PluginManager manager = mock(PluginManager.class);
                Logger logger = mock(Logger.class);
                doReturn(server).when(plugin).getServer();
                doReturn(logger).when(plugin).getLogger();
                when(server.getPluginManager()).thenReturn(manager);
                if (version != null) {
                    var oldCore = mock(org.bukkit.plugin.Plugin.class);
                    when(oldCore.isEnabled()).thenReturn(true);
                    when(oldCore.getDescription()).thenReturn(new org.bukkit.plugin.PluginDescriptionFile("vystorm_core", version, "test.Core"));
                    when(manager.getPlugin("vystorm_core")).thenReturn(oldCore);
                }
                plugin.onEnable();
                assertNull(main.getMethod("fullPlugin").invoke(plugin));
                var listener = ArgumentCaptor.forClass(Listener.class);
                verify(manager).registerEvents(listener.capture(), same(plugin));
                var notice = ArgumentCaptor.forClass(String.class);
                verify(logger).info(notice.capture());
                assertTrue(notice.getValue().contains("Running in Lite mode"));
                Player player = mock(Player.class);
                PlayerJoinEvent join = mock(PlayerJoinEvent.class);
                when(join.getPlayer()).thenReturn(player);
                var handler = listener.getValue().getClass().getDeclaredMethod("onJoin", PlayerJoinEvent.class);
                handler.setAccessible(true);
                verifySaplingGrowth(listener.getValue());
                handler.invoke(listener.getValue(), join);
                verify(player, never()).sendMessage(anyString());
                when(player.isOp()).thenReturn(true);
                handler.invoke(listener.getValue(), join);
                verify(player).sendMessage(notice.getValue());
                plugin.onDisable();
            }
        }
    }

    private void verifySaplingGrowth(Listener listener) throws Exception {
        var world = mock(org.bukkit.World.class);
        var base = mock(org.bukkit.block.Block.class);
        var actualByPlan = new HashMap<BlockState, BlockState>();
        var blocks = new HashMap<FormPos, Block>();
        var location = mock(org.bukkit.Location.class);
        when(location.getBlock()).thenReturn(base);
        when(base.getType()).thenReturn(org.bukkit.Material.BIRCH_SAPLING);
        when(base.getY()).thenReturn(64);
        when(world.getMaxHeight()).thenReturn(256);
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(call -> {
            int x = call.getArgument(0), y = call.getArgument(1), z = call.getArgument(2);
            return blocks.computeIfAbsent(new FormPos(x, y, z), key -> {
                var block = mock(Block.class);
                var planned = mock(BlockState.class);
                var actual = mock(BlockState.class);
                actualByPlan.put(planned, actual);
                when(planned.getX()).thenReturn(x);
                when(planned.getY()).thenReturn(y);
                when(planned.getZ()).thenReturn(z);
                when(block.isEmpty()).thenReturn(true);
                when(block.getState()).thenReturn(planned, actual);
                return block;
            });
        });
        var viewer = mock(Player.class);
        var baseChunkViewer = mock(Player.class);
        when(world.getPlayersSeeingChunk(anyInt(), anyInt())).thenReturn(List.of(viewer));
        when(world.getPlayersSeeingChunk(0, 0)).thenReturn(List.of(viewer, baseChunkViewer));
        var states = new java.util.ArrayList<org.bukkit.block.BlockState>();
        var event = mock(org.bukkit.event.world.StructureGrowEvent.class);
        when(event.getBlocks()).thenReturn(states);
        when(event.getLocation()).thenReturn(location);
        when(event.getWorld()).thenReturn(world);
        var data = mock(org.bukkit.block.data.BlockData.class);
        try (var bukkit = mockStatic(org.bukkit.Bukkit.class)) {
            bukkit.when(() -> org.bukkit.Bukkit.createBlockData(any(org.bukkit.Material.class))).thenReturn(data);
            var grow = listener.getClass().getDeclaredMethod("grow", org.bukkit.event.world.StructureGrowEvent.class, String.class);
            grow.setAccessible(true);
            grow.invoke(listener, event, "plains");
            assertTrue(states.size() > 5);
            for (var planned : states) verify(planned).setBlockData(data);
            var tickEnd = listener.getClass().getDeclaredMethod("onTickEnd", ServerTickEndEvent.class);
            tickEnd.setAccessible(true);
            tickEnd.invoke(listener, new Object[]{null});
            ArgumentCaptor<Collection<BlockState>> sent = ArgumentCaptor.captor();
            verify(viewer, atLeastOnce()).sendBlockChanges(sent.capture());
            var received = sent.getAllValues().stream().flatMap(Collection::stream).toList();
            assertEquals(states.size(), received.size());
            assertEquals(new HashSet<>(states.stream().map(actualByPlan::get).toList()), new HashSet<>(received));
            ArgumentCaptor<Collection<BlockState>> baseChunk = ArgumentCaptor.captor();
            verify(baseChunkViewer).sendBlockChanges(baseChunk.capture());
            var expected = states.stream().filter(s -> (s.getX() >> 4) == 0 && (s.getZ() >> 4) == 0)
                    .map(actualByPlan::get).toList();
            assertTrue(expected.size() < states.size());
            assertEquals(new HashSet<>(expected), new HashSet<>(baseChunk.getValue()));
            clearInvocations(viewer);
            tickEnd.invoke(listener, new Object[]{null});
            verifyNoInteractions(viewer);
        }
    }
}
