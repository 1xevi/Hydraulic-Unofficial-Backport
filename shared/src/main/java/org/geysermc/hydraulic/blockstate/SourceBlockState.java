package org.geysermc.hydraulic.blockstate;

import java.util.Map;
import java.util.Objects;

/**
 * One state of the source registry (for the backport this is the 1.21.1 registry).
 *
 * <p>The source property map is retained verbatim for the lifetime of the record. Matching and
 * lossy projection never mutate it; diagnostics can therefore always show what the server sent.</p>
 */
public record SourceBlockState(int sourceId, BlockStateIdentifier state) {
    public SourceBlockState {
        if (sourceId < 0) {
            throw new IllegalArgumentException("Negative source state id: " + sourceId);
        }
        Objects.requireNonNull(state, "state");
    }

    public Map<String, String> sourceProperties() {
        return state.properties();
    }

    public String block() {
        return state.block();
    }
}
