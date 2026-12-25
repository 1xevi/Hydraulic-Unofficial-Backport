package org.geysermc.hydraulic.blockstate;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.geysermc.hydraulic.blockstate.OfflineTestSupport.defaultEntry;
import static org.geysermc.hydraulic.blockstate.OfflineTestSupport.source;
import static org.geysermc.hydraulic.blockstate.OfflineTestSupport.state;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DefaultProjectionConflictTest {

    private static CanonicalTable table() {
        return OfflineTestSupport.canonicalTable(
                List.of(state(0, "minecraft:test_block|mode=a|powered=false|lit=false")),
                List.of(defaultEntry("minecraft:test_block", "mode=a|powered=false|lit=false"))
        );
    }

    @Test
    void nonInjectiveDefaultProjectionKeepsLexicographicallySmallestIdentifier() {
        List<String> states = List.of(
                state(0, "minecraft:test_block|mode=a"),
                state(1, "minecraft:test_block|powered=false")
        );

        MatchReport report = new OfflineMatchEngine(table(), LossyProjectionAllowlist.empty())
                .run(source("1.21.1", states));

        assertEquals(1, report.count(MatchOrigin.OFFICIAL_RECOVERED));
        assertEquals(1, report.count(MatchOrigin.VANILLA_EXTENSION));
        assertEquals(1, report.aliases().size());
        assertEquals(0, report.lossyAliasCount());
        assertEquals(1, report.allocatedAliasCount());

        AliasRecord alias = report.aliases().get(0);
        assertEquals(0, alias.canonicalId());
        assertEquals(0, alias.winnerSourceId());
        assertEquals(1, alias.loserSourceId());
        assertTrue(alias.winner().startsWith("minecraft:test_block[mode=a"));

        MatchRecord recovered = report.records().stream()
                .filter(record -> record.origin() == MatchOrigin.OFFICIAL_RECOVERED)
                .findFirst()
                .orElseThrow();
        assertEquals(0, recovered.source().sourceId());
        assertEquals(0, recovered.assignedId());
        assertEquals("false", recovered.javaProperties().get("powered"));
        assertEquals("false", recovered.javaProperties().get("lit"));
        assertTrue(recovered.droppedProperties().isEmpty());

        MatchRecord extension = report.records().stream()
                .filter(record -> record.origin() == MatchOrigin.VANILLA_EXTENSION)
                .findFirst()
                .orElseThrow();
        assertEquals(1, extension.source().sourceId());
        assertEquals(1, extension.assignedId());
        assertEquals("false", extension.javaProperties().get("powered"));
    }

    @Test
    void allocationAndWinnerAreIndependentOfInputOrder() {
        List<String> forward = List.of(
                state(0, "minecraft:test_block|mode=a"),
                state(1, "minecraft:test_block|powered=false")
        );
        List<String> reversed = List.of(
                state(1, "minecraft:test_block|powered=false"),
                state(0, "minecraft:test_block|mode=a")
        );

        MatchReport first = new OfflineMatchEngine(table(), LossyProjectionAllowlist.empty())
                .run(source("1.21.1", forward));
        MatchReport second = new OfflineMatchEngine(table(), LossyProjectionAllowlist.empty())
                .run(source("1.21.1", reversed));

        assertEquals(first.aliases(), second.aliases());
        assertEquals(first.allocatedFirstId(), second.allocatedFirstId());
        assertEquals(first.allocatedLastId(), second.allocatedLastId());
        assertEquals(
                first.records().stream().filter(r -> r.origin() == MatchOrigin.OFFICIAL_RECOVERED)
                        .findFirst().orElseThrow().source().sourceId(),
                second.records().stream().filter(r -> r.origin() == MatchOrigin.OFFICIAL_RECOVERED)
                        .findFirst().orElseThrow().source().sourceId()
        );
    }
}
