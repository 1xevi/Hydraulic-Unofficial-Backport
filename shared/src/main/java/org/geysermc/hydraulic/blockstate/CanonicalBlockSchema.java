package org.geysermc.hydraulic.blockstate;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The declared property schema and default property values of one canonical block.
 */
public final class CanonicalBlockSchema {
    private final String block;
    private final Map<String, Set<String>> properties;
    private final Map<String, String> defaults;

    CanonicalBlockSchema(String block, Map<String, Set<String>> properties, Map<String, String> defaults) {
        this.block = BlockStateIdentifier.normalizeBlock(block);
        Objects.requireNonNull(properties, "properties");
        Objects.requireNonNull(defaults, "defaults");

        TreeMap<String, Set<String>> propertyCopy = new TreeMap<>();
        for (Map.Entry<String, Set<String>> entry : properties.entrySet()) {
            String name = Objects.requireNonNull(entry.getKey(), "property name");
            Set<String> values = new TreeSet<>(entry.getValue());
            if (values.isEmpty()) {
                throw new IllegalArgumentException("Property " + name + " on " + block + " has no values");
            }
            propertyCopy.put(name, Collections.unmodifiableSet(values));
        }
        this.properties = Collections.unmodifiableMap(propertyCopy);

        TreeMap<String, String> defaultCopy = new TreeMap<>(defaults);
        if (!defaultCopy.keySet().equals(this.properties.keySet())) {
            throw new IllegalArgumentException("Default values for " + block + " do not cover exactly its declared properties");
        }
        for (Map.Entry<String, String> entry : defaultCopy.entrySet()) {
            Set<String> values = this.properties.get(entry.getKey());
            if (!values.contains(entry.getValue())) {
                throw new IllegalArgumentException("Default value " + entry.getValue() + " is not declared for "
                        + block + " property " + entry.getKey());
            }
        }
        this.defaults = Collections.unmodifiableMap(defaultCopy);
    }

    public String block() {
        return block;
    }

    public Set<String> propertyNames() {
        return properties.keySet();
    }

    public Set<String> values(String property) {
        Set<String> values = properties.get(property);
        return values == null ? Set.of() : values;
    }

    public boolean declares(String property) {
        return properties.containsKey(property);
    }

    public boolean accepts(String property, String value) {
        Set<String> values = properties.get(property);
        return values != null && values.contains(value);
    }

    public String defaultValue(String property) {
        return defaults.get(property);
    }

    public Map<String, String> defaults() {
        return defaults;
    }

    /**
     * Number of states implied by the declared property values.
     */
    public int stateCount() {
        long count = 1;
        for (Set<String> values : properties.values()) {
            count *= values.size();
            if (count > Integer.MAX_VALUE) {
                throw new IllegalStateException("State count overflows for " + block);
            }
        }
        return (int) count;
    }

    @Override
    public String toString() {
        return "CanonicalBlockSchema[" + block + ", properties=" + properties + ", defaults=" + defaults + "]";
    }
}
