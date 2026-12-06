package at.esoren.customtrees;

import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.BlockState;
import org.bukkit.event.EventPriority;
import org.bukkit.event.world.StructureGrowEvent;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;

final class LiteMode implements Listener {
    private record ViewedChunk(World world, int x, int z) {}
    private final Map<ViewedChunk, Set<FormPos>> pendingUpdates = new HashMap<>();
    private static final String NOTICE = "Running in Lite mode. Install Vystorm Core for menus, settings and more: https://www.spigotmc.org/resources/vystorm-core.139848/";

    void start(JavaPlugin plugin) {
        plugin.getLogger().info(NOTICE);
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onGrow(StructureGrowEvent event) {
        grow(event, ((org.bukkit.Keyed) event.getLocation().getBlock().getBiome()).getKey().getKey());
    }

    private void grow(StructureGrowEvent event, String biome) {
        var base = event.getLocation().getBlock();
        var plant = base.getType();
        String name = plant.name().toLowerCase(Locale.ROOT);
        String species;
        if (plant == Material.MANGROVE_PROPAGULE) species = "mangrove";
        else if (name.endsWith("_sapling")) species = name.substring(0, name.length() - "_sapling".length());
        else return;
        if (event.getPlayer() != null && !event.getPlayer().hasPermission("customtrees.grow")) return;
        var world = event.getWorld();
        int x = base.getX(), y = base.getY(), z = base.getZ();
        var random = new Random(world.getSeed() ^ (341873128712L * x) ^ (132897987541L * z) ^ y);
        var form = TreeForms.builtIn().pick(species, biome, random);
        if (form == null) return;

        // Only consume saplings vanilla would have replaced. Keep the whole event cancellable.
        var saplings = new HashSet<FormPos>();
        saplings.add(new FormPos(x, y, z));
        for (var state : event.getBlocks()) {
            if (state.getY() == y && state.getType() == form.palette().log() && state.getBlock().getType() == plant)
                saplings.add(new FormPos(state.getX(), y, state.getZ()));
        }
        int width = saplings.size() == 4 ? 2 : 1;
        if (width == 2) {
            x = saplings.stream().mapToInt(FormPos::x).min().orElseThrow();
            z = saplings.stream().mapToInt(FormPos::z).min().orElseThrow();
        }
        var plan = FormGenerator.build(form, random, x, y, z, width, FormGenerator.Ground.FLAT);
        if (!plan.finish(pos -> pos.y() >= world.getMinHeight() && pos.y() < world.getMaxHeight()
                && world.isChunkLoaded(pos.x() >> 4, pos.z() >> 4)
                && (saplings.contains(pos) || world.getBlockAt(pos.x(), pos.y(), pos.z()).isEmpty()))) return;
        List<BlockState> states = new ArrayList<>();
        for (var entry : plan.cells.entrySet()) {
            var pos = entry.getKey();
            var data = FormBlocks.data(plan, pos, entry.getValue(), form.palette(), false);
            if (data == null) continue;
            var state = world.getBlockAt(pos.x(), pos.y(), pos.z()).getState();
            state.setBlockData(data);
            states.add(state);
            saplings.remove(pos);
        }
        for (var pos : saplings) {
            var state = world.getBlockAt(pos.x(), pos.y(), pos.z()).getState();
            state.setType(Material.AIR);
            states.add(state);
        }
        event.getBlocks().clear();
        event.getBlocks().addAll(states);
        for (var state : states) {
            var chunk = new ViewedChunk(world, state.getX() >> 4, state.getZ() >> 4);
            pendingUpdates.computeIfAbsent(chunk, ignored -> new HashSet<>())
                    .add(new FormPos(state.getX(), state.getY(), state.getZ()));
        }
    }

    // Growth and fertilization listeners can still cancel or edit the tree. Send what actually grew.
    @EventHandler(priority = EventPriority.MONITOR)
    public void onTickEnd(ServerTickEndEvent event) {
        if (pendingUpdates.isEmpty()) return;
        pendingUpdates.forEach((chunk, positions) -> {
            var world = chunk.world();
            if (!world.isChunkLoaded(chunk.x(), chunk.z())) return;
            var viewers = world.getPlayersSeeingChunk(chunk.x(), chunk.z());
            if (viewers.isEmpty()) return;
            List<BlockState> actual = new ArrayList<>(positions.size());
            for (var pos : positions)
                actual.add(world.getBlockAt(pos.x(), pos.y(), pos.z()).getState());
            for (var viewer : viewers) viewer.sendBlockChanges(actual);
        });
        pendingUpdates.clear();
    }

    @EventHandler public void onJoin(PlayerJoinEvent event) {
        if (event.getPlayer().isOp()) event.getPlayer().sendMessage(NOTICE);
    }
}
