package at.esoren.customtrees;

import Vystorm.vystorm_core.CoreApi;
import org.bukkit.Server;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FullBootstrapTest {
    @Test void startsAndStopsFullModeWithCompatibleCore() {
        var bootstrap = mock(CustomTreesBootstrap.class, CALLS_REAL_METHODS);
        var server = mock(Server.class);
        var manager = mock(PluginManager.class);
        doReturn(server).when(bootstrap).getServer();
        when(server.getPluginManager()).thenReturn(manager);
        try (var api = mockStatic(CoreApi.class); var full = mockConstruction(CustomTreesPlugin.class)) {
            api.when(() -> CoreApi.atLeast(CustomTreesBootstrap.MIN_CORE_VERSION)).thenReturn(true);
            bootstrap.onEnable();
            var services = full.constructed().getFirst();
            assertSame(services, bootstrap.fullPlugin());
            verify(services).onEnable();
            bootstrap.onDisable();
            verify(services).onDisable();
            assertNull(bootstrap.fullPlugin());
            verify(manager, never()).disablePlugin(any());
        }
    }

    @Test void disablesItselfWhenCoreIsTooOld() {
        var bootstrap = mock(CustomTreesBootstrap.class, CALLS_REAL_METHODS);
        var server = mock(Server.class);
        var manager = mock(PluginManager.class);
        doReturn(java.util.logging.Logger.getAnonymousLogger()).when(bootstrap).getLogger();
        doReturn(server).when(bootstrap).getServer();
        when(server.getPluginManager()).thenReturn(manager);
        try (var api = mockStatic(CoreApi.class); var full = mockConstruction(CustomTreesPlugin.class)) {
            api.when(() -> CoreApi.atLeast(CustomTreesBootstrap.MIN_CORE_VERSION)).thenReturn(false);
            bootstrap.onEnable();
            assertTrue(full.constructed().isEmpty());
            assertNull(bootstrap.fullPlugin());
            verify(manager).disablePlugin(bootstrap);
        }
    }
}
