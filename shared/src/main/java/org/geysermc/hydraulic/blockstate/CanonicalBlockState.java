package org.geysermc.hydraulic.blockstate;

import java.util.Objects;

/**
 * One state of the canonical (26.3) Java block-state table.
 */
public record CanonicalBlockState(int id, BlockStateIdentifier state) {
    public CanonicalBlockState {
        if (id < 0) {
            throw new IllegalArgumentException("Negative canonical state id: " + id);
        }
        Objects.requireNonNull(state, "state");
    }

    public String block() {
        return state.block();
    }
}
