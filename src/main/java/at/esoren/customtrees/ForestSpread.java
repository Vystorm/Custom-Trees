package at.esoren.customtrees;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Item;
import org.bukkit.event.entity.ItemDespawnEvent;

/**
 * Forest spreading (wave 3 wish, {@code forest-spread.*}): a sapling that dropped from leaves by itself and lies on
 * fitting ground until it despawns takes root there now and then, so forests creep outwards over the years. Saplings a
 * player threw stay items; nothing grows on paths, farmland, in caves, next to another sapling or trunk, or where the
 * area flag {@code tree-regrowth} is denied. Server thread.
 */
final class ForestSpread {
    /** Settings from {@code forest-spread} in config.yml. */
    record Options(boolean enabled, double chance, List<String> worlds) {
        static Options read(ConfigurationSection config) {
            return new Options(config.getBoolean("forest-spread.enabled", true),
                    Math.clamp(config.getDouble("forest-spread.chance", 0.25), 0.0, 1.0), WorldScope.worlds(config, "forest-spread"));
        }
        boolean allows(World world) { return enabled && WorldScope.allows(worlds, world.getName()); }
    }

    /** Ground a land sapling roots in; the mangrove propagule also takes mud and clay. */
    static final Set<Material> GROUND = Set.of(Material.GRASS_BLOCK, Material.DIRT, Material.COARSE_DIRT, Material.PODZOL,
            Material.ROOTED_DIRT, Material.MOSS_BLOCK, Material.MYCELIUM);
    static final Set<Material> WET_GROUND = Set.of(Material.MUD, Material.MUDDY_MANGROVE_ROOTS, Material.CLAY, Material.GRASS_BLOCK,
            Material.DIRT, Material.MOSS_BLOCK);
    /** Sapling-free distance to other saplings and trunks (in blocks, each side). */
    static final int SPACING = 2;

    private final CustomTreesPlugin plugin;
    private Options options = new Options(false, 0, List.of());
    private long rooted;

    ForestSpread(CustomTreesPlugin plugin) { this.plugin = plugin; }

    void apply(Options options) { this.options = options; }
    long rooted() { return rooted; }

    /** Stage OBSERVE: the item vanishes anyway; a fitting sapling becomes a planted one. */
    void despawn(ItemDespawnEvent event) {
        Item item = event.getEntity();
        Material sapling = item.getItemStack().getType();
        if (!sapling(sapling) || item.getThrower() != null || !options.allows(item.getWorld())) return;
        if (ThreadLocalRandom.current().nextDouble() >= options.chance()) return;
        Block spot = item.getLocation().getBlock();
        if (!fits(sapling, spot)) return;
        if (!CustomTreesPlugin.flags(plugin).allowed(TreeFlags.Key.TREE_REGROWTH, spot.getLocation())) return;
        spot.setType(sapling);
        rooted++;
    }

    static boolean sapling(Material material) {
        String name = material.name();
        return name.endsWith("_SAPLING") || material == Material.MANGROVE_PROPAGULE;
    }

    /** Free air (or short grass) with daylight, the right ground below and no sapling or trunk close by. */
    static boolean fits(Material sapling, Block spot) {
        if (!replaceable(spot.getType())) return false;
        Material below = spot.getRelative(0, -1, 0).getType();
        if (!(sapling == Material.MANGROVE_PROPAGULE ? WET_GROUND : GROUND).contains(below)) return false;
        if (spot.getLightFromSky() < 12) return false;
        for (int dx = -SPACING; dx <= SPACING; dx++)
            for (int dz = -SPACING; dz <= SPACING; dz++)
                for (int dy = -1; dy <= 1; dy++) {
                    if (dx == 0 && dz == 0 && dy == 0) continue;
                    if (crowding(spot.getRelative(dx, dy, dz).getType())) return false;
                }
        return true;
    }

    static boolean replaceable(Material material) {
        String name = material.name();
        return name.equals("AIR") || name.equals("CAVE_AIR") || name.equals("SHORT_GRASS") || name.equals("GRASS") || name.equals("FERN") || name.equals("LEAF_LITTER");
    }

    /** Another sapling or a trunk next to the spot: there is no room for a tree. */
    static boolean crowding(Material material) {
        String name = material.name().toUpperCase(Locale.ROOT);
        return sapling(material) || name.endsWith("_LOG") || name.endsWith("_WOOD") || name.endsWith("_STEM") || name.endsWith("_HYPHAE");
    }
}
