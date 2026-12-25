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
 * Offline source registry backed by a gzip-compressed TSV data-generator report.
 */
public final class TsvSourceBlockStateRegistry implements SourceBlockStateRegistry {
    private static final Set<String> META_KEYS = Set.of(
            "sourceVersion", "dataVersion", "sha1", "blockCount", "stateCount",
            "minId", "maxId", "tableSha256"
    );

    private final SourceRegistryMetadata metadata;
    private final List<SourceBlockState> states;
    private final Set<String> blocks;
    private final Map<String, Set<String>> declaredProperties;

    private TsvSourceBlockStateRegistry(SourceRegistryMetadata metadata, List<SourceBlockState> states) {
        this.metadata = metadata;
        this.states = List.copyOf(states);

        TreeSet<String> blockSet = new TreeSet<>();
        TreeMap<String, Set<String>> properties = new TreeMap<>();
        for (SourceBlockState state : states) {
            blockSet.add(state.block());
            properties.computeIfAbsent(state.block(), block -> new TreeSet<>())
                    .addAll(state.sourceProperties().keySet());
        }
        this.blocks = Collections.unmodifiableSet(blockSet);
        TreeMap<String, Set<String>> immutableProperties = new TreeMap<>();
        properties.forEach((block, values) -> immutableProperties.put(block, Collections.unmodifiableSet(values)));
        this.declaredProperties = Collections.unmodifiableMap(immutableProperties);
    }

    public static TsvSourceBlockStateRegistry load(InputStream tableGz, InputStream metaIn) {
        Objects.requireNonNull(tableGz, "tableGz");
        Objects.requireNonNull(metaIn, "metaIn");
        try {
            byte[] tableBytes = gunzip(tableGz);
            String metaText = new String(metaIn.readAllBytes(), StandardCharsets.UTF_8);
            return load(tableBytes, metaText);
        } catch (IOException e) {
            throw new SourceRegistryException("Could not read the source registry", e);
        }
    }

    public static TsvSourceBlockStateRegistry load(byte[] tableBytes, String metaText) {
        Objects.requireNonNull(tableBytes, "tableBytes");
        Objects.requireNonNull(metaText, "metaText");

        Map<String, String> meta = parseMeta(metaText);
        String sourceVersion = meta.get("sourceVersion");
        if (sourceVersion.isBlank()) {
            throw new SourceRegistryException("Blank sourceVersion");
        }
        int dataVersion = parseInt(meta, "dataVersion");
        if (dataVersion <= 0) {
            throw new SourceRegistryException("Invalid source dataVersion " + dataVersion);
        }
        requireSha1(meta.get("sha1"));
        String expectedHash = requireSha256(meta.get("tableSha256"));
        String actualHash = sha256(tableBytes);
        if (!expectedHash.equals(actualHash)) {
            throw new SourceRegistryException("Source registry hash mismatch: metadata says "
                    + expectedHash + ", artifact is " + actualHash);
        }

        TreeMap<Integer, SourceBlockState> byId = new TreeMap<>();
        HashMap<BlockStateIdentifier, Integer> stateIds = new HashMap<>();
        TreeMap<String, Integer> blockCounts = new TreeMap<>();

        List<String> lines = readNonEmptyLines(tableBytes);
        for (int lineNumber = 0; lineNumber < lines.size(); lineNumber++) {
            String line = lines.get(lineNumber);
            int tab = line.indexOf('\t');
            if (tab <= 0 || tab == line.length() - 1) {
                throw new SourceRegistryException("Malformed source registry line " + (lineNumber + 1));
            }

            int id;
            try {
                id = Integer.parseInt(line.substring(0, tab).trim());
            } catch (NumberFormatException e) {
                throw new SourceRegistryException("Invalid id on source registry line " + (lineNumber + 1), e);
            }

            String body = line.substring(tab + 1);
            String[] parts = body.split("\\|", -1);
            BlockStateIdentifier state;
            try {
                state = BlockStateIdentifier.ofParts(parts[0], Arrays.asList(parts).subList(1, parts.length));
            } catch (IllegalArgumentException e) {
                throw new SourceRegistryException("Invalid source state on line " + (lineNumber + 1), e);
            }

            SourceBlockState source = new SourceBlockState(id, state);
            if (byId.putIfAbsent(id, source) != null) {
                throw new SourceRegistryException("Duplicate source id " + id);
            }
            if (stateIds.putIfAbsent(state, id) != null) {
                throw new SourceRegistryException("Duplicate source state " + state.rawIdentifier());
            }
            blockCounts.merge(state.block(), 1, Integer::sum);
        }

        if (byId.isEmpty()) {
            throw new SourceRegistryException("Source registry is empty");
        }

        int expectedBlocks = parseInt(meta, "blockCount");
        int expectedStates = parseInt(meta, "stateCount");
        int expectedMin = parseInt(meta, "minId");
        int expectedMax = parseInt(meta, "maxId");

        List<SourceBlockState> states = new ArrayList<>(byId.values());
        if (states.size() != expectedStates) {
            throw new SourceRegistryException("Source state count mismatch: metadata says "
                    + expectedStates + ", artifact has " + states.size());
        }
        if (blockCounts.size() != expectedBlocks) {
            throw new SourceRegistryException("Source block count mismatch: metadata says "
                    + expectedBlocks + ", artifact has " + blockCounts.size());
        }
        if (states.get(0).sourceId() != expectedMin || states.get(states.size() - 1).sourceId() != expectedMax) {
            throw new SourceRegistryException("Source id range mismatch: metadata says "
                    + expectedMin + "-" + expectedMax);
        }

        SourceRegistryMetadata metadata = new SourceRegistryMetadata(
                sourceVersion,
                dataVersion,
                meta.get("sha1"),
                expectedBlocks,
                expectedStates,
                expectedMin,
                expectedMax,
                expectedHash
        );
        return new TsvSourceBlockStateRegistry(metadata, states);
    }

    @Override
    public SourceRegistryMetadata metadata() {
        return metadata;
    }

    @Override
    public List<SourceBlockState> states() {
        return states;
    }

    @Override
    public Set<String> blocks() {
        return blocks;
    }

    @Override
    public Map<String, Set<String>> declaredProperties() {
        return declaredProperties;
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
                    throw new SourceRegistryException("Malformed source metadata line " + lineNumber);
                }
                String key = trimmed.substring(0, equals).trim();
                String value = trimmed.substring(equals + 1).trim();
                if (result.put(key, value) != null) {
                    throw new SourceRegistryException("Duplicate source metadata key " + key);
                }
            }
        } catch (IOException e) {
            throw new SourceRegistryException("Could not read source metadata", e);
        }

        if (!result.keySet().equals(META_KEYS)) {
            Set<String> missing = new TreeSet<>(META_KEYS);
            missing.removeAll(result.keySet());
            Set<String> extra = new TreeSet<>(result.keySet());
            extra.removeAll(META_KEYS);
            throw new SourceRegistryException("Source metadata keys mismatch; missing="
                    + missing + ", extra=" + extra);
        }
        return result;
    }

    private static int parseInt(Map<String, String> meta, String key) {
        try {
            return Integer.parseInt(meta.get(key));
        } catch (NumberFormatException e) {
            throw new SourceRegistryException("Invalid numeric source metadata value for " + key, e);
        }
    }

    private static void requireSha1(String value) {
        if (value == null || !value.matches("[0-9a-fA-F]{40}")) {
            throw new SourceRegistryException("Invalid sha1 in source metadata");
        }
    }

    private static String requireSha256(String value) {
        if (value == null || !value.matches("[0-9a-fA-F]{64}")) {
            throw new SourceRegistryException("Invalid tableSha256 in source metadata");
        }
        return value.toLowerCase(Locale.ROOT);
    }

    private static byte[] gunzip(InputStream input) throws IOException {
        try (GZIPInputStream gzip = new GZIPInputStream(input)) {
            return gzip.readAllBytes();
        }
    }

    private static List<String> readNonEmptyLines(byte[] bytes) {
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
                throw new SourceRegistryException("Blank line " + (i + 1) + " in source registry");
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
}
