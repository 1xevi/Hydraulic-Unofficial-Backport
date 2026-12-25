package org.geysermc.hydraulic.blockstate;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Loads the bundled, hash-verified source default-property map.
 *
 * <p>The sidecar is generated from the live NeoForge registry with
 * {@code block.defaultBlockState()}. Every block is exported explicitly; defaults are never inferred
 * from ids or ordering. Loading fails closed on any version, hash, count, header or duplicate
 * mismatch.</p>
 */
public final class SourceDefaultsLoader {
    public static final String SUPPORTED_SOURCE_VERSION = MatchingGuard.EXPECTED_SOURCE_VERSION;

    /** Blocks in the verified bundled defaults artifact. */
    public static final int BUNDLED_BLOCK_COUNT = 6_901;

    /** Source states in the runtime registry the bundled defaults were verified against. */
    public static final int BUNDLED_STATE_COUNT = 507_747;

    /** SHA-1 of the verified bundled defaults artifact. */
    public static final String BUNDLED_SHA1 = "cf044b3ff96d67b0b0db090a948525c170b49fca";

    /** SHA-256 of the verified bundled defaults artifact. */
    public static final String BUNDLED_TABLE_SHA256 = "959192832ff4f873f197e375b80424e370867316ec9ed3fa6c9634101e0ad5d0";

    /** SHA-256 of the authoritative source runtime dump. */
    public static final String BUNDLED_DUMP_SHA256 = NeoForgeRuntimeDumpSourceRegistry.SHA256;

    /** Loader that produced the bundled defaults. */
    public static final String BUNDLED_LOADER_VERSION = "21.1.264";

    private static final String RESOURCE_ROOT = "/hydraulic/blockstate/source/";
    private static final String DEFAULTS_RESOURCE = RESOURCE_ROOT + "defaults_1_21_1.tsv";
    private static final String META_RESOURCE = RESOURCE_ROOT + "defaults_1_21_1.meta";
    private static final String HEADER = "namespace\tblock\tdefault_state_id\tproperties";
    private static final int COLUMNS = 4;
    private static final String SHA1_PATTERN = "[0-9a-fA-F]{40}";
    private static final String SHA256_PATTERN = "[0-9a-fA-F]{64}";
    private static final Set<String> META_KEYS = Set.of(
            "sourceVersion", "dataVersion", "loaderVersion", "blockCount", "stateCount",
            "defaultCount", "sha1", "tableSha256", "dumpSha256"
    );

    private static volatile SourceDefaults bundled;

    private SourceDefaultsLoader() {
    }

    /**
     * Loads the defaults shipped in the Hydraulic jar. The result is cached.
     */
    public static SourceDefaults loadBundled() {
        SourceDefaults result = bundled;
        if (result == null) {
            synchronized (SourceDefaultsLoader.class) {
                result = bundled;
                if (result == null) {
                    try (InputStream table = open(DEFAULTS_RESOURCE);
                         InputStream meta = open(META_RESOURCE)) {
                        result = load(table, meta);
                    } catch (IOException e) {
                        throw new SourceRegistryException("Could not read the bundled source defaults", e);
                    }
                    verifyBundled(result);
                    bundled = result;
                }
            }
        }
        return result;
    }

    public static SourceDefaults load(InputStream tableIn, InputStream metaIn) {
        Objects.requireNonNull(tableIn, "tableIn");
        Objects.requireNonNull(metaIn, "metaIn");
        try {
            byte[] tableBytes = tableIn.readAllBytes();
            String metaText = new String(metaIn.readAllBytes(), StandardCharsets.UTF_8);
            return load(tableBytes, metaText);
        } catch (IOException e) {
            throw new SourceRegistryException("Could not read the source defaults", e);
        }
    }

    public static SourceDefaults load(byte[] tableBytes, String metaText) {
        Objects.requireNonNull(tableBytes, "tableBytes");
        Objects.requireNonNull(metaText, "metaText");

        Map<String, String> meta = parseMeta(metaText);
        String sourceVersion = meta.get("sourceVersion");
        if (!SUPPORTED_SOURCE_VERSION.equals(sourceVersion)) {
            throw new SourceRegistryException("Source defaults version " + sourceVersion
                    + " is not supported; expected " + SUPPORTED_SOURCE_VERSION);
        }

        int dataVersion = parseInt(meta, "dataVersion");
        if (dataVersion <= 0) {
            throw new SourceRegistryException("Invalid source defaults dataVersion " + dataVersion);
        }
        String loaderVersion = meta.get("loaderVersion");
        if (loaderVersion.isBlank()) {
            throw new SourceRegistryException("Blank loaderVersion in source defaults metadata");
        }
        int blockCount = parseInt(meta, "blockCount");
        int stateCount = parseInt(meta, "stateCount");
        int defaultCount = parseInt(meta, "defaultCount");
        if (blockCount < 1 || stateCount < 1 || defaultCount < 1) {
            throw new SourceRegistryException("Invalid source defaults counts");
        }
        if (blockCount != defaultCount) {
            throw new SourceRegistryException("Source defaults blockCount " + blockCount
                    + " does not equal defaultCount " + defaultCount);
        }

        String sha1 = requireHash(meta.get("sha1"), SHA1_PATTERN, "sha1");
        String tableSha256 = requireHash(meta.get("tableSha256"), SHA256_PATTERN, "tableSha256");
        requireHash(meta.get("dumpSha256"), SHA256_PATTERN, "dumpSha256");

        String actualSha1 = digestHex("SHA-1", tableBytes);
        if (!sha1.equalsIgnoreCase(actualSha1)) {
            throw new SourceRegistryException("Source defaults SHA-1 mismatch: metadata says "
                    + sha1 + ", artifact is " + actualSha1);
        }
        String actualSha256 = digestHex("SHA-256", tableBytes);
        if (!tableSha256.equalsIgnoreCase(actualSha256)) {
            throw new SourceRegistryException("Source defaults SHA-256 mismatch: metadata says "
                    + tableSha256 + ", artifact is " + actualSha256);
        }

        TreeMap<String, SourceDefaults.Default> defaults = new TreeMap<>();
        HashSet<Integer> defaultStateIds = new HashSet<>();
        int lineNumber = 0;
        try (BufferedReader reader = new BufferedReader(new StringReader(
                new String(tableBytes, StandardCharsets.UTF_8)))) {
            String header = reader.readLine();
            lineNumber++;
            if (header == null) {
                throw new SourceRegistryException("Source defaults are empty");
            }
            if (header.startsWith("\uFEFF")) {
                header = header.substring(1);
            }
            if (!HEADER.equals(header)) {
                throw new SourceRegistryException("Unexpected source defaults header: " + header);
            }

            String line;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                if (line.isEmpty()) {
                    throw new SourceRegistryException("Blank line " + lineNumber + " in source defaults");
                }

                String[] columns = line.split("\t", -1);
                if (columns.length != COLUMNS) {
                    throw new SourceRegistryException("Malformed source defaults line " + lineNumber
                            + ": expected " + COLUMNS + " columns, found " + columns.length);
                }

                String namespace = columns[0];
                String block = columns[1];
                int defaultStateId;
                try {
                    defaultStateId = Integer.parseInt(columns[2]);
                } catch (NumberFormatException e) {
                    throw new SourceRegistryException("Invalid default state id on line " + lineNumber, e);
                }
                if (defaultStateId < 0) {
                    throw new SourceRegistryException("Negative default state id on line " + lineNumber);
                }

                String composed = namespace + ":" + block;
                String normalized = BlockStateIdentifier.normalizeBlock(composed);
                if (!composed.equals(normalized)) {
                    throw new SourceRegistryException("Non-canonical block identifier '" + composed
                            + "' on source defaults line " + lineNumber);
                }
                if (!defaultStateIds.add(defaultStateId)) {
                    throw new SourceRegistryException("Duplicate default state id " + defaultStateId
                            + " on source defaults line " + lineNumber);
                }

                Map<String, String> properties = parseProperties(
                        columns[3], lineNumber, normalized);
                if (defaults.put(normalized, new SourceDefaults.Default(defaultStateId, properties)) != null) {
                    throw new SourceRegistryException("Duplicate source defaults for " + normalized);
                }
            }
        } catch (IOException e) {
            throw new SourceRegistryException("Could not parse the source defaults", e);
        }

        if (defaults.size() != blockCount) {
            throw new SourceRegistryException("Source defaults block count mismatch: metadata says "
                    + blockCount + ", artifact has " + defaults.size());
        }

        return new SourceDefaults(
                sourceVersion,
                dataVersion,
                loaderVersion,
                stateCount,
                sha1,
                tableSha256,
                meta.get("dumpSha256"),
                defaults
        );
    }

    private static Map<String, String> parseProperties(String text, int lineNumber, String block) {
        if (text.isEmpty()) {
            return Map.of();
        }

        TreeMap<String, String> properties = new TreeMap<>();
        for (String part : text.split(",", -1)) {
            int equals = part.indexOf('=');
            if (equals <= 0 || equals == part.length() - 1) {
                throw new SourceRegistryException("Malformed property '" + part + "' for "
                        + block + " on source defaults line " + lineNumber);
            }
            String name = part.substring(0, equals).trim();
            String value = part.substring(equals + 1).trim();
            if (name.isEmpty() || value.isEmpty()) {
                throw new SourceRegistryException("Empty property name or value in '" + part
                        + "' for " + block + " on source defaults line " + lineNumber);
            }
            if (properties.put(name, value) != null) {
                throw new SourceRegistryException("Duplicate property " + name + " for "
                        + block + " on source defaults line " + lineNumber);
            }
        }
        return properties;
    }

    private static Map<String, String> parseMeta(String metaText) {
        TreeMap<String, String> result = new TreeMap<>();
        try (BufferedReader reader = new BufferedReader(new StringReader(metaText))) {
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
                    throw new SourceRegistryException("Malformed source defaults metadata line " + lineNumber);
                }
                String key = trimmed.substring(0, equals).trim();
                String value = trimmed.substring(equals + 1).trim();
                if (result.put(key, value) != null) {
                    throw new SourceRegistryException("Duplicate source defaults metadata key " + key);
                }
            }
        } catch (IOException e) {
            throw new SourceRegistryException("Could not read source defaults metadata", e);
        }

        if (!result.keySet().equals(META_KEYS)) {
            Set<String> missing = new TreeSet<>(META_KEYS);
            missing.removeAll(result.keySet());
            Set<String> extra = new TreeSet<>(result.keySet());
            extra.removeAll(META_KEYS);
            throw new SourceRegistryException("Source defaults metadata keys mismatch; missing="
                    + missing + ", extra=" + extra);
        }
        return result;
    }

    private static int parseInt(Map<String, String> meta, String key) {
        try {
            return Integer.parseInt(meta.get(key));
        } catch (NumberFormatException e) {
            throw new SourceRegistryException("Invalid numeric source defaults metadata value for " + key, e);
        }
    }

    private static String requireHash(String value, String pattern, String key) {
        if (value == null || !value.matches(pattern)) {
            throw new SourceRegistryException("Invalid " + key + " in source defaults metadata");
        }
        return value.toLowerCase(Locale.ROOT);
    }

    private static InputStream open(String resource) {
        InputStream input = SourceDefaultsLoader.class.getResourceAsStream(resource);
        if (input == null) {
            throw new SourceRegistryException("Missing bundled resource " + resource);
        }
        return input;
    }

    /**
     * Binds the shipped artifact to the provenance recorded in source rather than trusting the
     * metadata file to describe itself.
     */
    private static void verifyBundled(SourceDefaults defaults) {
        if (!BUNDLED_SHA1.equalsIgnoreCase(defaults.sha1())
                || !BUNDLED_TABLE_SHA256.equalsIgnoreCase(defaults.tableSha256())
                || !BUNDLED_DUMP_SHA256.equalsIgnoreCase(defaults.dumpSha256())
                || defaults.blockCount() != BUNDLED_BLOCK_COUNT
                || defaults.stateCount() != BUNDLED_STATE_COUNT
                || defaults.dataVersion() != NeoForgeRuntimeDumpSourceRegistry.DATA_VERSION
                || !BUNDLED_LOADER_VERSION.equals(defaults.loaderVersion())) {
            throw new SourceRegistryException(
                    "Bundled source defaults do not match the recorded verified provenance");
        }
    }

    private static String digestHex(String algorithm, byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance(algorithm).digest(bytes);
            StringBuilder result = new StringBuilder(digest.length * 2);
            for (byte value : digest) {
                result.append(String.format("%02x", value));
            }
            return result.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(algorithm + " is unavailable", e);
        }
    }
}
