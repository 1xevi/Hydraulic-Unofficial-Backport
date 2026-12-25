package org.geysermc.hydraulic.blockstate;

/**
 * Thrown when a canonical table artifact is missing, corrupt or from the wrong version.
 */
public class CanonicalTableException extends RuntimeException {
    public CanonicalTableException(String message) {
        super(message);
    }

    public CanonicalTableException(String message, Throwable cause) {
        super(message, cause);
    }
}
