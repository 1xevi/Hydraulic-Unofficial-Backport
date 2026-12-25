package org.geysermc.hydraulic.blockstate;

import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * Immutable canonical Java block-state table plus its per-block schemas and defaults.
 *
 * <p>The table is intentionally one-way: it offers canonical-state lookup, but never reconstructs a
 * source state from a canonical id.</p>
 */
public final class CanonicalTable {
    private final CanonicalTableMetadata metadata;
    private final Map<BlockStateIdentifier, Integer> exact;
    private final Map<Integer, CanonicalBlockState> byId;
    private final Map<String, CanonicalBlockSchema> schemas;

    CanonicalTable(CanonicalTableMetadata metadata,
                   Map<BlockStateIdentifier, Integer> exact,
                   Map<String, CanonicalBlockSchema> schemas) {
        this.metadata = Objects.requireNonNull(metadata, "metadata");
        this.exact = Collections.unmodifiableMap(new TreeMap<>(exact));
        this.schemas = Collections.unmodifiableMap(new TreeMap<>(schemas));

        TreeMap<Integer, CanonicalBlockState> states = new TreeMap<>();
        for (Map.Entry<BlockStateIdentifier, Integer> entry : exact.entrySet()) {
            states.put(entry.getValue(), new CanonicalBlockState(entry.getValue(), entry.getKey()));
        }
        this.byId = Collections.unmodifiableMap(states);
    }

    public CanonicalTableMetadata metadata() {
        return metadata;
    }

    /**
     * Exact lookup by full identifier (block plus every declared property).
     */
    public Integer findExact(BlockStateIdentifier state) {
        return exact.get(state);
    }

    public Integer findExact(String block, Map<String, String> properties) {
        return exact.get(new BlockStateIdentifier(block, properties));
    }

    public boolean hasState(BlockStateIdentifier state) {
        return exact.containsKey(state);
    }

    public CanonicalBlockState require(int canonicalId) {
        CanonicalBlockState state = byId.get(canonicalId);
        if (state == null) {
            throw new IllegalArgumentException("Unknown canonical block state id " + canonicalId);
        }
        return state;
    }

    public boolean hasBlock(String block) {
        return schemas.containsKey(BlockStateIdentifier.normalizeBlock(block));
    }

    public CanonicalBlockSchema schema(String block) {
        return schemas.get(BlockStateIdentifier.normalizeBlock(block));
    }

    public Set<String> blocks() {
        return schemas.keySet();
    }

    public Map<String, CanonicalBlockSchema> schemas() {
        return schemas;
    }

    public Collection<CanonicalBlockState> states() {
        return byId.values();
    }

    public Map<Integer, CanonicalBlockState> statesById() {
        return byId;
    }

    public int firstId() {
        return metadata.minId();
    }

    public int lastId() {
        return metadata.maxId();
    }

    public int stateCount() {
        return exact.size();
    }

    @Override
    public String toString() {
        return "CanonicalTable[" + metadata.referenceVersion() + ", blocks=" + schemas.size()
                + ", states=" + exact.size() + ", ids=" + metadata.minId() + "-" + metadata.maxId() + "]";
    }
}
