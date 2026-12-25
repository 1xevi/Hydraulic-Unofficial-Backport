package org.geysermc.hydraulic.blockstate;

import java.util.Map;

/**
 * Classifies source properties as structural or source-cosmetic.
 *
 * <p>Structural covers collision, shape, interaction/redstone and fluid-logging behaviour. Anything
 * not explicitly known to be cosmetic is structural, so an unknown property can never be dropped
 * by an allowlist. {@code waterlogged} is always structural even if a future allowlist tries to
 * name it.</p>
 */
public final class StructuralProperties {
    /**
     * Only source-cosmetic properties that Hydraulic has explicitly reviewed may ever be dropped.
     */
    private static final Map<String, String> DROPPABLE = Map.of(
            "sporing", "emits spore particles",
            "boiling", "drives the bubble-column animation"
    );

    private StructuralProperties() {
    }

    public static boolean isDroppable(String property) {
        return !"waterlogged".equals(property) && DROPPABLE.containsKey(property);
    }

    public static boolean isStructural(String property) {
        return !isDroppable(property);
    }

    public static String degradationNote(String property) {
        return DROPPABLE.get(property);
    }
}
