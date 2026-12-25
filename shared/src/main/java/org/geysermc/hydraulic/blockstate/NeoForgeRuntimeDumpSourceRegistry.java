package org.geysermc.hydraulic.blockstate;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Read-only source registry backed by the NeoForge runtime block-state dump.
 *
 * <p>The dump is produced from a live 1.21.1 NeoForge server and is the authoritative source
 * registry for the real pack: it contains every state the game actually registered, including
 * modded blocks. Its format is
 * {@code namespace<TAB>block<TAB>state_id<TAB>properties}; blocks that declare no properties have
 * an empty fourth column.</p>
 *
 * <p>Loading is fail-closed. The artifact is hashed and then parsed into a bijective, contiguous
 * registry. Any hash mismatch, count mismatch, duplicate id or state, gap in the id range, bad
 * header or malformed property aborts loading; a partially valid registry is never returned.</p>
 */
public final class NeoForgeRuntimeDumpSourceRegistry implements SourceBlockStateRegistry {
    /** Minecraft version of the runtime that produced the verified dump. */
    public static final String SOURCE_VERSION = "1.21.1";

    /** Registry data version of {@link #SOURCE_VERSION}. */
    public static final int DATA_VERSION = 3955;

    /** SHA-1 of the verified dump. */
    public static final String SHA1 = "51eefdd462299613e028cf7906abb27f10e8577d";

    /** SHA-256 of the verified dump. */
    public static final String SHA256 = "6d987992a1d78bfb76d8aac4e5e6bb66f37452f6971b6d6a0ee1bb60e5847c0b";

    /** Distinct {@code namespace:block} identifiers in the verified dump. */
    public static final int BLOCK_COUNT = 6_901;

    /** Block states in the verified dump. */
    public static final int STATE_COUNT = 507_747;

    /** Distinct namespaces in the verified dump. */
    public static final int NAMESPACE_COUNT = 52;

    /** Lowest state id in the verified dump. */
    public static final int MIN_ID = 0;

    /** Highest state id in the verified dump. */
    public static final int MAX_ID = 507_746;

    private static final String HEADER = "namespace\tblock\tstate_id\tproperties";
    private static final int COLUMNS = 4;
    private static final String SHA1_PATTERN = "[0-9a-fA-F]{40}";
    private static final String SHA256_PATTERN = "[0-9a-fA-F]{64}";

    private static final SourceRegistryMetadata VERIFIED_METADATA = new SourceRegistryMetadata(
            SOURCE_VERSION,
            DATA_VERSION,
            SHA1,
            BLOCK_COUNT,
            STATE_COUNT,
            MIN_ID,
            MAX_ID,
            SHA256
    );

    private final SourceRegistryMetadata metadata;
    private final List<SourceBlockState> states;
    private final Set<String> blocks;
    private final Set<String> namespaces;
    private final Map<String, Set<String>> declaredProperties;

    private NeoForgeRuntimeDumpSourceRegistry(SourceRegistryMetadata metadata,
                                             List<SourceBlockState> states,
                                             Set<String> blocks,
                                             Set<String> namespaces) {
        this.metadata = metadata;
        this.states = List.copyOf(states);
        this.blocks = Collections.unmodifiableSet(new TreeSet<>(blocks));
        this.namespaces = Collections.unmodifiableSet(new TreeSet<>(namespaces));

        TreeMap<String, Set<String>> properties = new TreeMap<>();
        for (SourceBlockState state : states) {
            properties.computeIfAbsent(state.block(), block -> new TreeSet<>())
                    .addAll(state.sourceProperties().keySet());
        }
        TreeMap<String, Set<String>> immutableProperties = new TreeMap<>();
        properties.forEach((block, values) -> immutableProperties.put(block, Collections.unmodifiableSet(values)));
        this.declaredProperties = Collections.unmodifiableMap(immutableProperties);
    }

    /**
     * Loads and verifies the real NeoForge runtime dump.
     *
     * @throws SourceRegistryException if the file cannot be read or fails any integrity check
     */
    public static NeoForgeRuntimeDumpSourceRegistry load(Path dump) {
        Objects.requireNonNull(dump, "dump");
        try {
            return load(Files.readAllBytes(dump));
        } catch (IOException e) {
            throw new SourceRegistryException("Could not read the NeoForge runtime dump " + dump, e);
        }
    }

    /**
     * Loads and verifies a dump against the recorded provenance of the Phase 1 dataset.
     *
     * @throws SourceRegistryException if the artifact fails any integrity check
     */
    public static NeoForgeRuntimeDumpSourceRegistry load(byte[] dumpBytes) {
        return load(dumpBytes, VERIFIED_METADATA, NAMESPACE_COUNT);
    }

    /**
     * Parses a dump and verifies it against explicit expectations. Visible for tests that exercise
     * the fail-closed checks without a half-million-state fixture.
     */
    static NeoForgeRuntimeDumpSourceRegistry load(byte[] dumpBytes,
                                                  SourceRegistryMetadata expected,
                                                  int expectedNamespaceCount) {
        Objects.requireNonNull(dumpBytes, "dumpBytes");
        Objects.requireNonNull(expected, "expected");
        if (expectedNamespaceCount < 1) {
            throw new SourceRegistryException("Invalid expected namespace count " + expectedNamespaceCount);
        }

        verifyHash(dumpBytes, expected);

        int expectedStates = expected.stateCount();
        int expectedMin = expected.minId();
        int expectedMax = expected.maxId();
        if ((long) expectedMax - expectedMin + 1 != expectedStates) {
            throw new SourceRegistryException("Metadata id range " + expectedMin + "-" + expectedMax
                    + " does not describe " + expectedStates + " contiguous states");
        }

        SourceBlockState[] byId = new SourceBlockState[expectedStates];
        HashMap<BlockStateIdentifier, Integer> stateIds = new HashMap<>(Math.max(16, expectedStates));
        TreeSet<String> blockIds = new TreeSet<>();
        TreeSet<String> namespaces = new TreeSet<>();
        HashMap<String, String> stringPool = new HashMap<>();

        int lineNumber = 0;
        int parsedStates = 0;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new ByteArrayInputStream(dumpBytes), StandardCharsets.UTF_8))) {
            String header = reader.readLine();
            lineNumber++;
            if (header == null) {
                throw new SourceRegistryException("Runtime dump is empty");
            }
            if (header.startsWith("\uFEFF")) {
                header = header.substring(1);
            }
            if (!HEADER.equals(header)) {
                throw new SourceRegistryException("Unexpected runtime dump header: " + header);
            }

            String line;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                if (line.isEmpty()) {
                    throw new SourceRegistryException("Blank line " + lineNumber + " in runtime dump");
                }

                String[] columns = line.split("\t", -1);
                if (columns.length != COLUMNS) {
                    throw new SourceRegistryException("Malformed runtime dump line " + lineNumber
                            + ": expected " + COLUMNS + " columns, found " + columns.length);
                }

                String namespace = columns[0];
                String block = columns[1];
                String propertyText = columns[3];

                int id;
                try {
                    id = Integer.parseInt(columns[2]);
                } catch (NumberFormatException e) {
                    throw new SourceRegistryException("Invalid state id on runtime dump line " + lineNumber, e);
                }
                if (id < expectedMin || id > expectedMax) {
                    throw new SourceRegistryException("State id " + id + " on line " + lineNumber
                            + " is outside the expected range " + expectedMin + "-" + expectedMax);
                }

                String composed = namespace + ":" + block;
                String normalized = BlockStateIdentifier.normalizeBlock(composed);
                if (!composed.equals(normalized)) {
                    throw new SourceRegistryException("Non-canonical block identifier '" + composed
                            + "' on runtime dump line " + lineNumber);
                }
                String blockIdentifier = intern(stringPool, normalized);

                Map<String, String> properties = parseProperties(
                        propertyText, stringPool, lineNumber, blockIdentifier);
                BlockStateIdentifier identifier = new BlockStateIdentifier(blockIdentifier, properties);
                SourceBlockState source = new SourceBlockState(id, identifier);

                if (byId[id - expectedMin] != null) {
                    throw new SourceRegistryException("Duplicate source id " + id
                            + " on runtime dump line " + lineNumber);
                }
                byId[id - expectedMin] = source;
                if (stateIds.putIfAbsent(identifier, id) != null) {
                    throw new SourceRegistryException("Duplicate source state "
                            + identifier.rawIdentifier() + " on runtime dump line " + lineNumber);
                }

                blockIds.add(blockIdentifier);
                namespaces.add(namespace);
                parsedStates++;
            }
        } catch (IOException e) {
            throw new SourceRegistryException("Could not parse the NeoForge runtime dump", e);
        }

        if (parsedStates != expectedStates) {
            throw new SourceRegistryException("Source state count mismatch: metadata says "
                    + expectedStates + ", artifact has " + parsedStates);
        }
        for (int i = 0; i < byId.length; i++) {
            if (byId[i] == null) {
                throw new SourceRegistryException("Gap in source ids at " + (expectedMin + i));
            }
        }
        if (blockIds.size() != expected.blockCount()) {
            throw new SourceRegistryException("Source block count mismatch: metadata says "
                    + expected.blockCount() + ", artifact has " + blockIds.size());
        }
        if (namespaces.size() != expectedNamespaceCount) {
            throw new SourceRegistryException("Source namespace count mismatch: expected "
                    + expectedNamespaceCount + ", artifact has " + namespaces.size());
        }

        return new NeoForgeRuntimeDumpSourceRegistry(
                expected,
                new ArrayList<>(Arrays.asList(byId)),
                blockIds,
                namespaces
        );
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

    /**
     * Distinct namespaces present in the dump, sorted.
     */
    public Set<String> namespaces() {
        return namespaces;
    }

    /**
     * Number of distinct namespaces present in the dump.
     */
    public int namespaceCount() {
        return namespaces.size();
    }

    private static Map<String, String> parseProperties(String text,
                                                       Map<String, String> stringPool,
                                                       int lineNumber,
                                                       String block) {
        if (text.isEmpty()) {
            return Map.of();
        }

        TreeMap<String, String> properties = new TreeMap<>();
        for (String part : text.split(",", -1)) {
            int equals = part.indexOf('=');
            if (equals <= 0 || equals == part.length() - 1) {
                throw new SourceRegistryException("Malformed property '" + part + "' for "
                        + block + " on runtime dump line " + lineNumber);
            }
            String name = part.substring(0, equals).trim();
            String value = part.substring(equals + 1).trim();
            if (name.isEmpty() || value.isEmpty()) {
                throw new SourceRegistryException("Empty property name or value in '" + part
                        + "' for " + block + " on runtime dump line " + lineNumber);
            }
            if (properties.put(intern(stringPool, name), intern(stringPool, value)) != null) {
                throw new SourceRegistryException("Duplicate property " + name + " for "
                        + block + " on runtime dump line " + lineNumber);
            }
        }
        return properties;
    }

    private static String intern(Map<String, String> pool, String value) {
        String existing = pool.putIfAbsent(value, value);
        return existing == null ? value : existing;
    }

    private static void verifyHash(byte[] dumpBytes, SourceRegistryMetadata expected) {
        if (!expected.sha1().matches(SHA1_PATTERN)) {
            throw new SourceRegistryException("Invalid sha1 in runtime dump metadata");
        }
        if (!expected.tableSha256().matches(SHA256_PATTERN)) {
            throw new SourceRegistryException("Invalid tableSha256 in runtime dump metadata");
        }

        String actualSha1 = digestHex("SHA-1", dumpBytes);
        if (!expected.sha1().equalsIgnoreCase(actualSha1)) {
            throw new SourceRegistryException("Runtime dump SHA-1 mismatch: metadata says "
                    + expected.sha1() + ", artifact is " + actualSha1);
        }

        String actualSha256 = digestHex("SHA-256", dumpBytes);
        if (!expected.tableSha256().equalsIgnoreCase(actualSha256)) {
            throw new SourceRegistryException("Runtime dump SHA-256 mismatch: metadata says "
                    + expected.tableSha256() + ", artifact is " + actualSha256);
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
