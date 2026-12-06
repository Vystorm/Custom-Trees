package at.esoren.customtrees;

import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructureAccess;
import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructureGeneratorInterface;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Set;

/** Optional manager API. Detect once so Core versions predating crown expansion still grow trees. */
final class CatalystCrown {
    private final Method expand;
    private boolean warned;

    CatalystCrown(Method expand) { this.expand = expand; }

    static CatalystCrown detect() {
        try {
            return new CatalystCrown(StructureGeneratorInterface.class.getMethod("expandCrown",
                    StructureAccess.class, Set.class, int.class, int.class, int.class, double.class));
        } catch (NoSuchMethodException unavailable) {
            return new CatalystCrown(null);
        }
    }

    void expand(StructureGeneratorInterface manager, BufferedTreeAccess plan, int baseX, int baseZ, int width,
                double scale, Runnable warn) {
        if (expand == null) {
            if (!warned) {
                warned = true;
                warn.run();
            }
            return;
        }
        try {
            expand.invoke(manager, plan, plan.changes().keySet(), baseX, baseZ, width, scale);
        } catch (IllegalAccessException | InvocationTargetException failure) {
            throw new IllegalStateException("expandCrown", failure);
        }
    }
}
