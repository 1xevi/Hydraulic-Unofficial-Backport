package org.geysermc.hydraulic.blockstate;

import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

/**
 * Versioned forward-only block renames from the 1.21.1 source registry to the 26.3 canonical table.
 *
 * <p>The table only contains one entry: 1.21.1 has {@code minecraft:chain} and 26.3 has
 * {@code minecraft:iron_chain}. There is deliberately no reverse entry.</p>
 */
public final class BlockRenames {
    private static final Map<String, String> RENAMES;

    static {
        TreeMap<String, String> renames = new TreeMap<>();
        renames.put("minecraft:chain", "minecraft:iron_chain");
        RENAMES = Collections.unmodifiableMap(renames);
    }

    private BlockRenames() {
    }

    public static Map<String, String> renames() {
        return RENAMES;
    }

    /**
     * Returns the renamed block, or {@code block} when no forward rename exists.
     */
    public static String target(String block) {
        return RENAMES.getOrDefault(BlockStateIdentifier.normalizeBlock(block), block);
    }

    public static boolean isRenamed(String block) {
        return RENAMES.containsKey(BlockStateIdentifier.normalizeBlock(block));
    }
}
