package org.geysermc.hydraulic.blockstate;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * A per-source-state matching candidate before conflict resolution and id allocation.
 *
 * <p>{@code droppedProperties} are structurally dropped by the versioned lossy allowlist.
 * {@code defaultOmittedProperties} are properties that the canonical schema does not declare and
 * whose source value equals the block's verified {@code defaultBlockState()} value. The two are
 * deliberately separate: an omission is lossless recovery, not a degradation.</p>
 */
public record MatchCandidate(
        SourceBlockState source,
        MatchMethod method,
        Integer canonicalId,
        BlockStateIdentifier projectedState,
        BlockStateIdentifier matchedState,
        Map<String, String> javaProperties,
        Map<String, String> droppedProperties,
        Map<String, String> defaultOmittedProperties
) {
    public MatchCandidate {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(method, "method");
        Objects.requireNonNull(projectedState, "projectedState");
        Objects.requireNonNull(javaProperties, "javaProperties");
        Objects.requireNonNull(droppedProperties, "droppedProperties");
        Objects.requireNonNull(defaultOmittedProperties, "defaultOmittedProperties");
        javaProperties = Collections.unmodifiableMap(new TreeMap<>(javaProperties));
        droppedProperties = Collections.unmodifiableMap(new TreeMap<>(droppedProperties));
        defaultOmittedProperties = Collections.unmodifiableMap(new TreeMap<>(defaultOmittedProperties));

        boolean official = isOfficial(method);

        if (official) {
            if (canonicalId == null || matchedState == null) {
                throw new IllegalArgumentException("Official candidate requires a canonical id and state");
            }
            if (!javaProperties.equals(matchedState.properties())) {
                throw new IllegalArgumentException("Official candidate Java properties must equal the canonical state");
            }
        } else {
            if (canonicalId != null || matchedState != null) {
                throw new IllegalArgumentException("Extension/custom candidate must not claim a canonical state");
            }
            if (!javaProperties.equals(projectedState.properties())) {
                throw new IllegalArgumentException("Extension/custom Java properties must equal the projected state");
            }
        }

        if (method == MatchMethod.DEFAULT_OMISSION) {
            if (defaultOmittedProperties.isEmpty()) {
                throw new IllegalArgumentException("Default-omission candidate must omit at least one property");
            }
            for (Map.Entry<String, String> omitted : defaultOmittedProperties.entrySet()) {
                String sourceValue = source.sourceProperties().get(omitted.getKey());
                if (!omitted.getValue().equals(sourceValue)) {
                    throw new IllegalArgumentException("Omitted property " + omitted.getKey()
                            + " is not present on the source state with value " + omitted.getValue());
                }
                if (javaProperties.containsKey(omitted.getKey())) {
                    throw new IllegalArgumentException("Omitted property " + omitted.getKey()
                            + " is still present on the matched state");
                }
            }
        } else if (!defaultOmittedProperties.isEmpty()) {
            throw new IllegalArgumentException("Only a default-omission candidate may omit properties");
        }
    }

    private static boolean isOfficial(MatchMethod method) {
        return method == MatchMethod.EXACT
                || method == MatchMethod.DEFAULT_OMISSION
                || method == MatchMethod.DEFAULT_PROJECTION
                || method == MatchMethod.RENAME_EXACT
                || method == MatchMethod.RENAME_DEFAULT;
    }

    public boolean official() {
        return isOfficial(method);
    }

    /**
     * True when this candidate reached its canonical match only after an explicitly allowlisted
     * source-only property was dropped.
     */
    public boolean lossy() {
        return !droppedProperties.isEmpty();
    }

    /**
     * The block that the final record targets (canonical target for official matches, source block
     * for extension/custom states).
     */
    public String targetBlock() {
        return matchedState == null ? projectedState.block() : matchedState.block();
    }

    public String rawIdentifier() {
        return source.state().rawIdentifier();
    }

    /**
     * Turns a candidate that lost a deterministic conflict into an extension or custom state.
     *
     * <p>The fallback target keeps its original projected properties, so any default omission is
     * discarded together with the canonical claim.</p>
     */
    public MatchCandidate asFallback(MatchMethod fallbackMethod) {
        if (fallbackMethod != MatchMethod.EXTENSION && fallbackMethod != MatchMethod.CUSTOM) {
            throw new IllegalArgumentException("Fallback must be EXTENSION or CUSTOM");
        }
        if (fallbackMethod == MatchMethod.EXTENSION && matchedState == null && !projectedState.block().equals(source.block())) {
            throw new IllegalArgumentException("Extension fallback lost its source block");
        }
        return new MatchCandidate(
                source,
                fallbackMethod,
                null,
                projectedState,
                null,
                projectedState.properties(),
                droppedProperties,
                Map.of()
        );
    }
}
