package org.geysermc.hydraulic.blockstate;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Loads the real NeoForge 1.21.1 runtime dump for the test pack.
 *
 * <p>The dump is not stored in this repository because it is a 68 MB generated artifact. The test
 * looks at {@code -Dhydraulic.runtimeDump=...} first and then at the recorded location. When the
 * dump is absent the class is skipped with an explicit message; it is never replaced by the
 * vanilla-only fixture. {@link SourceRegistryLoaderTest} continues to cover that fixture.</p>
 */
class RealRuntimeRegistryTest {
    private static final String DUMP_PROPERTY = "hydraulic.runtimeDump";
    private static final Path DEFAULT_DUMP =
            Path.of("D:/Repositories/blockstate-dump/results/blockstate-dump.tsv");

    private static NeoForgeRuntimeDumpSourceRegistry registry;

    @BeforeAll
    static void loadRealDump() {
        Path dump = runtimeDumpPath();
        Assumptions.assumeTrue(Files.isRegularFile(dump),
                "Real NeoForge runtime dump is unavailable at " + dump.toAbsolutePath()
                        + "; set -D" + DUMP_PROPERTY + "=/path/to/blockstate-dump.tsv");
        registry = NeoForgeRuntimeDumpSourceRegistry.load(dump);
    }

    private static Path runtimeDumpPath() {
        String configured = System.getProperty(DUMP_PROPERTY);
        return configured == null || configured.isBlank() ? DEFAULT_DUMP : Path.of(configured);
    }

    @Test
    void loadsVerifiedMetadata() {
        SourceRegistryMetadata metadata = registry.metadata();

        assertEquals(NeoForgeRuntimeDumpSourceRegistry.SOURCE_VERSION, metadata.sourceVersion());
        assertEquals(NeoForgeRuntimeDumpSourceRegistry.DATA_VERSION, metadata.dataVersion());
        assertEquals(NeoForgeRuntimeDumpSourceRegistry.SHA1, metadata.sha1());
        assertEquals(NeoForgeRuntimeDumpSourceRegistry.SHA256, metadata.tableSha256());
        assertEquals(6_901, metadata.blockCount());
        assertEquals(507_747, metadata.stateCount());
        assertEquals(0, metadata.minId());
        assertEquals(507_746, metadata.maxId());
    }

    @Test
    void loadsEveryStateInContiguousIdOrder() {
        List<SourceBlockState> states = registry.states();

        assertEquals(507_747, states.size());
        assertEquals(0, states.get(0).sourceId());
        assertEquals(507_746, states.get(states.size() - 1).sourceId());
        for (int id = 0; id < states.size(); id++) {
            assertEquals(id, states.get(id).sourceId());
        }
    }

    @Test
    void exposesNamespacesAndBlocks() {
        assertEquals(52, registry.namespaceCount());
        assertEquals(52, registry.namespaces().size());
        assertTrue(registry.namespaces().containsAll(
                Set.of("minecraft", "create", "quark", "aeronautics", "everycomp")));

        assertEquals(6_901, registry.blocks().size());
        assertTrue(registry.blocks().contains("minecraft:stone"));
        assertTrue(registry.blocks().contains("create:cogwheel"));

        assertEquals(Set.of("axis"), registry.declaredProperties().get("minecraft:oak_log"));
        assertEquals(Set.of(), registry.declaredProperties().get("minecraft:stone"));
    }

    @Test
    void parsesEveryPropertyCompletely() {
        long propertyEntries = 0;
        int emptyPropertyStates = 0;
        int maxProperties = 0;
        Set<BlockStateIdentifier> uniqueStates = new HashSet<>(registry.states().size());

        for (SourceBlockState state : registry.states()) {
            Map<String, String> properties = state.sourceProperties();
            assertNotNull(properties);
            assertTrue(uniqueStates.add(state.state()), "duplicate state " + state.state().rawIdentifier());

            int count = properties.size();
            propertyEntries += count;
            if (count == 0) {
                emptyPropertyStates++;
            }
            maxProperties = Math.max(maxProperties, count);
            properties.forEach((name, value) -> {
                assertFalse(name.isBlank(), "blank property name on " + state.state().rawIdentifier());
                assertFalse(value.isBlank(), "blank property value on " + state.state().rawIdentifier());
            });
        }

        assertEquals(3_222_574L, propertyEntries);
        assertEquals(1_369, emptyPropertyStates);
        assertEquals(10, maxProperties);
        assertEquals(registry.states().size(), uniqueStates.size());
    }

    @Test
    void wellKnownStatesParseCorrectly() {
        SourceBlockState air = registry.states().get(0);
        assertEquals("minecraft:air[]", air.state().rawIdentifier());
        assertEquals(Map.of(), air.state().properties());

        SourceBlockState stone = registry.states().get(1);
        assertEquals("minecraft:stone[]", stone.state().rawIdentifier());
        assertEquals(Map.of(), stone.state().properties());

        SourceBlockState oakLog = registry.states().get(130);
        assertEquals("minecraft:oak_log", oakLog.block());
        assertEquals(Map.of("axis", "x"), oakLog.state().properties());

        SourceBlockState noteBlock = registry.states().get(538);
        assertEquals("minecraft:note_block", noteBlock.block());
        assertEquals(Map.of("instrument", "harp", "note", "0", "powered", "true"),
                noteBlock.state().properties());
    }
}
