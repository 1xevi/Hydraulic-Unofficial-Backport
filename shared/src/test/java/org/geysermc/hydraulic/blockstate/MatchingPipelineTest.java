package org.geysermc.hydraulic.blockstate;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.geysermc.hydraulic.blockstate.OfflineTestSupport.defaultEntry;
import static org.geysermc.hydraulic.blockstate.OfflineTestSupport.source;
import static org.geysermc.hydraulic.blockstate.OfflineTestSupport.state;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MatchingPipelineTest {

    private static CanonicalTable testBlockTable() {
        return OfflineTestSupport.canonicalTable(
                List.of(
                        state(0, "minecraft:test_block|mode=a"),
                        state(1, "minecraft:test_block|mode=b")
                ),
                List.of(defaultEntry("minecraft:test_block", "mode=a"))
        );
    }

    private static CanonicalTable ironChainTable() {
        return OfflineTestSupport.canonicalTable(
                List.of(
                        state(0, "minecraft:iron_chain|axis=x|waterlogged=true"),
                        state(1, "minecraft:iron_chain|axis=x|waterlogged=false"),
                        state(2, "minecraft:iron_chain|axis=y|waterlogged=true"),
                        state(3, "minecraft:iron_chain|axis=y|waterlogged=false")
                ),
                List.of(defaultEntry("minecraft:iron_chain", "axis=x|waterlogged=true"))
        );
    }

    @Test
    void exactMatchUsesCanonicalId() {
        MatchReport report = new OfflineMatchEngine(testBlockTable(), LossyProjectionAllowlist.empty())
                .run(source("1.21.1", List.of(state(0, "minecraft:test_block|mode=a"))));

        assertEquals(1, report.count(MatchOrigin.OFFICIAL_EXACT));
        assertEquals(0, report.allocatedCount());
        MatchRecord record = report.records().get(0);
        assertEquals(0, record.assignedId());
        assertEquals(MatchMethod.EXACT, record.method());
        assertEquals("minecraft:test_block", record.targetBlock());
    }

    @Test
    void defaultProjectionRecoversAbsentProperties() {
        MatchReport report = new OfflineMatchEngine(testBlockTable(), LossyProjectionAllowlist.empty())
                .run(source("1.21.1", List.of(state(0, "minecraft:test_block"))));

        assertEquals(1, report.count(MatchOrigin.OFFICIAL_RECOVERED));
        assertEquals(0, report.allocatedCount());
        MatchRecord record = report.records().get(0);
        assertEquals(0, record.assignedId());
        assertEquals(MatchMethod.DEFAULT_PROJECTION, record.method());
        assertEquals("a", record.javaProperties().get("mode"));
        assertTrue(record.droppedProperties().isEmpty());
    }

    @Test
    void exactMatchBeatsDefaultProjectionAtTheSameCanonicalId() {
        MatchReport report = new OfflineMatchEngine(testBlockTable(), LossyProjectionAllowlist.empty())
                .run(source("1.21.1", List.of(
                        state(0, "minecraft:test_block|mode=a"),
                        state(1, "minecraft:test_block")
                )));

        assertEquals(1, report.count(MatchOrigin.OFFICIAL_EXACT));
        assertEquals(0, report.count(MatchOrigin.OFFICIAL_RECOVERED));
        assertEquals(1, report.count(MatchOrigin.VANILLA_EXTENSION));
        assertEquals(1, report.aliases().size());

        AliasRecord alias = report.aliases().get(0);
        assertEquals(0, alias.canonicalId());
        assertEquals(0, alias.winnerSourceId());
        assertEquals(1, alias.loserSourceId());

        MatchRecord extension = report.records().stream()
                .filter(record -> record.origin() == MatchOrigin.VANILLA_EXTENSION)
                .findFirst()
                .orElseThrow();
        assertEquals(2, extension.assignedId());
        assertEquals(MatchMethod.EXTENSION, extension.method());
        assertTrue(extension.javaProperties().isEmpty());
    }

    @Test
    void forwardRenameMatchesIronChain() {
        MatchReport report = new OfflineMatchEngine(ironChainTable(), LossyProjectionAllowlist.empty())
                .run(source("1.21.1", List.of(
                        state(0, "minecraft:chain|axis=y|waterlogged=false")
                )));

        assertEquals(1, report.count(MatchOrigin.OFFICIAL_RENAMED));
        MatchRecord record = report.records().get(0);
        assertEquals(3, record.assignedId());
        assertEquals("minecraft:iron_chain", record.targetBlock());
        assertEquals(MatchMethod.RENAME_EXACT, record.method());
        assertEquals("minecraft:chain[axis=y,waterlogged=false]", record.sourceIdentifier());
    }

    @Test
    void defaultProjectionBeatsRename() {
        MatchReport report = new OfflineMatchEngine(ironChainTable(), LossyProjectionAllowlist.empty())
                .run(source("1.21.1", List.of(
                        state(0, "minecraft:iron_chain|axis=x"),
                        state(1, "minecraft:chain|axis=x|waterlogged=true")
                )));

        assertEquals(1, report.count(MatchOrigin.OFFICIAL_RECOVERED));
        assertEquals(0, report.count(MatchOrigin.OFFICIAL_RENAMED));
        assertEquals(1, report.count(MatchOrigin.CUSTOM));
        assertEquals(1, report.aliases().size());
        assertEquals("rename conflict", report.aliases().get(0).reason());

        MatchRecord custom = report.records().stream()
                .filter(record -> record.origin() == MatchOrigin.CUSTOM)
                .findFirst()
                .orElseThrow();
        assertEquals("minecraft:chain", custom.targetBlock());
        assertEquals(4, custom.assignedId());
        assertEquals(MatchMethod.CUSTOM, custom.method());
    }

    @Test
    void unknownStateOfCanonicalBlockBecomesExtension() {
        MatchReport report = new OfflineMatchEngine(testBlockTable(), LossyProjectionAllowlist.empty())
                .run(source("1.21.1", List.of(
                        state(0, "minecraft:test_block|mode=c")
                )));

        assertEquals(1, report.count(MatchOrigin.VANILLA_EXTENSION));
        MatchRecord record = report.records().get(0);
        assertEquals(2, record.assignedId());
        assertEquals(MatchMethod.EXTENSION, record.method());
        assertEquals("c", record.javaProperties().get("mode"));
    }

    @Test
    void unknownBlockBecomesCustom() {
        MatchReport report = new OfflineMatchEngine(testBlockTable(), LossyProjectionAllowlist.empty())
                .run(source("1.21.1", List.of(
                        state(0, "minecraft:mod_block|a=b")
                )));

        assertEquals(1, report.count(MatchOrigin.CUSTOM));
        MatchRecord record = report.records().get(0);
        assertEquals(2, record.assignedId());
        assertEquals(MatchMethod.CUSTOM, record.method());
        assertEquals("minecraft:mod_block", record.targetBlock());
    }

    @Test
    void duplicateExactSourceStatesFailClosed() {
        assertThrows(IllegalStateException.class, () ->
                new OfflineMatchEngine(testBlockTable(), LossyProjectionAllowlist.empty())
                        .run(source("1.21.1", List.of(
                                state(0, "minecraft:test_block|mode=a"),
                                state(1, "minecraft:test_block|mode=a")
                        ))));
    }

    @Test
    void reportHasNoDuplicateCanonicalIdsAndNoAllocatorCollisions() {
        MatchReport report = new OfflineMatchEngine(testBlockTable(), LossyProjectionAllowlist.empty())
                .run(source("1.21.1", List.of(
                        state(0, "minecraft:test_block|mode=a"),
                        state(1, "minecraft:test_block|mode=c"),
                        state(2, "minecraft:mod_block|a=b")
                )));

        assertEquals(3, report.total());
        assertEquals(1, report.canonicalIdsClaimed());
        assertEquals(2, report.allocatedCount());
        assertEquals(2, report.allocatedFirstId());
        assertEquals(3, report.allocatedLastId());
        assertFalse(report.toJson(1).isBlank());
        assertNotNull(report.aliases());
    }
}
