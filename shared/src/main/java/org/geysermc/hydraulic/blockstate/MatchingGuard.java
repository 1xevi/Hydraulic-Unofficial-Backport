package org.geysermc.hydraulic.blockstate;

/**
 * The runtime version guard.
 *
 * <p>Only the source version is compared. The guard deliberately never derives anything from a
 * canonical reference string to reconstruct a source state. A mismatch aborts before any matching,
 * allocation or registration work.</p>
 */
public final class MatchingGuard {
    public static final String EXPECTED_SOURCE_VERSION = "1.21.1";

    private MatchingGuard() {
    }

    public static void verify(SourceRegistryMetadata metadata) {
        verify(metadata, EXPECTED_SOURCE_VERSION);
    }

    public static void verify(SourceRegistryMetadata metadata, String expectedSourceVersion) {
        if (!expectedSourceVersion.equals(metadata.sourceVersion())) {
            throw new VersionMismatchException("Unsupported source registry version "
                    + metadata.sourceVersion() + "; this matcher only supports " + expectedSourceVersion);
        }
    }
}
