package org.geysermc.hydraulic.blockstate;

import java.util.Objects;

/**
 * Provenance and integrity metadata for a source block-state registry.
 */
public record SourceRegistryMetadata(
        String sourceVersion,
        int dataVersion,
        String sha1,
        int blockCount,
        int stateCount,
        int minId,
        int maxId,
        String tableSha256
) {
    public SourceRegistryMetadata {
        Objects.requireNonNull(sourceVersion, "sourceVersion");
        Objects.requireNonNull(sha1, "sha1");
        Objects.requireNonNull(tableSha256, "tableSha256");
        if (sourceVersion.isBlank()) {
            throw new IllegalArgumentException("Blank source version");
        }
        if (blockCount < 1 || stateCount < 1 || minId < 0 || maxId < minId) {
            throw new IllegalArgumentException("Invalid source registry metadata");
        }
    }
}
