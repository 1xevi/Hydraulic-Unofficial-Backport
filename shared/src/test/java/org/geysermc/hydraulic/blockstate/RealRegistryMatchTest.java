package org.geysermc.hydraulic.blockstate;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.util.Comparator;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * End-to-end Phase 1 check against the real 1.21.1 data-generator registry and the real 26.3 table.
 *
 * <p>The original brief expected 336 {@code OFFICIAL_RECOVERED} states for an empty allowlist.
 * That value could not be reproduced from the real registry: the only schema difference on shared
 * blocks is {@code note_block} gaining four trumpet instruments in 26.3, so every source state is
 * either exact or one of the six {@code chain -> iron_chain} renames. The assertions below record
 * the observed values rather than fabricating the 336 figure.</p>
 */
class RealRegistryMatchTest {
    private static MatchReport report;

    @org.junit.jupiter.api.BeforeAll
    static void loadAndMatch() throws IOException {
        CanonicalTable table = CanonicalTableLoader.loadBundled();
        try (InputStream states = RealRegistryMatchTest.class.getResourceAsStream(
                "/hydraulic/blockstate/source/blockstates_1_21_1.tsv.gz");
             InputStream meta = RealRegistryMatchTest.class.getResourceAsStream(
                     "/hydraulic/blockstate/source/registry_1_21_1.meta")) {
            assertNotNull(states);
            assertNotNull(meta);
            TsvSourceBlockStateRegistry registry = TsvSourceBlockStateRegistry.load(states, meta);
            report = new OfflineMatchEngine(table, LossyProjectionAllowlist.empty()).run(registry);
        }
    }

    @Test
    void emptyAllowlistMatchesEveryRealSourceState() {
        assertEquals(26678, report.count(MatchOrigin.OFFICIAL_EXACT));
        assertEquals(0, report.count(MatchOrigin.OFFICIAL_RECOVERED));
        assertEquals(6, report.count(MatchOrigin.OFFICIAL_RENAMED));
        assertEquals(0, report.count(MatchOrigin.OFFICIAL_LOSSY));
        assertEquals(0, report.count(MatchOrigin.VANILLA_EXTENSION));
        assertEquals(0, report.count(MatchOrigin.CUSTOM));
        assertEquals(26684, report.total());
        assertEquals(26684, report.canonicalIdsClaimed());
        assertEquals(0, report.allocatedCount());
        assertEquals(-1, report.allocatedFirstId());
        assertEquals(-1, report.allocatedLastId());
        assertTrue(report.aliases().isEmpty());
        assertTrue(report.degradations().isEmpty());
    }

    @Test
    void onlyChainIsRenamedToIronChain() {
        List<MatchRecord> renamed = report.records().stream()
                .filter(record -> record.origin() == MatchOrigin.OFFICIAL_RENAMED)
                .sorted(Comparator.comparingInt(MatchRecord::assignedId))
                .toList();

        assertEquals(6, renamed.size());
        assertEquals(List.of(9980, 9981, 9982, 9983, 9984, 9985),
                renamed.stream().map(MatchRecord::assignedId).toList());
        assertTrue(renamed.stream().allMatch(record -> record.targetBlock().equals("minecraft:iron_chain")));
        assertTrue(renamed.stream().allMatch(record -> record.method() == MatchMethod.RENAME_EXACT));
        assertTrue(renamed.stream().allMatch(record -> record.source().block().equals("minecraft:chain")));
    }

    @Test
    void reportJsonReflectsObservedCounts() {
        String json = report.toJson(1);
        assertTrue(json.contains("\"OFFICIAL_EXACT\": 26678"));
        assertTrue(json.contains("\"OFFICIAL_RECOVERED\": 0"));
        assertTrue(json.contains("\"OFFICIAL_RENAMED\": 6"));
        assertFalse(json.contains("\"VANILLA_EXTENSION\": 1"));
    }
}
