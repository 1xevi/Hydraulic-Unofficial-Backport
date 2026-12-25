package org.geysermc.hydraulic.blockstate;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Verified default block-state properties of the source registry.
 *
 * <p>The values are exported from the live registry with {@code block.defaultBlockState()}; they
 * are never derived from state ids, table ordering or assumed boolean values. One entry exists per
 * source block. The optional {@link Default#stateId() default state id} links the entry back to the
 * runtime dump for verification but is not used by matching.</p>
 */
public final class SourceDefaults {
    /**
     * One block's verified default state.
     *
     * @param stateId    runtime id of {@code block.defaultBlockState()}, or {@code -1} for synthetic
     *                   test data
     * @param properties the default property map, possibly empty
     */
    public record Default(int stateId, Map<String, String> properties) {
        public Default {
            if (stateId < -1) {
                throw new IllegalArgumentException("Negative default state id");
            }
            Objects.requireNonNull(properties, "properties");
            properties = Collections.unmodifiableMap(new TreeMap<>(properties));
        }
    }

    private final String sourceVersion;
    private final int dataVersion;
    private final String loaderVersion;
    private final int stateCount;
    private final String sha1;
    private final String tableSha256;
    private final String dumpSha256;
    private final Map<String, Default> defaults;

    SourceDefaults(String sourceVersion,
                   int dataVersion,
                   String loaderVersion,
                   int stateCount,
                   String sha1,
                   String tableSha256,
                   String dumpSha256,
                   Map<String, Default> defaults) {
        this.sourceVersion = Objects.requireNonNull(sourceVersion, "sourceVersion");
        this.dataVersion = dataVersion;
        this.loaderVersion = Objects.requireNonNull(loaderVersion, "loaderVersion");
        this.stateCount = stateCount;
        this.sha1 = Objects.requireNonNull(sha1, "sha1");
        this.tableSha256 = Objects.requireNonNull(tableSha256, "tableSha256");
        this.dumpSha256 = Objects.requireNonNull(dumpSha256, "dumpSha256");

        TreeMap<String, Default> copy = new TreeMap<>();
        for (Map.Entry<String, Default> entry : defaults.entrySet()) {
            String block = BlockStateIdentifier.normalizeBlock(entry.getKey());
            if (copy.put(block, entry.getValue()) != null) {
                throw new IllegalArgumentException("Duplicate source defaults for " + block);
            }
        }
        this.defaults = Collections.unmodifiableMap(copy);
    }

    /**
     * No defaults. Default-omission matching is disabled and no version check is performed.
     */
    public static SourceDefaults empty() {
        return new SourceDefaults("", 0, "", 0, "", "", "", Map.of());
    }

    /**
     * Synthetic defaults for tests. Entries have no runtime state id and no provenance hashes.
     */
    public static SourceDefaults of(String sourceVersion, int dataVersion, Map<String, Map<String, String>> defaults) {
        if (sourceVersion == null || sourceVersion.isBlank()) {
            throw new IllegalArgumentException("Blank source version");
        }
        if (dataVersion <= 0) {
            throw new IllegalArgumentException("Invalid source data version " + dataVersion);
        }
        TreeMap<String, Default> copy = new TreeMap<>();
        for (Map.Entry<String, Map<String, String>> entry : defaults.entrySet()) {
            copy.put(entry.getKey(), new Default(-1, entry.getValue()));
        }
        return new SourceDefaults(sourceVersion, dataVersion, "test", 0, "", "", "", copy);
    }

    public boolean isEmpty() {
        return defaults.isEmpty();
    }

    public String sourceVersion() {
        return sourceVersion;
    }

    public int dataVersion() {
        return dataVersion;
    }

    public String loaderVersion() {
        return loaderVersion;
    }

    public int blockCount() {
        return defaults.size();
    }

    public int stateCount() {
        return stateCount;
    }

    public String sha1() {
        return sha1;
    }

    public String tableSha256() {
        return tableSha256;
    }

    public String dumpSha256() {
        return dumpSha256;
    }

    /**
     * The verified default entry for a block, or {@code null} if the block has none.
     */
    public Default defaultFor(String block) {
        return defaults.get(BlockStateIdentifier.normalizeBlock(block));
    }

    /**
     * The verified default properties for a block; empty when the block has no entry or declares no
     * properties.
     */
    public Map<String, String> propertiesFor(String block) {
        Default entry = defaultFor(block);
        return entry == null ? Map.of() : entry.properties();
    }

    public Map<String, Default> defaults() {
        return defaults;
    }

    @Override
    public String toString() {
        return "SourceDefaults[" + sourceVersion + ", blocks=" + defaults.size()
                + ", states=" + stateCount + "]";
    }
}
