package org.geysermc.hydraulic.blockstate;

import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * A block identifier together with its complete property map.
 *
 * <p>Instances are immutable, keep their properties in a stable (lexicographic) order and never
 * contain a default value for an absent property. This type deliberately has no knowledge of
 * Minecraft runtime classes so that the offline matcher can run without a game classpath.</p>
 */
public record BlockStateIdentifier(String block, Map<String, String> properties) implements Comparable<BlockStateIdentifier> {
    private static final Pattern NAMESPACE = Pattern.compile("[a-z0-9_.-]+");
    private static final Pattern PATH = Pattern.compile("[a-z0-9_./-]+");

    public BlockStateIdentifier {
        block = normalizeBlock(block);
        Objects.requireNonNull(properties, "properties");

        TreeMap<String, String> sorted = new TreeMap<>();
        for (Map.Entry<String, String> entry : properties.entrySet()) {
            String name = Objects.requireNonNull(entry.getKey(), "property name").trim();
            String value = Objects.requireNonNull(entry.getValue(), "property value").trim();
            if (name.isEmpty()) {
                throw new IllegalArgumentException("Empty property name for block " + block);
            }
            if (value.isEmpty()) {
                throw new IllegalArgumentException("Empty value for property " + name + " on block " + block);
            }
            if (sorted.put(name, value) != null) {
                throw new IllegalArgumentException("Duplicate property " + name + " on block " + block);
            }
        }
        properties = Collections.unmodifiableMap(sorted);
    }

    /**
     * Normalizes a block identifier to {@code namespace:path} in lower case.
     */
    public static String normalizeBlock(String block) {
        Objects.requireNonNull(block, "block");
        String trimmed = block.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("Empty block identifier");
        }

        int colon = trimmed.indexOf(':');
        String namespace = colon < 0 ? "minecraft" : trimmed.substring(0, colon);
        String path = colon < 0 ? trimmed : trimmed.substring(colon + 1);
        namespace = namespace.toLowerCase(Locale.ROOT);
        path = path.toLowerCase(Locale.ROOT);

        if (!NAMESPACE.matcher(namespace).matches() || !PATH.matcher(path).matches()) {
            throw new IllegalArgumentException("Invalid block identifier: " + block);
        }
        return namespace + ":" + path;
    }

    /**
     * Parses either {@code block|property=value|...} or {@code block[property=value,...]}.
     */
    public static BlockStateIdentifier parse(String value) {
        Objects.requireNonNull(value, "value");
        String trimmed = value.trim();
        int bracket = trimmed.indexOf('[');
        if (bracket >= 0) {
            if (!trimmed.endsWith("]")) {
                throw new IllegalArgumentException("Unterminated block state: " + value);
            }
            String block = trimmed.substring(0, bracket);
            String body = trimmed.substring(bracket + 1, trimmed.length() - 1);
            if (body.isBlank()) {
                return new BlockStateIdentifier(block, Map.of());
            }
            return ofParts(block, java.util.Arrays.asList(body.split(",")));
        }

        String[] parts = trimmed.split("\\|", -1);
        return ofParts(parts[0], java.util.Arrays.asList(java.util.Arrays.copyOfRange(parts, 1, parts.length)));
    }

    /**
     * Builds an identifier from a block and its serialized {@code name=value} parts.
     */
    public static BlockStateIdentifier ofParts(String block, Iterable<String> parts) {
        TreeMap<String, String> properties = new TreeMap<>();
        for (String part : parts) {
            if (part == null || part.isBlank()) {
                continue;
            }
            int equals = part.indexOf('=');
            if (equals <= 0 || equals == part.length() - 1) {
                throw new IllegalArgumentException("Invalid block state property: " + part);
            }
            String name = part.substring(0, equals).trim();
            String value = part.substring(equals + 1).trim();
            if (properties.put(name, value) != null) {
                throw new IllegalArgumentException("Duplicate property " + name + " on block " + block);
            }
        }
        return new BlockStateIdentifier(block, properties);
    }

    public BlockStateIdentifier withBlock(String newBlock) {
        return new BlockStateIdentifier(newBlock, properties);
    }

    public BlockStateIdentifier withProperties(Map<String, String> newProperties) {
        return new BlockStateIdentifier(block, newProperties);
    }

    /**
     * Stable textual form used for deterministic tie-breaking and diagnostics.
     * Properties are already sorted by name.
     */
    public String rawIdentifier() {
        if (properties.isEmpty()) {
            return block + "[]";
        }

        StringBuilder result = new StringBuilder(block).append('[');
        boolean first = true;
        for (Map.Entry<String, String> entry : properties.entrySet()) {
            if (!first) {
                result.append(',');
            }
            result.append(entry.getKey()).append('=').append(entry.getValue());
            first = false;
        }
        return result.append(']').toString();
    }

    @Override
    public int compareTo(BlockStateIdentifier other) {
        return rawIdentifier().compareTo(other.rawIdentifier());
    }

    @Override
    public String toString() {
        return rawIdentifier();
    }
}
