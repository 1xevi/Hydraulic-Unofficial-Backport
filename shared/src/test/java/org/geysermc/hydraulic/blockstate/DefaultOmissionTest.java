package org.geysermc.hydraulic.blockstate;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.geysermc.hydraulic.blockstate.OfflineTestSupport.defaultEntry;
import static org.geysermc.hydraulic.blockstate.OfflineTestSupport.source;
import static org.geysermc.hydraulic.blockstate.OfflineTestSupport.state;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Synthetic coverage for verified-default omission.
 *
 * <p>Omission is not a lossy allowlist: the property is absent from the canonical schema and must
 * equal the block's verified {@code defaultBlockState()} value. Non-default values stay extensions,
 * unknown properties are never discarded, and the original source property map is always kept.</p>
 */
class DefaultOmissionTest {
    private static final String BLOCK = "minecraft:test_head";

    private static CanonicalTable table() {
        return OfflineTestSupport.canonicalTable(
                List.of(
                        state(0, BLOCK + "|powered=false|rotation=0"),
                        state(1, BLOCK + "|powered=false|rotation=1")
                ),
                List.of(defaultEntry(BLOCK, "powered=false|rotation=0"))
        );
    }

    private static SourceDefaults defaults() {
        return SourceDefaults.of("1.21.1", 3955, Map.of(
                BLOCK, Map.of("powered", "false", "rotation", "0", "waterlogged", "false")
        ));
    }

    private static OfflineTestSupport.InMemorySourceRegistry sourceRegistry() {
        return source(
                "1.21.1",
                List.of(
                        state(10, BLOCK + "|powered=false|rotation=0|waterlogged=false"),
                        state(11, BLOCK + "|powered=false|rotation=0|waterlogged=true"),
                        state(12, BLOCK + "|powered=true|rotation=0|waterlogged=false"),
                        state(13, BLOCK + "|powered=false|rotation=0|mystery=x"),
                        state(14, BLOCK + "|rotation=1|waterlogged=false")
                )
        );
    }

    @Test
    void omittedVerifiedDefaultRecoversCanonicalState() {
        MatchReport report = new OfflineMatchEngine(table(), LossyProjectionAllowlist.empty(), defaults())
                .run(sourceRegistry());
        MatchRecord record = record(report, 10);

        assertEquals(MatchOrigin.OFFICIAL_RECOVERED, record.origin());
        assertEquals(MatchMethod.DEFAULT_OMISSION, record.method());
        assertEquals(0, record.assignedId());
        assertTrue(record.usesCanonicalId());
        assertEquals(Map.of("powered", "false", "rotation", "0", "waterlogged", "false"),
                record.sourceProperties());
        assertEquals(Map.of("powered", "false", "rotation", "0"), record.javaProperties());
        assertEquals(Map.of("waterlogged", "false"), record.defaultOmittedProperties());
        assertTrue(record.droppedProperties().isEmpty());
    }

    @Test
    void omissionAlsoFeedsOrdinaryDefaultFilling() {
        MatchReport report = new OfflineMatchEngine(table(), LossyProjectionAllowlist.empty(), defaults())
                .run(sourceRegistry());
        MatchRecord record = record(report, 14);

        assertEquals(MatchMethod.DEFAULT_OMISSION, record.method());
        assertEquals(1, record.assignedId());
        assertEquals(Map.of("waterlogged", "false"), record.defaultOmittedProperties());
        assertEquals(Map.of("powered", "false", "rotation", "1"), record.javaProperties());
    }

    @Test
    void nonDefaultAndUnknownPropertiesRemainExtensions() {
        MatchReport report = new OfflineMatchEngine(table(), LossyProjectionAllowlist.empty(), defaults())
                .run(sourceRegistry());

        MatchRecord nonDefault = record(report, 11);
        assertEquals(MatchMethod.EXTENSION, nonDefault.method());
        assertEquals(MatchOrigin.VANILLA_EXTENSION, nonDefault.origin());
        assertEquals("true", nonDefault.javaProperties().get("waterlogged"));
        assertTrue(nonDefault.defaultOmittedProperties().isEmpty());

        MatchRecord unknown = record(report, 13);
        assertEquals(MatchMethod.EXTENSION, unknown.method());
        assertEquals("x", unknown.javaProperties().get("mystery"));
        assertTrue(unknown.defaultOmittedProperties().isEmpty());
    }

    @Test
    void emptyDefaultsDisableOmission() {
        MatchReport report = new OfflineMatchEngine(table(), LossyProjectionAllowlist.empty(), SourceDefaults.empty())
                .run(sourceRegistry());

        assertEquals(0, report.count(MatchOrigin.OFFICIAL_RECOVERED));
        assertEquals(0, report.methodCount(MatchMethod.DEFAULT_OMISSION));
        assertEquals(MatchMethod.EXTENSION, record(report, 10).method());
    }

    @Test
    void omissionIsReportedSeparatelyFromLossyDropAndProjection() {
        MatchReport report = new OfflineMatchEngine(table(), LossyProjectionAllowlist.empty(), defaults())
                .run(sourceRegistry());

        assertEquals(2, report.methodCount(MatchMethod.DEFAULT_OMISSION));
        assertEquals(0, report.methodCount(MatchMethod.DEFAULT_PROJECTION));
        assertEquals(0, report.count(MatchOrigin.OFFICIAL_LOSSY));
        assertEquals(2, report.defaultOmittedPropertyCount());
        assertEquals(2, report.defaultOmittedPropertyCount("waterlogged"));
        assertTrue(report.droppedPropertyCounts().isEmpty());
        assertTrue(report.degradations().isEmpty());
        assertTrue(report.toJson(1).contains("\"DEFAULT_OMISSION\": 2"));
        assertTrue(report.toJson(1).contains("\"defaultOmittedProperties\": {\"waterlogged\": 2}"));
    }

    @Test
    void verifiedDefaultOmissionRemainsRecoveredWhenAnAllowlistIsActive() {
        OfflineTestSupport.InMemorySourceRegistry registry = source("1.21.1", List.of(
                state(20, BLOCK + "|powered=false|rotation=0|waterlogged=false"),
                state(21, BLOCK + "|powered=false|rotation=0|sporing=true")
        ));
        LossyProjectionAllowlist allowlist = LossyProjectionAllowlist.parse(
                "version=1.21.1\n" + BLOCK + "=sporing");
        assertEquals(List.of(), allowlist.validate(table(), registry));

        MatchReport report = new OfflineMatchEngine(table(), allowlist, defaults()).run(registry);

        MatchRecord omission = record(report, 20);
        assertEquals(MatchOrigin.OFFICIAL_RECOVERED, omission.origin());
        assertEquals(MatchMethod.DEFAULT_OMISSION, omission.method());
        assertEquals(0, omission.assignedId());
        assertTrue(omission.droppedProperties().isEmpty());
        assertEquals(Map.of("waterlogged", "false"), omission.defaultOmittedProperties());

        MatchRecord lossy = record(report, 21);
        assertEquals(MatchOrigin.OFFICIAL_LOSSY, lossy.origin());
        assertEquals(MatchMethod.EXACT, lossy.method());
        assertEquals(0, lossy.assignedId());
        assertEquals("true", lossy.droppedProperties().get("sporing"));
        assertEquals("true", lossy.sourceProperties().get("sporing"));

        assertEquals(1, report.aliases().size());
        assertEquals(20, report.aliases().get(0).winnerSourceId());
        assertEquals(21, report.aliases().get(0).loserSourceId());
        assertEquals(AliasRecord.REASON_LOSSY_COLLAPSE, report.aliases().get(0).reason());
        assertEquals(1, report.lossyAliasCount());
        assertEquals(0, report.allocatedAliasCount());
    }

    @Test
    void differentDefaultVersionFailsClosed() {
        SourceDefaults wrong = SourceDefaults.of("1.21.2", 3955, Map.of(
                BLOCK, Map.of("waterlogged", "false")
        ));
        assertThrows(VersionMismatchException.class, () ->
                new OfflineMatchEngine(table(), LossyProjectionAllowlist.empty(), wrong).run(sourceRegistry()));
    }

    @Test
    void repeatedRunsAreDeterministic() {
        MatchReport first = new OfflineMatchEngine(table(), LossyProjectionAllowlist.empty(), defaults())
                .run(sourceRegistry());
        MatchReport second = new OfflineMatchEngine(table(), LossyProjectionAllowlist.empty(), defaults())
                .run(sourceRegistry());

        assertEquals(first.toJson(2), second.toJson(2));
        assertEquals(first.methodCounts(), second.methodCounts());
        assertEquals(first.allocatedFirstId(), second.allocatedFirstId());
        assertEquals(first.allocatedLastId(), second.allocatedLastId());
    }

    private static MatchRecord record(MatchReport report, int sourceId) {
        return report.records().stream()
                .filter(record -> record.source().sourceId() == sourceId)
                .findFirst()
                .orElseThrow();
    }
}
