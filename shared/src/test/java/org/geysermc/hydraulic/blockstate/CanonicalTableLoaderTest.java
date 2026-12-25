package org.geysermc.hydraulic.blockstate;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.geysermc.hydraulic.blockstate.OfflineTestSupport.defaultEntry;
import static org.geysermc.hydraulic.blockstate.OfflineTestSupport.state;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CanonicalTableLoaderTest {

    private static List<String> simpleStates() {
        return List.of(
                state(0, "minecraft:test_block|mode=a"),
                state(1, "minecraft:test_block|mode=b")
        );
    }

    @Test
    void bundledTableIsVerifiedAndComplete() {
        CanonicalTable table = CanonicalTableLoader.loadBundled();

        assertEquals("26.3", table.metadata().referenceVersion());
        assertEquals(5023, table.metadata().dataVersion());
        assertEquals(1286, table.metadata().blockCount());
        assertEquals(35723, table.metadata().stateCount());
        assertEquals(0, table.firstId());
        assertEquals(35722, table.lastId());
        assertEquals(35723, table.stateCount());
        assertEquals(3, table.schema("minecraft:oak_log").stateCount());
        assertEquals(6, table.schema("minecraft:iron_chain").stateCount());
        assertFalse(table.hasBlock("minecraft:chain"));
        assertEquals(1350, table.schema("minecraft:note_block").stateCount());
        assertTrue(table.schema("minecraft:note_block").values("instrument").contains("trumpet"));
    }

    @Test
    void rejectsWrongReferenceVersion() {
        assertThrows(CanonicalTableException.class, () ->
                OfflineTestSupport.canonicalTable(
                        simpleStates(),
                        List.of(defaultEntry("minecraft:test_block", "mode=a")),
                        Map.of("referenceVersion", "1.21.1")
                ));
    }

    @Test
    void rejectsTableHashMismatch() {
        assertThrows(CanonicalTableException.class, () ->
                OfflineTestSupport.canonicalTable(
                        simpleStates(),
                        List.of(defaultEntry("minecraft:test_block", "mode=a")),
                        Map.of("tableSha256", "0".repeat(64))
                ));
    }

    @Test
    void rejectsDefaultsHashMismatch() {
        assertThrows(CanonicalTableException.class, () ->
                OfflineTestSupport.canonicalTable(
                        simpleStates(),
                        List.of(defaultEntry("minecraft:test_block", "mode=a")),
                        Map.of("defaultsSha256", "0".repeat(64))
                ));
    }

    @Test
    void rejectsDuplicateState() {
        assertThrows(CanonicalTableException.class, () ->
                OfflineTestSupport.canonicalTable(
                        List.of(
                                state(0, "minecraft:test_block|mode=a"),
                                state(1, "minecraft:test_block|mode=a")
                        ),
                        List.of(defaultEntry("minecraft:test_block", "mode=a"))
                ));
    }

    @Test
    void rejectsDuplicateId() {
        assertThrows(CanonicalTableException.class, () ->
                OfflineTestSupport.canonicalTable(
                        List.of(
                                state(0, "minecraft:test_block|mode=a"),
                                state(0, "minecraft:test_block|mode=b")
                        ),
                        List.of(defaultEntry("minecraft:test_block", "mode=a"))
                ));
    }

    @Test
    void rejectsNonContiguousIds() {
        assertThrows(CanonicalTableException.class, () ->
                OfflineTestSupport.canonicalTable(
                        List.of(
                                state(0, "minecraft:test_block|mode=a"),
                                state(2, "minecraft:test_block|mode=b")
                        ),
                        List.of(defaultEntry("minecraft:test_block", "mode=a"))
                ));
    }

    @Test
    void rejectsMissingDefaults() {
        assertThrows(CanonicalTableException.class, () ->
                OfflineTestSupport.canonicalTable(simpleStates(), List.of()));
    }

    @Test
    void rejectsDefaultOutsideSchema() {
        assertThrows(CanonicalTableException.class, () ->
                OfflineTestSupport.canonicalTable(
                        simpleStates(),
                        List.of(defaultEntry("minecraft:test_block", "mode=c"))
                ));
    }

    @Test
    void rejectsStateCountThatDoesNotMatchMetadata() {
        assertThrows(CanonicalTableException.class, () ->
                OfflineTestSupport.canonicalTable(
                        simpleStates(),
                        List.of(defaultEntry("minecraft:test_block", "mode=a")),
                        Map.of("stateCount", "99")
                ));
    }

    @Test
    void rejectsBlockCountThatDoesNotMatchMetadata() {
        assertThrows(CanonicalTableException.class, () ->
                OfflineTestSupport.canonicalTable(
                        simpleStates(),
                        List.of(defaultEntry("minecraft:test_block", "mode=a")),
                        Map.of("blockCount", "2")
                ));
    }
}
