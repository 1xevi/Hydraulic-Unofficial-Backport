package org.geysermc.hydraulic.blockstate;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * The final, allocated mapping for one source block state.
 *
 * <p>{@link #source()}{@code .sourceId()} is the source-registry id (for the backport, 1.21.1).
 * {@link #assignedId()} is a destination/canonical id: either a 26.3 canonical id or an allocator
 * extension id. The two spaces are distinct and may overlap numerically; never use one as the
 * other.</p>
 *
 * <p>{@link #sourceProperties()} always preserves every property the source registry declared,
 * including properties omitted by verified-default recovery. {@link #droppedProperties()} contains
 * only drops approved by the versioned lossy allowlist; {@link #defaultOmittedProperties()} contains
 * only verified source defaults that the canonical schema does not declare.</p>
 */
public record MatchRecord(
        SourceBlockState source,
        MatchOrigin origin,
        MatchMethod method,
        String targetBlock,
        int assignedId,
        Map<String, String> sourceProperties,
        Map<String, String> javaProperties,
        Map<String, String> droppedProperties,
        Map<String, String> defaultOmittedProperties
) {
    public MatchRecord {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(method, "method");
        Objects.requireNonNull(targetBlock, "targetBlock");
        Objects.requireNonNull(sourceProperties, "sourceProperties");
        Objects.requireNonNull(javaProperties, "javaProperties");
        Objects.requireNonNull(droppedProperties, "droppedProperties");
        Objects.requireNonNull(defaultOmittedProperties, "defaultOmittedProperties");
        if (assignedId < 0) {
            throw new IllegalArgumentException("Negative assigned id");
        }
        sourceProperties = Collections.unmodifiableMap(new TreeMap<>(sourceProperties));
        javaProperties = Collections.unmodifiableMap(new TreeMap<>(javaProperties));
        droppedProperties = Collections.unmodifiableMap(new TreeMap<>(droppedProperties));
        defaultOmittedProperties = Collections.unmodifiableMap(new TreeMap<>(defaultOmittedProperties));
    }

    public boolean usesCanonicalId() {
        return origin == MatchOrigin.OFFICIAL_EXACT
                || origin == MatchOrigin.OFFICIAL_RECOVERED
                || origin == MatchOrigin.OFFICIAL_RENAMED
                || origin == MatchOrigin.OFFICIAL_LOSSY;
    }

    public String sourceIdentifier() {
        return source.state().rawIdentifier();
    }
}
