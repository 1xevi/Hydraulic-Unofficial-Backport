package org.geysermc.hydraulic.blockstate;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.geysermc.hydraulic.blockstate.OfflineTestSupport.defaultEntry;
import static org.geysermc.hydraulic.blockstate.OfflineTestSupport.source;
import static org.geysermc.hydraulic.blockstate.OfflineTestSupport.state;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LossyProjectionTest {

    private static CanonicalTable table() {
        return OfflineTestSupport.canonicalTable(
                List.of(
                        state(0, "minecraft:test_block|mode=a"),
                        state(1, "minecraft:test_block|mode=b")
                ),
                List.of(defaultEntry("minecraft:test_block", "mode=a"))
        );
    }

    private static OfflineTestSupport.InMemorySourceRegistry fullSource() {
        return source("1.21.1", List.of(
                state(0, "minecraft:test_block|mode=a|sporing=true"),
                state(1, "minecraft:test_block|mode=a|waterlogged=false|shape=straight|powered=false|unexpected=x"),
                state(2, "minecraft:mod_block|sporing=true")
        ));
    }

    private static LossyProjectionAllowlist allowlist(String block, String properties) {
        return LossyProjectionAllowlist.parse("version=1.21.1\n" + block + "=" + properties);
    }

    @Test
    void lossyProjectionDropsOnlyTheAllowlistedSourceOnlyProperty() {
        OfflineTestSupport.InMemorySourceRegistry source = source("1.21.1", List.of(
                state(0, "minecraft:test_block|mode=a|sporing=true")
        ));
        LossyProjectionAllowlist allowlist = allowlist("minecraft:test_block", "sporing");

        assertEquals(List.of(), allowlist.validate(table(), source));

        MatchReport report = new OfflineMatchEngine(table(), allowlist).run(source);
        assertEquals(1, report.count(MatchOrigin.OFFICIAL_LOSSY));
        assertEquals(0, report.allocatedCount());
        assertEquals(-1, report.allocatedFirstId());

        MatchRecord record = report.records().get(0);
        assertEquals(0, record.assignedId());
        assertEquals(MatchMethod.EXACT, record.method());
        assertEquals("true", record.sourceProperties().get("sporing"));
        assertFalse(record.javaProperties().containsKey("sporing"));
        assertEquals("true", record.droppedProperties().get("sporing"));

        assertEquals(1, report.degradations().size());
        DegradationRecord degradation = report.degradations().get(0);
        assertEquals("sporing", degradation.property());
        assertEquals(MatchOrigin.OFFICIAL_LOSSY, degradation.origin());
        assertNotNull(degradation.note());
        assertTrue(degradation.note().contains("spore"));

        assertEquals(1, report.droppedPropertyCounts().get("sporing"));
    }

    @Test
    void structuralAndUnknownPropertiesAreRejectedByValidation() {
        for (String property : List.of("waterlogged", "shape", "powered", "unexpected")) {
            List<String> errors = allowlist("minecraft:test_block", property).validate(table(), fullSource());
            assertFalse(errors.isEmpty(), "expected " + property + " to be rejected");
            assertTrue(errors.stream().anyMatch(error -> error.contains(property)),
                    "expected an error naming " + property + ": " + errors);
        }
    }

    @Test
    void undeclaredPropertyIsRejected() {
        List<String> errors = allowlist("minecraft:test_block", "nonexistent").validate(table(), fullSource());
        assertTrue(errors.stream().anyMatch(error -> error.contains("not declared")), errors.toString());
    }

    @Test
    void canonicalPropertyIsNotSourceOnly() {
        List<String> errors = allowlist("minecraft:test_block", "mode").validate(table(), fullSource());
        assertTrue(errors.stream().anyMatch(error -> error.contains("not source-only")), errors.toString());
    }

    @Test
    void lossyCollapseSharesOneCanonicalIdAndAliasesTheRest() {
        OfflineTestSupport.InMemorySourceRegistry source = source("1.21.1", List.of(
                state(0, "minecraft:test_block|mode=a|sporing=true"),
                state(1, "minecraft:test_block|mode=a|sporing=false")
        ));
        LossyProjectionAllowlist allowlist = allowlist("minecraft:test_block", "sporing");
        assertEquals(List.of(), allowlist.validate(table(), source));

        MatchReport report = new OfflineMatchEngine(table(), allowlist).run(source);

        assertEquals(2, report.count(MatchOrigin.OFFICIAL_LOSSY));
        assertEquals(0, report.count(MatchOrigin.VANILLA_EXTENSION));
        assertEquals(0, report.count(MatchOrigin.CUSTOM));
        assertEquals(1, report.aliases().size());
        assertEquals(1, report.lossyAliasCount());
        assertEquals(0, report.allocatedAliasCount());
        assertEquals(2, report.degradations().size());
        assertEquals(0, report.allocatedCount());
        assertEquals(-1, report.allocatedFirstId());
        assertEquals(-1, report.allocatedLastId());
        assertEquals(1, report.canonicalIdsClaimed());

        AliasRecord alias = report.aliases().get(0);
        assertEquals(0, alias.canonicalId());
        assertEquals(1, alias.winnerSourceId());
        assertEquals(0, alias.loserSourceId());
        assertEquals("lossy collapse", alias.reason());

        MatchRecord winner = report.records().stream()
                .filter(record -> record.source().sourceId() == 1)
                .findFirst()
                .orElseThrow();
        assertEquals(MatchOrigin.OFFICIAL_LOSSY, winner.origin());
        assertEquals(MatchMethod.EXACT, winner.method());
        assertEquals(0, winner.assignedId());
        assertEquals("false", winner.droppedProperties().get("sporing"));
        assertEquals("false", winner.sourceProperties().get("sporing"));

        MatchRecord loser = report.records().stream()
                .filter(record -> record.source().sourceId() == 0)
                .findFirst()
                .orElseThrow();
        assertEquals(MatchOrigin.OFFICIAL_LOSSY, loser.origin());
        assertEquals(MatchMethod.EXACT, loser.method());
        assertEquals(0, loser.assignedId());
        assertEquals(winner.assignedId(), loser.assignedId());
        assertEquals("true", loser.droppedProperties().get("sporing"));
        assertEquals("true", loser.sourceProperties().get("sporing"));
    }

    @Test
    void exactCandidateTakesPrecedenceOverLossyCandidate() {
        OfflineTestSupport.InMemorySourceRegistry source = source("1.21.1", List.of(
                // The raw lossy identifier sorts before the exact one, so a plain lexicographic
                // tie-break would pick the lossy candidate. Exact must still own the id.
                state(0, "minecraft:test_block|mode=a"),
                state(1, "minecraft:test_block|mode=a|sporing=true")
        ));
        LossyProjectionAllowlist allowlist = allowlist("minecraft:test_block", "sporing");

        MatchReport report = new OfflineMatchEngine(table(), allowlist).run(source);

        assertEquals(1, report.count(MatchOrigin.OFFICIAL_EXACT));
        assertEquals(1, report.count(MatchOrigin.OFFICIAL_LOSSY));
        assertEquals(0, report.count(MatchOrigin.VANILLA_EXTENSION));
        assertEquals(0, report.allocatedCount());
        assertEquals(1, report.aliases().size());
        assertEquals(1, report.lossyAliasCount());
        assertEquals(0, report.allocatedAliasCount());

        MatchRecord exact = report.records().stream()
                .filter(record -> record.source().sourceId() == 0)
                .findFirst()
                .orElseThrow();
        assertEquals(MatchOrigin.OFFICIAL_EXACT, exact.origin());
        assertEquals(MatchMethod.EXACT, exact.method());
        assertEquals(0, exact.assignedId());
        assertTrue(exact.droppedProperties().isEmpty());

        MatchRecord lossy = report.records().stream()
                .filter(record -> record.source().sourceId() == 1)
                .findFirst()
                .orElseThrow();
        assertEquals(MatchOrigin.OFFICIAL_LOSSY, lossy.origin());
        assertEquals(MatchMethod.EXACT, lossy.method());
        assertEquals(0, lossy.assignedId());
        assertEquals("true", lossy.droppedProperties().get("sporing"));
        assertEquals("true", lossy.sourceProperties().get("sporing"));

        AliasRecord alias = report.aliases().get(0);
        assertEquals(0, alias.canonicalId());
        assertEquals(0, alias.winnerSourceId());
        assertEquals(1, alias.loserSourceId());
        assertEquals("lossy collapse", alias.reason());
    }

    @Test
    void multipleLossyCandidatesShareOneCanonicalId() {
        OfflineTestSupport.InMemorySourceRegistry source = source("1.21.1", List.of(
                state(0, "minecraft:test_block|mode=a|sporing=true"),
                state(1, "minecraft:test_block|mode=a|sporing=false"),
                state(2, "minecraft:test_block|mode=a|boiling=true|sporing=true")
        ));
        LossyProjectionAllowlist allowlist = allowlist("minecraft:test_block", "sporing,boiling");
        assertEquals(List.of(), allowlist.validate(table(), source));

        MatchReport report = new OfflineMatchEngine(table(), allowlist).run(source);

        assertEquals(3, report.count(MatchOrigin.OFFICIAL_LOSSY));
        assertEquals(0, report.allocatedCount());
        assertEquals(1, report.canonicalIdsClaimed());
        assertEquals(2, report.aliases().size());

        // boiling sorts before mode, so source 2 owns the canonical id.
        for (MatchRecord record : report.records()) {
            assertEquals(MatchOrigin.OFFICIAL_LOSSY, record.origin());
            assertEquals(0, record.assignedId());
            assertFalse(record.droppedProperties().isEmpty());
            assertEquals(record.droppedProperties().get("sporing"),
                    record.sourceProperties().get("sporing"));
        }

        for (AliasRecord alias : report.aliases()) {
            assertEquals(0, alias.canonicalId());
            assertEquals(2, alias.winnerSourceId());
            assertEquals("lossy collapse", alias.reason());
        }
        assertEquals(List.of(0, 1), report.aliases().stream()
                .map(AliasRecord::loserSourceId)
                .sorted()
                .toList());
    }

    @Test
    void allowlistIsBlockScoped() {
        CanonicalTable table = OfflineTestSupport.canonicalTable(
                List.of(
                        state(0, "minecraft:test_block|mode=a"),
                        state(1, "minecraft:other_block|kind=x")
                ),
                List.of(
                        defaultEntry("minecraft:test_block", "mode=a"),
                        defaultEntry("minecraft:other_block", "kind=x")
                )
        );
        OfflineTestSupport.InMemorySourceRegistry source = source("1.21.1", List.of(
                state(0, "minecraft:test_block|mode=a|sporing=true"),
                state(1, "minecraft:other_block|kind=x|sporing=true")
        ));
        LossyProjectionAllowlist allowlist = allowlist("minecraft:test_block", "sporing");
        assertEquals(List.of(), allowlist.validate(table, source));

        MatchReport report = new OfflineMatchEngine(table, allowlist).run(source);

        MatchRecord scoped = record(report, 0);
        assertEquals(MatchOrigin.OFFICIAL_LOSSY, scoped.origin());
        assertEquals(0, scoped.assignedId());
        assertEquals("true", scoped.droppedProperties().get("sporing"));

        MatchRecord untouched = record(report, 1);
        assertEquals(MatchOrigin.VANILLA_EXTENSION, untouched.origin());
        assertEquals(table.lastId() + 1, untouched.assignedId());
        assertTrue(untouched.droppedProperties().isEmpty());
        assertEquals("true", untouched.javaProperties().get("sporing"));
        assertEquals("true", untouched.sourceProperties().get("sporing"));
    }

    @Test
    void lossyMatchingAndAliasReportingAreDeterministic() {
        List<String> forward = List.of(
                state(0, "minecraft:test_block|mode=a|sporing=true"),
                state(1, "minecraft:test_block|mode=a|sporing=false"),
                state(2, "minecraft:test_block|mode=a|boiling=true|sporing=true")
        );
        List<String> reverse = List.of(
                state(2, "minecraft:test_block|mode=a|boiling=true|sporing=true"),
                state(1, "minecraft:test_block|mode=a|sporing=false"),
                state(0, "minecraft:test_block|mode=a|sporing=true")
        );
        LossyProjectionAllowlist allowlist = allowlist("minecraft:test_block", "sporing,boiling");

        MatchReport first = new OfflineMatchEngine(table(), allowlist).run(source("1.21.1", forward));
        MatchReport second = new OfflineMatchEngine(table(), allowlist).run(source("1.21.1", forward));
        MatchReport reversed = new OfflineMatchEngine(table(), allowlist).run(source("1.21.1", reverse));

        assertEquals(first.toJson(2), second.toJson(2));
        assertEquals(first.toJson(2), reversed.toJson(2));
        assertEquals(first.aliases(), reversed.aliases());
        assertEquals(first.methodCounts(), reversed.methodCounts());
        assertEquals(3, first.count(MatchOrigin.OFFICIAL_LOSSY));
        assertEquals(2, first.lossyAliasCount());
        assertEquals(0, first.allocatedAliasCount());
        assertEquals(0, first.allocatedCount());
        assertTrue(first.records().stream().allMatch(record -> record.assignedId() == 0));
    }

    @Test
    void lossyAliasesDoNotConsumeExtensionIds() {        OfflineTestSupport.InMemorySourceRegistry source = source("1.21.1", List.of(
                state(0, "minecraft:test_block|mode=a|sporing=true"),
                state(1, "minecraft:test_block|mode=a|sporing=false")
        ));
        LossyProjectionAllowlist allowlist = allowlist("minecraft:test_block", "sporing");

        MatchReport report = new OfflineMatchEngine(table(), allowlist).run(source);

        assertTrue(report.records().stream().allMatch(MatchRecord::usesCanonicalId));
        assertTrue(report.records().stream()
                .allMatch(record -> record.assignedId() <= table().lastId()));
        assertEquals(0, report.allocatedCount());
        assertEquals(-1, report.allocatedFirstId());
        assertEquals(-1, report.allocatedLastId());
    }

    @Test
    void reportRejectsLossyDuplicateCanonicalIdWithoutAlias() {
        MatchRecord owner = canonicalRecord(0, "minecraft:test_block|mode=a",
                MatchOrigin.OFFICIAL_EXACT, 0, java.util.Map.of());
        MatchRecord duplicate = canonicalRecord(1, "minecraft:test_block|mode=a|sporing=true",
                MatchOrigin.OFFICIAL_LOSSY, 0, java.util.Map.of("sporing", "true"));

        IllegalStateException error = assertThrows(IllegalStateException.class, () ->
                new MatchReport("26.3", "1.21.1", List.of(owner, duplicate),
                        List.of(), List.of(), List.of(), -1, -1));
        assertTrue(error.getMessage().contains("owners"), error.getMessage());
    }

    @Test
    void reportRejectsAliasThatNamesTheWrongOwner() {
        MatchRecord exact = canonicalRecord(0, "minecraft:test_block|mode=a",
                MatchOrigin.OFFICIAL_EXACT, 0, java.util.Map.of());
        MatchRecord lossy = canonicalRecord(1, "minecraft:test_block|mode=a|sporing=true",
                MatchOrigin.OFFICIAL_LOSSY, 0, java.util.Map.of("sporing", "true"));

        AliasRecord inverted = new AliasRecord(0, "minecraft:test_block", 1,
                lossy.sourceIdentifier(), 0, exact.sourceIdentifier(), "lossy collapse");

        IllegalStateException error = assertThrows(IllegalStateException.class, () ->
                new MatchReport("26.3", "1.21.1", List.of(exact, lossy),
                        List.of(inverted), List.of(), List.of(), -1, -1));
        assertTrue(error.getMessage().contains("OFFICIAL_LOSSY"), error.getMessage());
    }

    @Test
    void reportRejectsLossyAliasWithAllocatedId() {
        MatchRecord exact = canonicalRecord(0, "minecraft:test_block|mode=a",
                MatchOrigin.OFFICIAL_EXACT, 0, java.util.Map.of());
        MatchRecord lossy = canonicalRecord(1, "minecraft:test_block|mode=a|sporing=true",
                MatchOrigin.OFFICIAL_LOSSY, 5, java.util.Map.of("sporing", "true"));

        AliasRecord alias = new AliasRecord(0, "minecraft:test_block", 0,
                exact.sourceIdentifier(), 1, lossy.sourceIdentifier(), "lossy collapse");

        IllegalStateException error = assertThrows(IllegalStateException.class, () ->
                new MatchReport("26.3", "1.21.1", List.of(exact, lossy),
                        List.of(alias), List.of(), List.of(), -1, -1));
        assertTrue(error.getMessage().contains("instead of"), error.getMessage());
    }

    @Test
    void reportRejectsLossyAliasWhoseLoserIsAllocated() {
        MatchRecord owner = canonicalRecord(0, "minecraft:test_block|mode=a",
                MatchOrigin.OFFICIAL_EXACT, 0, java.util.Map.of());
        MatchRecord allocated = canonicalRecord(1, "minecraft:test_block|mode=a|sporing=true",
                MatchOrigin.VANILLA_EXTENSION, 1, java.util.Map.of("sporing", "true"));

        AliasRecord alias = new AliasRecord(0, "minecraft:test_block", 0,
                owner.sourceIdentifier(), 1, allocated.sourceIdentifier(),
                AliasRecord.REASON_LOSSY_COLLAPSE);

        IllegalStateException error = assertThrows(IllegalStateException.class, () ->
                new MatchReport("26.3", "1.21.1", List.of(owner, allocated),
                        List.of(alias), List.of(), List.of(), 1, 1));
        assertTrue(error.getMessage().contains("allocated id"), error.getMessage());
    }

    @Test
    void reportRejectsConflictAliasWhoseLoserSharesCanonicalId() {
        MatchRecord exact = canonicalRecord(0, "minecraft:test_block|mode=a",
                MatchOrigin.OFFICIAL_EXACT, 0, java.util.Map.of());
        MatchRecord lossy = canonicalRecord(1, "minecraft:test_block|mode=a|sporing=true",
                MatchOrigin.OFFICIAL_LOSSY, 0, java.util.Map.of("sporing", "true"));

        AliasRecord mislabelled = new AliasRecord(0, "minecraft:test_block", 0,
                exact.sourceIdentifier(), 1, lossy.sourceIdentifier(), "exact conflict");

        IllegalStateException error = assertThrows(IllegalStateException.class, () ->
                new MatchReport("26.3", "1.21.1", List.of(exact, lossy),
                        List.of(mislabelled), List.of(), List.of(), -1, -1));
        assertTrue(error.getMessage().contains("only '" + AliasRecord.REASON_LOSSY_COLLAPSE + "'"),
                error.getMessage());
    }

    private static MatchRecord record(MatchReport report, int sourceId) {
        return report.records().stream()
                .filter(record -> record.source().sourceId() == sourceId)
                .findFirst()
                .orElseThrow();
    }

    private static MatchRecord canonicalRecord(int sourceId,
                                               String identifier,
                                               MatchOrigin origin,
                                               int assignedId,
                                               java.util.Map<String, String> dropped) {
        BlockStateIdentifier state = BlockStateIdentifier.parse(identifier);
        java.util.TreeMap<String, String> javaProperties = new java.util.TreeMap<>(state.properties());
        javaProperties.keySet().removeAll(dropped.keySet());
        return new MatchRecord(
                new SourceBlockState(sourceId, state),
                origin,
                MatchMethod.EXACT,
                "minecraft:test_block",
                assignedId,
                state.properties(),
                javaProperties,
                dropped,
                java.util.Map.of()
        );
    }

    @Test
    void overAggressiveProjectionThatCollapsesFallbackTargetsFailsClosed() {
        OfflineTestSupport.InMemorySourceRegistry source = source("1.21.1", List.of(
                state(0, "minecraft:test_block|mode=c|sporing=true"),
                state(1, "minecraft:test_block|mode=c|sporing=false")
        ));
        LossyProjectionAllowlist allowlist = allowlist("minecraft:test_block", "sporing");
        assertEquals(List.of(), allowlist.validate(table(), source));

        assertThrows(IllegalStateException.class,
                () -> new OfflineMatchEngine(table(), allowlist).run(source));
    }

    @Test
    void customBlockHasNoLossyTarget() {
        List<String> errors = allowlist("minecraft:mod_block", "sporing").validate(table(), fullSource());
        assertTrue(errors.stream().anyMatch(error -> error.contains("no canonical target")), errors.toString());
    }

    @Test
    void malformedAllowlistIsTreatedAsEmptyAtRuntime() {
        LossyProjectionAllowlist malformed = LossyProjectionAllowlist.loadLenient(
                new ByteArrayInputStream("version=1.21.1\nminecraft:test_block".getBytes(StandardCharsets.UTF_8)),
                table(),
                fullSource()
        );
        assertTrue(malformed.isEmpty());

        OfflineTestSupport.InMemorySourceRegistry source = source("1.21.1", List.of(
                state(0, "minecraft:test_block|mode=a|sporing=true")
        ));
        MatchReport report = new OfflineMatchEngine(table(), malformed).run(source);
        assertTrue(report.allowlistAccepted());
        assertEquals(0, report.count(MatchOrigin.OFFICIAL_LOSSY));
        assertEquals(1, report.count(MatchOrigin.VANILLA_EXTENSION));
        assertTrue(report.droppedPropertyCounts().isEmpty());
    }

    @Test
    void versionMismatchIsRejectedAtRuntimeWithoutDroppingProperties() {
        LossyProjectionAllowlist mismatch = LossyProjectionAllowlist.parse(
                "version=1.20.6\nminecraft:test_block=sporing"
        );
        OfflineTestSupport.InMemorySourceRegistry source = source("1.21.1", List.of(
                state(0, "minecraft:test_block|mode=a|sporing=true")
        ));

        assertFalse(mismatch.validate(table(), source).isEmpty());

        MatchReport report = new OfflineMatchEngine(table(), mismatch).run(source);
        assertFalse(report.allowlistAccepted());
        assertEquals(1, report.count(MatchOrigin.VANILLA_EXTENSION));
        assertTrue(report.records().get(0).droppedProperties().isEmpty());
        assertEquals("true", report.records().get(0).sourceProperties().get("sporing"));
    }

    @Test
    void invalidAllowlistParserRejectsMalformedText() {
        assertThrows(IllegalArgumentException.class,
                () -> LossyProjectionAllowlist.parse("version=1.21.1\nminecraft:test_block"));
        assertThrows(IllegalArgumentException.class,
                () -> LossyProjectionAllowlist.parse("minecraft:test_block=sporing,sporing"));
    }
}
