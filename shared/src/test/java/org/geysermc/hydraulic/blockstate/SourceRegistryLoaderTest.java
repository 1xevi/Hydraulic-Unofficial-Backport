package org.geysermc.hydraulic.blockstate;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SourceRegistryLoaderTest {

    private static InputStream resource(String name) {
        InputStream input = SourceRegistryLoaderTest.class.getResourceAsStream(name);
        assertNotNull(input, "missing test resource " + name);
        return input;
    }

    @Test
    void realSourceRegistryLoadsAndValidates() {
        try (InputStream table = resource("/hydraulic/blockstate/source/blockstates_1_21_1.tsv.gz");
             InputStream meta = resource("/hydraulic/blockstate/source/registry_1_21_1.meta")) {
            TsvSourceBlockStateRegistry registry = TsvSourceBlockStateRegistry.load(table, meta);

            assertEquals("1.21.1", registry.metadata().sourceVersion());
            assertEquals(3955, registry.metadata().dataVersion());
            assertEquals(1060, registry.metadata().blockCount());
            assertEquals(26684, registry.metadata().stateCount());
            assertEquals(0, registry.metadata().minId());
            assertEquals(26683, registry.metadata().maxId());
            assertEquals(26684, registry.states().size());
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void rejectsSourceHashMismatch() throws IOException {
        String meta;
        try (InputStream metaInput = resource("/hydraulic/blockstate/source/registry_1_21_1.meta")) {
            meta = new String(metaInput.readAllBytes(), StandardCharsets.UTF_8);
        }
        String broken = meta.replaceAll("(?m)^tableSha256=.*$", "tableSha256=" + "0".repeat(64));

        try (InputStream table = resource("/hydraulic/blockstate/source/blockstates_1_21_1.tsv.gz")) {
            assertThrows(SourceRegistryException.class, () ->
                    TsvSourceBlockStateRegistry.load(
                            table,
                            new ByteArrayInputStream(broken.getBytes(StandardCharsets.UTF_8))
                    ));
        }
    }

    @Test
    void rejectsUnsupportedSourceVersionAtRunTime() {
        CanonicalTable table = OfflineTestSupport.canonicalTable(
                java.util.List.of(OfflineTestSupport.state(0, "minecraft:test_block|mode=a")),
                java.util.List.of(OfflineTestSupport.defaultEntry("minecraft:test_block", "mode=a"))
        );
        OfflineTestSupport.InMemorySourceRegistry registry = OfflineTestSupport.source(
                "26.3",
                java.util.List.of(OfflineTestSupport.state(0, "minecraft:test_block|mode=a"))
        );

        assertThrows(VersionMismatchException.class, () ->
                new OfflineMatchEngine(table, LossyProjectionAllowlist.empty()).run(registry));
    }
}
