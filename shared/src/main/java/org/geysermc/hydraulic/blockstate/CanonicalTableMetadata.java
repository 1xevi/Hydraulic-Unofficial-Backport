package org.geysermc.hydraulic.blockstate;

import java.util.Objects;

/**
 * Provenance and integrity metadata for a canonical table artifact.
 *
 * <p>Parsing fails closed if any of these values disagree with the actual table contents.</p>
 */
public record CanonicalTableMetadata(
        String referenceVersion,
        int dataVersion,
        String sha1,
        int blockCount,
        int stateCount,
        int minId,
        int maxId,
        String tableSha256,
        String defaultsSha256
) {
    public CanonicalTableMetadata {
        Objects.requireNonNull(referenceVersion, "referenceVersion");
        Objects.requireNonNull(sha1, "sha1");
        Objects.requireNonNull(tableSha256, "tableSha256");
        Objects.requireNonNull(defaultsSha256, "defaultsSha256");
        if (blockCount < 1 || stateCount < 1 || minId < 0 || maxId < minId) {
            throw new IllegalArgumentException("Invalid canonical table metadata");
        }
    }
}
