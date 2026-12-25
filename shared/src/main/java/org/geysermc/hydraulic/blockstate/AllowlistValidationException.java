package org.geysermc.hydraulic.blockstate;

import java.util.List;

/**
 * Thrown by build-time allowlist validation. Runtime loaders use lenient loading instead.
 */
public class AllowlistValidationException extends RuntimeException {
    private final List<String> errors;

    public AllowlistValidationException(List<String> errors) {
        super("Invalid lossy projection allowlist:\n - " + String.join("\n - ", errors));
        this.errors = List.copyOf(errors);
    }

    public List<String> errors() {
        return errors;
    }
}
