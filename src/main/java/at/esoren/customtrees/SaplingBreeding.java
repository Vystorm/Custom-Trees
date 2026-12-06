package at.esoren.customtrees;

import java.util.*;
import java.util.random.RandomGenerator;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

/** Grafting reuses GrowthSapling profiles and the existing persistent planting/Core generation pipeline. */
final class SaplingBreeding {
    static final NamespacedKey GENERATION=new NamespacedKey("customtrees","breeding_generation");
    static final NamespacedKey COOLDOWN=new NamespacedKey("customtrees","breeding_ready");
    private final CustomTreesPlugin plugin;
    SaplingBreeding(CustomTreesPlugin plugin){this.plugin=plugin;}
    static GrowthSapling.Spec inherit(GrowthSapling.Spec first,GrowthSapling.Spec second,RandomGenerator random,double mutation) {
        if(first.species()!=second.species())throw new IllegalArgumentException("Parents must have the same species");
        var crown=random.nextBoolean()?first.crownForm():second.crownForm();
        var size=random.nextBoolean()?first.growthClass():second.growthClass();
        // At most one bounded mutation, keeping every offspring within the existing four growth classes.
        if(random.nextDouble()<mutation) {
            if(random.nextBoolean()) {
                var forms=GrowthSapling.CrownForm.values();crown=forms[random.nextInt(forms.length)];
            } else {
                var sizes=GrowthSapling.GrowthClass.values();size=sizes[Math.clamp(size.ordinal()+(random.nextBoolean()?1:-1),0,sizes.length-1)];
            }
        }
        return new GrowthSapling.Spec(first.species(),crown,size);
    }
    static int generation(ItemStack item) {
        Integer generation=item.getItemMeta().getPersistentDataContainer().get(GENERATION,PersistentDataType.INTEGER);
        if(generation!=null && (generation<0||generation>=1000000))throw new IllegalArgumentException("Invalid breeding generation");
        return generation==null?0:generation;
    }
    record Parents(ItemStack main, ItemStack off) {
        static Parents held(Player player) {
            var inventory = player.getInventory();
            return new Parents(inventory.getItemInMainHand().clone(), inventory.getItemInOffHand().clone());
        }

        boolean matches(Player player) {
            var inventory = player.getInventory();
            return main.equals(inventory.getItemInMainHand()) && off.equals(inventory.getItemInOffHand());
        }

        String description(CustomTreesPlugin plugin, Player player) {
            return plugin.lang().plain(player, "qol.parents", "main", describe(plugin, player, main), "off", describe(plugin, player, off));
        }

        static String describe(CustomTreesPlugin plugin, Player player, ItemStack stack) {
            var spec = GrowthSapling.read(stack);
            if (spec.isEmpty()) return stack.getAmount() + " × " + stack.getType().getKey().getKey();
            var lang = plugin.lang();
            var sapling = spec.get();
            return String.join(" / ", lang.plain(player, "growth-sapling.species." + sapling.species().name().toLowerCase(Locale.ROOT)),
                    lang.plain(player, "growth-sapling.crown." + sapling.crownForm().name().toLowerCase(Locale.ROOT)),
                    lang.plain(player, "growth-sapling.class." + sapling.growthClass().name().toLowerCase(Locale.ROOT)),
                    lang.plain(player, "breeding.generation", "generation", stack.getItemMeta().getPersistentDataContainer().getOrDefault(GENERATION, PersistentDataType.INTEGER, 0)));
        }
    }

    void breed(Player player) { breed(player, null).send(plugin, player); }

    SaplingResult breed(Player player, Parents expected) {
        if (expected != null && !expected.matches(player)) return new SaplingResult(false, "qol.changed");
        if(!CustomTreesPlugin.enabled(plugin, Feature.BREEDING)) return new SaplingResult(false, "feature-off");
        if(!player.hasPermission("customtrees.breed")) return new SaplingResult(false, "breeding.unavailable");
        if(player.getGameMode()!=GameMode.SURVIVAL && player.getGameMode()!=GameMode.ADVENTURE)return new SaplingResult(false, "breeding.survival");
        long now=System.currentTimeMillis();
        long ready=player.getPersistentDataContainer().getOrDefault(COOLDOWN,PersistentDataType.LONG,0L);
        if(now<ready)return new SaplingResult(false, "breeding.cooldown","seconds",(ready-now+999)/1000);
        ItemStack main=player.getInventory().getItemInMainHand().clone(),off=player.getInventory().getItemInOffHand().clone();
        var first=GrowthSapling.read(main);var second=GrowthSapling.read(off);
        if (main.getAmount() != 1 || first.isEmpty()) return new SaplingResult(false, "qol.main");
        if (off.getAmount() != 1 || second.isEmpty()) return new SaplingResult(false, "qol.off");
        if (first.get().species() != second.get().species()) return new SaplingResult(false, "breeding.parents");
        try {
            int generation=Math.max(generation(main),generation(off))+1;
            double chance=plugin.getConfig().getDouble("breeding.mutation-chance",0.1);
            chance=Double.isFinite(chance)?Math.clamp(chance,0,0.25):0;
            var child=inherit(first.get(),second.get(),java.util.concurrent.ThreadLocalRandom.current(),chance);
            var lang=plugin.lang();String language=lang.language(player);
            ItemStack item=GrowthSapling.create(plugin.core().compat().platform(),lang,language,child.species(),child.crownForm(),child.growthClass());
            var meta=item.getItemMeta();meta.getPersistentDataContainer().set(GENERATION,PersistentDataType.INTEGER,generation);
            var lore=new ArrayList<>(Optional.ofNullable(plugin.core().compat().platform().lore(meta)).orElse(List.of()));
            lore.add(lang.component(player,"breeding.generation","generation",generation));plugin.core().compat().platform().lore(meta,lore);item.setItemMeta(meta);
            SaplingBreedEvent event=new SaplingBreedEvent(player,main,off,item);Bukkit.getPluginManager().callEvent(event);
            if(event.isCancelled())return new SaplingResult(false, "breeding.cancelled");
            // An event listener may have changed hands, permissions or the player lifecycle.
            if(!player.isOnline() || player.isDead() || !player.hasPermission("customtrees.breed")
                    || (player.getGameMode()!=GameMode.SURVIVAL && player.getGameMode()!=GameMode.ADVENTURE)
                    || !main.equals(player.getInventory().getItemInMainHand()) || !off.equals(player.getInventory().getItemInOffHand())) return new SaplingResult(false, "breeding.cancelled");
            long until=now+Math.clamp(plugin.getConfig().getLong("breeding.cooldown-seconds",30),0,3600)*1000;
            try {
                player.getInventory().setItemInMainHand(item);player.getInventory().setItemInOffHand(new ItemStack(Material.AIR));
                player.getPersistentDataContainer().set(COOLDOWN,PersistentDataType.LONG,until);player.saveData();
            } catch(RuntimeException failure) {
                player.getInventory().setItemInMainHand(main);player.getInventory().setItemInOffHand(off);
                player.getPersistentDataContainer().set(COOLDOWN,PersistentDataType.LONG,ready);throw failure;
            }
            return new SaplingResult(true, "breeding.success", "generation", generation);
        }catch(RuntimeException failure){plugin.getLogger().warning("Sapling breeding refused safely: "+failure.getMessage()); return new SaplingResult(false, "breeding.unavailable");}
    }
}
