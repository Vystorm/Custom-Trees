package at.esoren.customtrees;

import java.util.concurrent.atomic.AtomicInteger;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BoneBlockGrowthTest {
    @Test void onlyBoneBlocksSelectTheConfiguredScale() {
        var config = new YamlConfiguration();
        var defaults = TreeSettings.load(config);
        var boneBlock = GiantSaplingListener.GrowthMethod.from(Material.BONE_BLOCK);
        assertEquals(1.35, boneBlock.crownScale(defaults));
        for (var method : GiantSaplingListener.GrowthMethod.values()) {
            if (method != boneBlock) assertEquals(1.0, method.crownScale(defaults));
        }
        config.set("settings.crown-scale", 1.15);
        assertEquals(1.15, boneBlock.crownScale(TreeSettings.load(config)));
    }

    @Test void missingCoreMethodKeepsTheOriginalPlanAndWarnsOnce() {
        var bridge = new CatalystCrown(null);
        var warnings = new AtomicInteger();
        for (int i = 0; i < 2; i++)
            bridge.expand(null, null, 0, 0, 1, 1.35, warnings::incrementAndGet);
        assertEquals(1, warnings.get());
    }
}
