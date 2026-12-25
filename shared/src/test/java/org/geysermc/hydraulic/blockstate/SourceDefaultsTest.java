package org.geysermc.hydraulic.blockstate;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Locks the bundled verified source defaults and their provenance.
 *
 * <p>The sidecar is an export of {@code block.defaultBlockState()} from the live 1.21.1 runtime, not
 * an inference from ids or ordering. These tests also prove that each of the 19 source properties
 * missing from the 26.3 canonical schema has a verified default.</p>
 */
class SourceDefaultsTest {
    private static final String DEFAULTS_RESOURCE = "/hydraulic/blockstate/source/defaults_1_21_1.tsv";
    private static final String META_RESOURCE = "/hydraulic/blockstate/source/defaults_1_21_1.meta";

    @Test
    void bundledDefaultsMatchRecordedProvenance() {
        SourceDefaults defaults = SourceDefaultsLoader.loadBundled();

        assertEquals("1.21.1", defaults.sourceVersion());
        assertEquals(3955, defaults.dataVersion());
        assertEquals("21.1.264", defaults.loaderVersion());
        assertEquals(6_901, defaults.blockCount());
        assertEquals(507_747, defaults.stateCount());
        assertEquals(SourceDefaultsLoader.BUNDLED_SHA1, defaults.sha1());
        assertEquals(SourceDefaultsLoader.BUNDLED_TABLE_SHA256, defaults.tableSha256());
        assertEquals(NeoForgeRuntimeDumpSourceRegistry.SHA256, defaults.dumpSha256());
        assertEquals(6_901, defaults.defaults().size());
    }

    @Test
    void everyCanonicalExtraPropertyHasAVerifiedDefault() {
        SourceDefaults defaults = SourceDefaultsLoader.loadBundled();
        CanonicalTable table = CanonicalTableLoader.loadBundled();

        Map<String, Map<String, String>> expected = new LinkedHashMap<>();
        for (String block : new String[]{
                "minecraft:creeper_head", "minecraft:creeper_wall_head",
                "minecraft:dragon_head", "minecraft:dragon_wall_head",
                "minecraft:piglin_head", "minecraft:piglin_wall_head",
                "minecraft:player_head", "minecraft:player_wall_head",
                "minecraft:skeleton_skull", "minecraft:skeleton_wall_skull",
                "minecraft:wither_skeleton_skull", "minecraft:wither_skeleton_wall_skull",
                "minecraft:zombie_head", "minecraft:zombie_wall_head"
        }) {
            expected.put(block, Map.of("waterlogged", "false"));
        }
        expected.put("minecraft:spawner",
                Map.of("multiplayer_activated", "true", "multiplayer_placed", "false"));
        expected.put("minecraft:twisting_vines", Map.of("sporing", "false"));
        expected.put("minecraft:weeping_vines", Map.of("sporing", "false"));
        expected.put("minecraft:water_cauldron", Map.of("boiling", "false"));

        int extraPairs = 0;
        for (Map.Entry<String, Map<String, String>> entry : expected.entrySet()) {
            String block = entry.getKey();
            CanonicalBlockSchema schema = table.schema(block);
            assertNotNull(schema, "missing canonical schema for " + block);
            for (Map.Entry<String, String> property : entry.getValue().entrySet()) {
                assertFalse(schema.declares(property.getKey()),
                        block + " unexpectedly declares " + property.getKey() + " in 26.3");
                assertEquals(property.getValue(),
                        defaults.propertiesFor(block).get(property.getKey()),
                        "unverified default for " + block + " " + property.getKey());
                extraPairs++;
            }
        }
        assertEquals(19, extraPairs);
    }

    @Test
    void rejectsWrongSourceVersion() throws IOException {
        byte[] table = resourceBytes(DEFAULTS_RESOURCE);
        String meta = resourceText(META_RESOURCE).replace("sourceVersion=1.21.1", "sourceVersion=1.21.2");

        assertThrows(SourceRegistryException.class,
                () -> SourceDefaultsLoader.load(table, meta));
    }

    @Test
    void rejectsTamperedTableHash() throws IOException {
        byte[] table = resourceBytes(DEFAULTS_RESOURCE);
        String meta = resourceText(META_RESOURCE)
                .replaceAll("(?m)^sha1=.*$", "sha1=" + "0".repeat(40));

        assertThrows(SourceRegistryException.class,
                () -> SourceDefaultsLoader.load(table, meta));
    }

    @Test
    void rejectsCountMismatch() throws IOException {
        byte[] table = resourceBytes(DEFAULTS_RESOURCE);
        String meta = resourceText(META_RESOURCE)
                .replace("blockCount=6901", "blockCount=6900")
                .replace("defaultCount=6901", "defaultCount=6900")
                .replace("stateCount=507747", "stateCount=507746");

        // Re-sign the tampered table so the count check, not the hash check, is exercised.
        String resigned = rehash(table, meta);
        assertThrows(SourceRegistryException.class,
                () -> SourceDefaultsLoader.load(table, resigned));
    }

    @Test
    void rejectsDuplicatePropertyInSyntheticArtifact() {
        String badTable = "namespace\tblock\tdefault_state_id\tproperties\n"
                + "minecraft\ttest_block\t5\tmode=a,mode=b\n";
        byte[] bytes = badTable.getBytes(StandardCharsets.UTF_8);
        String meta = meta(bytes, 1, 1);

        assertThrows(SourceRegistryException.class,
                () -> SourceDefaultsLoader.load(bytes, meta));
    }

    @Test
    void acceptsValidSyntheticArtifact() {
        String table = "namespace\tblock\tdefault_state_id\tproperties\n"
                + "minecraft\ttest_block\t5\tmode=a,waterlogged=false\n";
        byte[] bytes = table.getBytes(StandardCharsets.UTF_8);

        SourceDefaults defaults = SourceDefaultsLoader.load(bytes, meta(bytes, 1, 1));
        assertEquals(Map.of("mode", "a", "waterlogged", "false"),
                defaults.propertiesFor("minecraft:test_block"));
        assertEquals(5, defaults.defaultFor("minecraft:test_block").stateId());
        assertTrue(defaults.defaults().containsKey("minecraft:test_block"));
    }

    private static String meta(byte[] table, int blockCount, int stateCount) {
        return "sourceVersion=1.21.1\n"
                + "dataVersion=3955\n"
                + "loaderVersion=21.1.264\n"
                + "blockCount=" + blockCount + "\n"
                + "stateCount=" + stateCount + "\n"
                + "defaultCount=" + blockCount + "\n"
                + "sha1=" + digestHex("SHA-1", table) + "\n"
                + "tableSha256=" + digestHex("SHA-256", table) + "\n"
                + "dumpSha256=" + "0".repeat(64) + "\n";
    }

    private static String rehash(byte[] table, String meta) {
        return meta.replaceAll("(?m)^sha1=.*$", "sha1=" + digestHex("SHA-1", table))
                .replaceAll("(?m)^tableSha256=.*$", "tableSha256=" + digestHex("SHA-256", table));
    }

    private static byte[] resourceBytes(String name) throws IOException {
        try (InputStream input = resource(name)) {
            return input.readAllBytes();
        }
    }

    private static String resourceText(String name) throws IOException {
        return new String(resourceBytes(name), StandardCharsets.UTF_8);
    }

    private static InputStream resource(String name) {
        InputStream input = SourceDefaultsTest.class.getResourceAsStream(name);
        assertNotNull(input, "missing resource " + name);
        return input;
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
            throw new IllegalStateException(e);
        }
    }
}
