package org.geysermc.hydraulic.blockstate;

/**
 * Thrown when the source registry version does not match the version that the matcher supports.
 *
 * <p>This is a fail-closed guard: no states are registered and no raw source ids may be passed on.</p>
 */
public class VersionMismatchException extends RuntimeException {
    public VersionMismatchException(String message) {
        super(message);
    }
}
