package org.geysermc.hydraulic.blockstate;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Fail-closed checks for the NeoForge dump adapter, using small in-memory artifacts.
 */
class NeoForgeRuntimeDumpIntegrityTest {
    private static final String HEADER = "namespace\tblock\tstate_id\tproperties\n";

    @Test
    void parsesMinimalDumpIncludingEmptyProperties() {
        byte[] dump = dump("minecraft\tstone\t0\t", "minecraft\toak_log\t1\taxis=x");

        NeoForgeRuntimeDumpSourceRegistry registry = NeoForgeRuntimeDumpSourceRegistry.load(
                dump, metadata(dump, 2, 2, 0, 1), 1);

        assertEquals(2, registry.states().size());
        assertEquals(Map.of(), registry.states().get(0).sourceProperties());
        assertEquals(Map.of("axis", "x"), registry.states().get(1).sourceProperties());
        assertEquals(2, registry.blocks().size());
        assertEquals(1, registry.namespaceCount());
    }

    @Test
    void rejectsSha256Mismatch() {
        byte[] dump = dump("minecraft\tstone\t0\t");
        SourceRegistryMetadata expected = metadata(dump, 1, 1, 0, 0, sha1(dump), "0".repeat(64));

        SourceRegistryException error = assertThrows(SourceRegistryException.class,
                () -> NeoForgeRuntimeDumpSourceRegistry.load(dump, expected, 1));
        assertTrue(error.getMessage().contains("SHA-256 mismatch"), error.getMessage());
    }

    @Test
    void rejectsDuplicateId() {
        byte[] dump = dump("minecraft\tstone\t0\t", "minecraft\tdirt\t0\t");

        SourceRegistryException error = assertThrows(SourceRegistryException.class,
                () -> NeoForgeRuntimeDumpSourceRegistry.load(dump, metadata(dump, 2, 2, 0, 1), 1));
        assertTrue(error.getMessage().contains("Duplicate source id 0"), error.getMessage());
    }

    @Test
    void rejectsDuplicateStateIdentifier() {
        byte[] dump = dump("minecraft\tstone\t0\t", "minecraft\tstone\t1\t");

        SourceRegistryException error = assertThrows(SourceRegistryException.class,
                () -> NeoForgeRuntimeDumpSourceRegistry.load(dump, metadata(dump, 1, 2, 0, 1), 1));
        assertTrue(error.getMessage().contains("Duplicate source state"), error.getMessage());
    }

    @Test
    void rejectsMissingIds() {
        byte[] dump = dump("minecraft\tstone\t0\t", "minecraft\tdirt\t2\t");

        SourceRegistryException error = assertThrows(SourceRegistryException.class,
                () -> NeoForgeRuntimeDumpSourceRegistry.load(dump, metadata(dump, 2, 3, 0, 2), 1));
        assertTrue(error.getMessage().contains("count mismatch"), error.getMessage());
    }

    @Test
    void rejectsMalformedProperty() {
        byte[] dump = dump("minecraft\toak_log\t0\taxis");

        SourceRegistryException error = assertThrows(SourceRegistryException.class,
                () -> NeoForgeRuntimeDumpSourceRegistry.load(dump, metadata(dump, 1, 1, 0, 0), 1));
        assertTrue(error.getMessage().contains("Malformed property"), error.getMessage());
    }

    @Test
    void rejectsDuplicateProperty() {
        byte[] dump = dump("minecraft\toak_log\t0\taxis=x,axis=y");

        SourceRegistryException error = assertThrows(SourceRegistryException.class,
                () -> NeoForgeRuntimeDumpSourceRegistry.load(dump, metadata(dump, 1, 1, 0, 0), 1));
        assertTrue(error.getMessage().contains("Duplicate property axis"), error.getMessage());
    }

    @Test
    void rejectsNamespaceCountMismatch() {
        byte[] dump = dump("minecraft\tstone\t0\t");

        SourceRegistryException error = assertThrows(SourceRegistryException.class,
                () -> NeoForgeRuntimeDumpSourceRegistry.load(dump, metadata(dump, 1, 1, 0, 0), 2));
        assertTrue(error.getMessage().contains("namespace count mismatch"), error.getMessage());
    }

    @Test
    void rejectsBlockCountMismatch() {
        byte[] dump = dump("minecraft\tstone\t0\t");

        SourceRegistryException error = assertThrows(SourceRegistryException.class,
                () -> NeoForgeRuntimeDumpSourceRegistry.load(dump, metadata(dump, 2, 1, 0, 0), 1));
        assertTrue(error.getMessage().contains("block count mismatch"), error.getMessage());
    }

    @Test
    void rejectsUnexpectedHeader() {
        byte[] dump = ("namespace\tblock\tstate\n" + "minecraft\tstone\t0\t\n")
                .getBytes(StandardCharsets.UTF_8);

        SourceRegistryException error = assertThrows(SourceRegistryException.class,
                () -> NeoForgeRuntimeDumpSourceRegistry.load(dump, metadata(dump, 1, 1, 0, 0), 1));
        assertTrue(error.getMessage().contains("Unexpected runtime dump header"), error.getMessage());
    }

    private static byte[] dump(String... rows) {
        StringBuilder text = new StringBuilder(HEADER);
        for (String row : rows) {
            text.append(row).append('\n');
        }
        return text.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static SourceRegistryMetadata metadata(byte[] dump, int blocks, int states, int min, int max) {
        return metadata(dump, blocks, states, min, max, sha1(dump), sha256(dump));
    }

    private static SourceRegistryMetadata metadata(byte[] dump,
                                                   int blocks,
                                                   int states,
                                                   int min,
                                                   int max,
                                                   String sha1,
                                                   String sha256) {
        return new SourceRegistryMetadata(
                NeoForgeRuntimeDumpSourceRegistry.SOURCE_VERSION,
                NeoForgeRuntimeDumpSourceRegistry.DATA_VERSION,
                sha1,
                blocks,
                states,
                min,
                max,
                sha256
        );
    }

    private static String sha1(byte[] bytes) {
        return digestHex("SHA-1", bytes);
    }

    private static String sha256(byte[] bytes) {
        return digestHex("SHA-256", bytes);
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
