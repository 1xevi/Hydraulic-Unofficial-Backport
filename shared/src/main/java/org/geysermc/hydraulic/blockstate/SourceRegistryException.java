package org.geysermc.hydraulic.blockstate;

/**
 * Thrown when a source registry artifact is missing, corrupt or internally inconsistent.
 */
public class SourceRegistryException extends RuntimeException {
    public SourceRegistryException(String message) {
        super(message);
    }

    public SourceRegistryException(String message, Throwable cause) {
        super(message, cause);
    }
}
