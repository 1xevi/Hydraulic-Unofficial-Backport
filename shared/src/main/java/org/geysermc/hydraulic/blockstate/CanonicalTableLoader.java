package org.geysermc.hydraulic.blockstate;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.zip.GZIPInputStream;

/**
 * Loads the bundled 26.3 canonical table and validates all of its metadata fail-closed.
 *
 * <p>Any version mismatch, hash mismatch, duplicate id/state, missing default, incomplete block
 * schema or count mismatch aborts loading. A partially valid table is never returned.</p>
 */
public final class CanonicalTableLoader {
    public static final String SUPPORTED_REFERENCE_VERSION = "26.3";

    private static final String RESOURCE_ROOT = "/hydraulic/blockstate/canonical/";
    private static final Set<String> META_KEYS = Set.of(
            "referenceVersion", "dataVersion", "sha1", "blockCount", "stateCount",
            "minId", "maxId", "tableSha256", "defaultsSha256"
    );

    private CanonicalTableLoader() {
    }

    /**
     * Loads the table shipped in the Hydraulic jar.
     */
    public static CanonicalTable loadBundled() {
        try (InputStream table = open(RESOURCE_ROOT + "blockstates_26_3.tsv.gz");
             InputStream defaults = open(RESOURCE_ROOT + "defaults_26_3.tsv.gz");
             InputStream meta = open(RESOURCE_ROOT + "table_26_3.meta")) {
            return load(table, defaults, meta);
        } catch (IOException e) {
            throw new CanonicalTableException("Could not read the bundled canonical table", e);
        }
    }

    public static CanonicalTable load(InputStream tableGz, InputStream defaultsGz, InputStream metaIn) {
        Objects.requireNonNull(tableGz, "tableGz");
        Objects.requireNonNull(defaultsGz, "defaultsGz");
        Objects.requireNonNull(metaIn, "metaIn");
        try {
            byte[] tableBytes = gunzip(tableGz);
            byte[] defaultBytes = gunzip(defaultsGz);
            String metaText = new String(metaIn.readAllBytes(), StandardCharsets.UTF_8);
            return load(tableBytes, defaultBytes, metaText);
        } catch (IOException e) {
            throw new CanonicalTableException("Could not read a canonical table artifact", e);
        }
    }

    /**
     * Loads an already decompressed table, defaults file and metadata text.
     */
    public static CanonicalTable load(byte[] tableBytes, byte[] defaultBytes, String metaText) {
        Objects.requireNonNull(tableBytes, "tableBytes");
        Objects.requireNonNull(defaultBytes, "defaultBytes");
        Objects.requireNonNull(metaText, "metaText");

        Map<String, String> meta = parseMeta(metaText);
        String referenceVersion = meta.get("referenceVersion");
        if (!SUPPORTED_REFERENCE_VERSION.equals(referenceVersion)) {
            throw new CanonicalTableException("Canonical table version " + referenceVersion
                    + " is not supported; expected " + SUPPORTED_REFERENCE_VERSION);
        }

        int dataVersion = parseInt(meta, "dataVersion");
        if (dataVersion <= 0) {
            throw new CanonicalTableException("Invalid canonical dataVersion " + dataVersion);
        }
        requireSha1(meta.get("sha1"), "sha1");
        String expectedTableHash = requireSha256(meta.get("tableSha256"), "tableSha256");
        String expectedDefaultsHash = requireSha256(meta.get("defaultsSha256"), "defaultsSha256");

        String actualTableHash = sha256(tableBytes);
        if (!expectedTableHash.equals(actualTableHash)) {
            throw new CanonicalTableException("Canonical table hash mismatch: metadata says "
                    + expectedTableHash + ", artifact is " + actualTableHash);
        }
        String actualDefaultsHash = sha256(defaultBytes);
        if (!expectedDefaultsHash.equals(actualDefaultsHash)) {
            throw new CanonicalTableException("Canonical defaults hash mismatch: metadata says "
                    + expectedDefaultsHash + ", artifact is " + actualDefaultsHash);
        }

        TreeMap<BlockStateIdentifier, Integer> exact = new TreeMap<>();
        Map<Integer, BlockStateIdentifier> ids = new HashMap<>();
        TreeMap<String, TreeMap<String, TreeSet<String>>> schemaValues = new TreeMap<>();
        TreeMap<String, Integer> blockStateCounts = new TreeMap<>();

        List<String> tableLines = readNonEmptyLines(tableBytes, "canonical table");
        for (int lineNumber = 0; lineNumber < tableLines.size(); lineNumber++) {
            String line = tableLines.get(lineNumber);
            int tab = line.indexOf('\t');
            if (tab <= 0 || tab == line.length() - 1) {
                throw new CanonicalTableException("Malformed canonical table line " + (lineNumber + 1));
            }

            int id;
            try {
                id = Integer.parseInt(line.substring(0, tab).trim());
            } catch (NumberFormatException e) {
                throw new CanonicalTableException("Invalid id on canonical table line " + (lineNumber + 1), e);
            }
            if (id < 0) {
                throw new CanonicalTableException("Negative id on canonical table line " + (lineNumber + 1));
            }

            String body = line.substring(tab + 1);
            String[] parts = body.split("\\|", -1);
            if (parts[0].isBlank()) {
                throw new CanonicalTableException("Missing block on canonical table line " + (lineNumber + 1));
            }

            BlockStateIdentifier state;
            try {
                state = BlockStateIdentifier.ofParts(parts[0], Arrays.asList(parts).subList(1, parts.length));
            } catch (IllegalArgumentException e) {
                throw new CanonicalTableException("Invalid canonical state on line " + (lineNumber + 1), e);
            }

            if (exact.putIfAbsent(state, id) != null) {
                throw new CanonicalTableException("Duplicate canonical state " + state.rawIdentifier());
            }
            if (ids.putIfAbsent(id, state) != null) {
                throw new CanonicalTableException("Duplicate canonical id " + id + " (" + state.rawIdentifier() + ")");
            }

            blockStateCounts.merge(state.block(), 1, Integer::sum);
            TreeMap<String, TreeSet<String>> values = schemaValues.computeIfAbsent(state.block(), key -> new TreeMap<>());
            for (Map.Entry<String, String> property : state.properties().entrySet()) {
                values.computeIfAbsent(property.getKey(), key -> new TreeSet<>()).add(property.getValue());
            }
        }

        int expectedBlocks = parseInt(meta, "blockCount");
        int expectedStates = parseInt(meta, "stateCount");
        int expectedMin = parseInt(meta, "minId");
        int expectedMax = parseInt(meta, "maxId");

        if (exact.size() != expectedStates) {
            throw new CanonicalTableException("Canonical state count mismatch: metadata says "
                    + expectedStates + ", artifact has " + exact.size());
        }
        if (blockStateCounts.size() != expectedBlocks) {
            throw new CanonicalTableException("Canonical block count mismatch: metadata says "
                    + expectedBlocks + ", artifact has " + blockStateCounts.size());
        }
        if (expectedMin != 0) {
            throw new CanonicalTableException("Canonical table must start at id 0, metadata says " + expectedMin);
        }
        if (!ids.isEmpty() && Collections.max(ids.keySet()) != expectedMax) {
            throw new CanonicalTableException("Canonical maximum id mismatch: metadata says "
                    + expectedMax + ", artifact has " + Collections.max(ids.keySet()));
        }
        if (ids.size() != expectedMax + 1) {
            throw new CanonicalTableException("Canonical ids are not contiguous 0-" + expectedMax);
        }

        TreeMap<String, Map<String, String>> defaults = parseDefaults(defaultBytes);
        if (!defaults.keySet().equals(schemaValues.keySet())) {
            Set<String> missing = new TreeSet<>(schemaValues.keySet());
            missing.removeAll(defaults.keySet());
            Set<String> extra = new TreeSet<>(defaults.keySet());
            extra.removeAll(schemaValues.keySet());
            throw new CanonicalTableException("Canonical defaults do not match blocks; missing="
                    + missing + ", extra=" + extra);
        }

        TreeMap<String, CanonicalBlockSchema> schemas = new TreeMap<>();
        for (Map.Entry<String, TreeMap<String, TreeSet<String>>> entry : schemaValues.entrySet()) {
            String block = entry.getKey();
            Map<String, Set<String>> properties = new TreeMap<>();
            for (Map.Entry<String, TreeSet<String>> property : entry.getValue().entrySet()) {
                properties.put(property.getKey(), Collections.unmodifiableSet(property.getValue()));
            }

            CanonicalBlockSchema schema;
            try {
                schema = new CanonicalBlockSchema(block, properties, defaults.get(block));
            } catch (IllegalArgumentException e) {
                throw new CanonicalTableException("Invalid canonical schema for " + block, e);
            }
            if (schema.stateCount() != blockStateCounts.get(block)) {
                throw new CanonicalTableException("Canonical block " + block + " is incomplete: schema implies "
                        + schema.stateCount() + " states, artifact has " + blockStateCounts.get(block));
            }
            if (!exact.containsKey(new BlockStateIdentifier(block, schema.defaults()))) {
                throw new CanonicalTableException("Default state of canonical block " + block + " is absent");
            }
            schemas.put(block, schema);
        }

        CanonicalTableMetadata metadata = new CanonicalTableMetadata(
                referenceVersion,
                dataVersion,
                meta.get("sha1"),
                expectedBlocks,
                expectedStates,
                expectedMin,
                expectedMax,
                expectedTableHash,
                expectedDefaultsHash
        );
        return new CanonicalTable(metadata, exact, schemas);
    }

    private static TreeMap<String, Map<String, String>> parseDefaults(byte[] defaultBytes) {
        TreeMap<String, Map<String, String>> defaults = new TreeMap<>();
        List<String> lines = readNonEmptyLines(defaultBytes, "canonical defaults");
        for (int lineNumber = 0; lineNumber < lines.size(); lineNumber++) {
            String line = lines.get(lineNumber);
            int tab = line.indexOf('\t');
            String block = tab < 0 ? line : line.substring(0, tab);
            String body = tab < 0 ? "" : line.substring(tab + 1);

            BlockStateIdentifier state;
            try {
                state = BlockStateIdentifier.ofParts(block, body.isEmpty()
                        ? List.of()
                        : Arrays.asList(body.split("\\|", -1)));
            } catch (IllegalArgumentException e) {
                throw new CanonicalTableException("Invalid canonical default on line " + (lineNumber + 1), e);
            }

            if (defaults.put(state.block(), state.properties()) != null) {
                throw new CanonicalTableException("Duplicate canonical defaults for block " + state.block());
            }
        }
        return defaults;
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
                    throw new CanonicalTableException("Malformed canonical metadata line " + lineNumber);
                }
                String key = trimmed.substring(0, equals).trim();
                String value = trimmed.substring(equals + 1).trim();
                if (result.put(key, value) != null) {
                    throw new CanonicalTableException("Duplicate canonical metadata key " + key);
                }
            }
        } catch (IOException e) {
            throw new CanonicalTableException("Could not read canonical metadata", e);
        }

        if (!result.keySet().equals(META_KEYS)) {
            Set<String> missing = new TreeSet<>(META_KEYS);
            missing.removeAll(result.keySet());
            Set<String> extra = new TreeSet<>(result.keySet());
            extra.removeAll(META_KEYS);
            throw new CanonicalTableException("Canonical metadata keys mismatch; missing="
                    + missing + ", extra=" + extra);
        }
        return result;
    }

    private static int parseInt(Map<String, String> meta, String key) {
        try {
            return Integer.parseInt(meta.get(key));
        } catch (NumberFormatException e) {
            throw new CanonicalTableException("Invalid numeric canonical metadata value for " + key, e);
        }
    }

    private static void requireSha1(String value, String key) {
        if (value == null || !value.matches("[0-9a-fA-F]{40}")) {
            throw new CanonicalTableException("Invalid " + key + " in canonical metadata");
        }
    }

    private static String requireSha256(String value, String key) {
        if (value == null || !value.matches("[0-9a-fA-F]{64}")) {
            throw new CanonicalTableException("Invalid " + key + " in canonical metadata");
        }
        return value.toLowerCase(Locale.ROOT);
    }

    private static byte[] gunzip(InputStream input) throws IOException {
        try (GZIPInputStream gzip = new GZIPInputStream(input)) {
            return gzip.readAllBytes();
        }
    }

    private static List<String> readNonEmptyLines(byte[] bytes, String what) {
        String text = new String(bytes, StandardCharsets.UTF_8);
        String[] lines = text.split("\n", -1);
        int end = lines.length;
        while (end > 0 && lines[end - 1].isEmpty()) {
            end--;
        }

        List<String> result = new ArrayList<>(end);
        for (int i = 0; i < end; i++) {
            String line = lines[i];
            if (line.endsWith("\r")) {
                line = line.substring(0, line.length() - 1);
            }
            if (line.isEmpty()) {
                throw new CanonicalTableException("Blank line " + (i + 1) + " in " + what);
            }
            result.add(line);
        }
        return result;
    }

    private static String sha256(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder result = new StringBuilder(digest.length * 2);
            for (byte value : digest) {
                result.append(String.format("%02x", value));
            }
            return result.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    private static InputStream open(String resource) {
        InputStream input = CanonicalTableLoader.class.getResourceAsStream(resource);
        if (input == null) {
            throw new CanonicalTableException("Missing canonical table resource " + resource);
        }
        return input;
    }
}
