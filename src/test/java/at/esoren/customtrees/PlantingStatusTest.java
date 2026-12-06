package at.esoren.customtrees;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import Vystorm.vystorm_core.lang.Lang;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

class PlantingStatusTest {
    @Test void repeatIsAPersonalPreferenceAndOffDisarmsImmediately() {
        var player = mock(Player.class);
        var id = java.util.UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        when(player.hasPermission("customtrees.plant")).thenReturn(true);
        var data = mock(org.bukkit.persistence.PersistentDataContainer.class);
        when(player.getPersistentDataContainer()).thenReturn(data);
        var lang = mock(Lang.class);
        var helper = new PlantingHelper(TestCore.plugin(), lang);
        helper.command(player, new String[]{"plant", "repeat"});
        verify(data).set(new org.bukkit.NamespacedKey("customtrees", "repeat_planting"), org.bukkit.persistence.PersistentDataType.BYTE, (byte) 1);
        verify(lang).send(player, "planting.status-repeat");
        helper.command(player, new String[]{"plant", "off"});
        assertNull(helper.selection(player));
    }

    @Test void statusDoesNotConsumeOrRenewSelectionOrReadWorldAndInventory() {
        try (var buttons=mockStatic(Vystorm.vystorm_core._uiMethods.chat.ChatActions.class, call -> Component.empty())) {
            var player=mock(Player.class);
            when(player.getUniqueId()).thenReturn(java.util.UUID.randomUUID());
            when(player.hasPermission("customtrees.plant")).thenReturn(true);
            var lang=mock(Lang.class);
            when(lang.component(eq(player),anyString(),any(Object[].class))).thenReturn(Component.empty());
            when(lang.plain(eq(player),anyString(),any(Object[].class))).thenReturn("selection");
            var helper=new PlantingHelper(TestCore.plugin(),lang);
            helper.command(player,new String[]{"plant","status"});
            verify(lang).plain(player,"planting.status-none");
            helper.arm(player,new PlantingStencil.Pattern(8,true));
            Object before=helper.selection(player);
            assertNotNull(before);
            helper.command(player,new String[]{"plant","status"});
            verify(lang).plain(eq(player),eq("planting.status-selection"),any(Object[].class));
            assertSame(before,helper.selection(player));
            verify(player,never()).getInventory();
            verify(player,never()).getWorld();
        }
    }
}
