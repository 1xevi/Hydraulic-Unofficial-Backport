package org.geysermc.hydraulic.blockstate;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Result of the versioned, block-scoped lossy projection.
 *
 * @param state             the state after dropping allowlisted source-only properties
 * @param droppedProperties the removed properties and their source values
 */
public record ProjectionResult(BlockStateIdentifier state, Map<String, String> droppedProperties) {
    public ProjectionResult {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(droppedProperties, "droppedProperties");
        droppedProperties = Collections.unmodifiableMap(new TreeMap<>(droppedProperties));
    }

    public static ProjectionResult none(BlockStateIdentifier state) {
        return new ProjectionResult(state, Map.of());
    }

    public boolean hasDrops() {
        return !droppedProperties.isEmpty();
    }
}
