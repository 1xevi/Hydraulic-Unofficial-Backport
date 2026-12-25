package org.geysermc.hydraulic.blockstate;

import java.util.Objects;

/**
 * An explicit diagnostic for a property that was removed by lossy projection.
 */
public record DegradationRecord(
        int sourceId,
        String sourceState,
        String targetBlock,
        String property,
        String value,
        String note,
        MatchOrigin origin
) {
    public DegradationRecord {
        Objects.requireNonNull(sourceState, "sourceState");
        Objects.requireNonNull(targetBlock, "targetBlock");
        Objects.requireNonNull(property, "property");
        Objects.requireNonNull(value, "value");
        Objects.requireNonNull(note, "note");
        Objects.requireNonNull(origin, "origin");
        if (sourceId < 0) {
            throw new IllegalArgumentException("Negative source id");
        }
    }
}
