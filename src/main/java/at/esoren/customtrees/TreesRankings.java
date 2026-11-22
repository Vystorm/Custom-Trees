package at.esoren.customtrees;

import Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderInterface;
import Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderNamespace;
import Vystorm.vystorm_core._advancedMethods.placeholderHandler.RankingInfo;
import Vystorm.vystorm_core._advancedMethods.placeholderHandler.RankingSource;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import org.bukkit.plugin.Plugin;

/**
 * The rankings of CustomTrees in Core's placeholders (Core 0.67.0, capability {@code placeholder-rankings}), in the
 * plugin's namespace {@code trees}: {@code trees:herbarium} (forms in the herbarium, read from {@code herbarium.yml}, so
 * offline players are listed from the first start) and {@code trees:giants} (giant, colossal and world trees a player
 * grew; counted since 1.48.0 and saved with the herbarium). Both answer from memory.
 *
 * <p>This is the only class that names Core's ranking types. An older Core lacks them, so it is only touched after
 * {@code CoreApi.has("placeholder-rankings")} ({@link CustomTreesPlugin#rankings}).
 */
final class TreesRankings {
    static final String HERBARIUM = "herbarium", GIANTS = "giants";

    private TreesRankings() {}

    /**
     * Declares each ranking whose switch is on and removes the others (switches turned off by a reload).
     *
     * @param herbariumOn rankings.enabled and herbarium.enabled
     * @param giantsOn    rankings.enabled
     */
    static void apply(Plugin plugin, PlaceholderInterface registry, boolean herbariumOn, boolean giantsOn,
                      Supplier<Herbarium> data, UnaryOperator<String> ref) {
        if (!herbariumOn || !giantsOn) registry.namespace(TreesPlaceholders.NAMESPACE).ifPresent(ns -> {
            if (!herbariumOn) ns.removeRanking(HERBARIUM);
            if (!giantsOn) ns.removeRanking(GIANTS);
        });
        if (!herbariumOn && !giantsOn) return;
        PlaceholderNamespace ns = registry.register(plugin, TreesPlaceholders.NAMESPACE);
        if (herbariumOn) ns.ranking(HERBARIUM, RankingInfo.of(ref.apply("rankings.herbarium.label"), ref.apply("rankings.herbarium.description")),
                n -> rows(data.get(), herbarium -> herbarium.top(n)));
        if (giantsOn) ns.ranking(GIANTS, RankingInfo.of(ref.apply("rankings.giants.label"), ref.apply("rankings.giants.description")),
                n -> rows(data.get(), herbarium -> herbarium.topGiants(n)));
    }

    private static List<RankingSource.Row> rows(Herbarium herbarium, Function<Herbarium, List<Herbarium.Standing>> top) {
        if (herbarium == null) return List.of();
        return top.apply(herbarium).stream().map(s -> new RankingSource.Row(s.id(), s.name(), s.found())).toList();
    }
}
