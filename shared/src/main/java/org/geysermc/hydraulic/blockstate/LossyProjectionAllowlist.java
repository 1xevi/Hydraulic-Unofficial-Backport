package org.geysermc.hydraulic.blockstate;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * A versioned, block-scoped allowlist of source-only properties that may be dropped before matching.
 *
 * <p>Build-time validation rejects anything unsafe. At runtime a malformed or mismatched allowlist
 * is treated as empty, which means no property is ever dropped by accident.</p>
 */
public final class LossyProjectionAllowlist {
    private static final String VERSION_KEY = "version";

    private final String sourceVersion;
    private final Map<String, Set<String>> entries;

    private LossyProjectionAllowlist(String sourceVersion, Map<String, Set<String>> entries) {
        this.sourceVersion = sourceVersion;
        this.entries = Collections.unmodifiableMap(entries);
    }

    /**
     * An empty allowlist that drops nothing and is valid for every source version.
     */
    public static LossyProjectionAllowlist empty() {
        return new LossyProjectionAllowlist(null, Map.of());
    }

    public static LossyProjectionAllowlist load(InputStream input) {
        try {
            return parse(new String(input.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalArgumentException("Could not read lossy projection allowlist", e);
        }
    }

    /**
     * Parses the simple allowlist format:
     * <pre>
     * # comments are allowed
     * version=1.21.1
     * minecraft:example_block=sporing,boiling
     * </pre>
     * Every block is named explicitly; wildcard or namespace-wide entries are not supported.
     */
    public static LossyProjectionAllowlist parse(String text) {
        Objects.requireNonNull(text, "text");

        String version = null;
        TreeMap<String, Set<String>> entries = new TreeMap<>();
        try (BufferedReader reader = new BufferedReader(new StringReader(text))) {
            String line;
            int lineNumber = 0;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                    continue;
                }

                int equals = trimmed.indexOf('=');
                if (equals <= 0 || equals == trimmed.length() - 1) {
                    throw new IllegalArgumentException("Malformed allowlist line " + lineNumber + ": " + line);
                }

                String key = trimmed.substring(0, equals).trim();
                String value = trimmed.substring(equals + 1).trim();
                if (VERSION_KEY.equals(key)) {
                    if (version != null) {
                        throw new IllegalArgumentException("Duplicate allowlist version on line " + lineNumber);
                    }
                    if (value.isEmpty()) {
                        throw new IllegalArgumentException("Blank allowlist version on line " + lineNumber);
                    }
                    version = value;
                    continue;
                }

                String block = BlockStateIdentifier.normalizeBlock(key);
                if (entries.containsKey(block)) {
                    throw new IllegalArgumentException("Duplicate allowlist entry for " + block);
                }

                TreeSet<String> properties = new TreeSet<>();
                for (String property : value.split(",", -1)) {
                    String name = property.trim();
                    if (name.isEmpty()) {
                        throw new IllegalArgumentException("Empty property in allowlist entry for " + block);
                    }
                    if (!properties.add(name)) {
                        throw new IllegalArgumentException("Duplicate property " + name + " in allowlist entry for " + block);
                    }
                }
                if (properties.isEmpty()) {
                    throw new IllegalArgumentException("Allowlist entry for " + block + " has no properties");
                }
                entries.put(block, Collections.unmodifiableSet(properties));
            }
        } catch (IOException e) {
            throw new IllegalArgumentException("Could not parse lossy projection allowlist", e);
        }
        return new LossyProjectionAllowlist(version, entries);
    }

    /**
     * Runtime loader: on any parse or validation failure it returns an empty allowlist.
     */
    public static LossyProjectionAllowlist loadLenient(InputStream input,
                                                       CanonicalTable table,
                                                       SourceBlockStateRegistry registry) {
        try {
            LossyProjectionAllowlist parsed = load(input);
            if (!parsed.validate(table, registry).isEmpty()) {
                return empty();
            }
            return parsed;
        } catch (RuntimeException e) {
            return empty();
        }
    }

    /**
     * Build-time validation. Returns all problems instead of stopping at the first one.
     */
    public List<String> validate(CanonicalTable table, SourceBlockStateRegistry registry) {
        Objects.requireNonNull(table, "table");
        Objects.requireNonNull(registry, "registry");

        List<String> errors = new ArrayList<>();
        if (sourceVersion != null && !sourceVersion.equals(registry.metadata().sourceVersion())) {
            errors.add("allowlist targets source version " + sourceVersion
                    + " but the registry is " + registry.metadata().sourceVersion());
        }

        Map<String, Set<String>> declared = registry.declaredProperties();
        for (Map.Entry<String, Set<String>> entry : entries.entrySet()) {
            String block = entry.getKey();
            Set<String> sourceProperties = declared.get(block);
            if (sourceProperties == null) {
                errors.add("allowlisted block " + block + " is not present in the source registry");
                continue;
            }

            String target = BlockRenames.target(block);
            CanonicalBlockSchema schema = table.schema(target);
            if (schema == null) {
                errors.add("allowlisted block " + block + " has no canonical target block");
                continue;
            }

            for (String property : entry.getValue()) {
                if (!StructuralProperties.isDroppable(property)) {
                    errors.add("property " + property + " on " + block
                            + " is structural or unknown and can never be dropped");
                }
                if (!sourceProperties.contains(property)) {
                    errors.add("property " + property + " is not declared by source block " + block);
                }
                if (schema.declares(property)) {
                    errors.add("property " + property + " is declared by canonical block " + target
                            + " and is not source-only");
                }
            }
        }
        return List.copyOf(errors);
    }

    public void validateOrThrow(CanonicalTable table, SourceBlockStateRegistry registry) {
        List<String> errors = validate(table, registry);
        if (!errors.isEmpty()) {
            throw new AllowlistValidationException(errors);
        }
    }

    /**
     * Applies this allowlist to one source state.
     *
     * <p>Only properties that are (a) named for the exact source block, (b) known cosmetic,
     * (c) actually present and (d) not declared by the canonical target are removed. Custom blocks
     * and blocks without a canonical target keep every property.</p>
     */
    public ProjectionResult project(BlockStateIdentifier source, CanonicalTable table) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(table, "table");

        Set<String> allowed = entries.get(source.block());
        if (allowed == null || allowed.isEmpty()) {
            return ProjectionResult.none(source);
        }

        CanonicalBlockSchema schema = table.schema(BlockRenames.target(source.block()));
        if (schema == null) {
            return ProjectionResult.none(source);
        }

        TreeMap<String, String> properties = new TreeMap<>(source.properties());
        TreeMap<String, String> dropped = new TreeMap<>();
        for (String property : allowed) {
            if (!properties.containsKey(property)) {
                continue;
            }
            if (!StructuralProperties.isDroppable(property)) {
                continue;
            }
            if (schema.declares(property)) {
                continue;
            }
            dropped.put(property, properties.remove(property));
        }

        if (dropped.isEmpty()) {
            return ProjectionResult.none(source);
        }
        return new ProjectionResult(new BlockStateIdentifier(source.block(), properties), dropped);
    }

    public String sourceVersion() {
        return sourceVersion;
    }

    public Map<String, Set<String>> entries() {
        return entries;
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }

    @Override
    public String toString() {
        return "LossyProjectionAllowlist[version=" + sourceVersion + ", entries=" + entries + "]";
    }
}
