package org.geysermc.hydraulic.blockstate;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * End-to-end Phase 1 accounting against the real 507,747-state NeoForge 1.21.1 runtime dump, the
 * real 26.3 canonical table and the bundled verified defaults.
 *
 * <p>Expected empty-allowlist result: {@code 35,174} exact, {@code 6} renamed, {@code 336}
 * recovered (all by verified default omission), {@code 638} vanilla extensions and {@code 471,593}
 * custom states. The 336 recovered states omit 337 property instances.</p>
 *
 * <p>Like {@link RealRuntimeRegistryTest}, this test is skipped with an explicit message when the
 * generated dump is absent; it is never replaced by a synthetic fixture.</p>
 */
class RealDefaultsMatchTest {
    private static final String DUMP_PROPERTY = "hydraulic.runtimeDump";
    private static final Path DEFAULT_DUMP =
            Path.of("D:/Repositories/blockstate-dump/results/blockstate-dump.tsv");

    private static CanonicalTable table;
    private static NeoForgeRuntimeDumpSourceRegistry registry;
    private static SourceDefaults defaults;
    private static MatchReport report;

    @BeforeAll
    static void loadAndMatch() {
        Path dump = runtimeDumpPath();
        Assumptions.assumeTrue(Files.isRegularFile(dump),
                "Real NeoForge runtime dump is unavailable at " + dump.toAbsolutePath()
                        + "; set -D" + DUMP_PROPERTY + "=/path/to/blockstate-dump.tsv");
        table = CanonicalTableLoader.loadBundled();
        registry = NeoForgeRuntimeDumpSourceRegistry.load(dump);
        defaults = SourceDefaultsLoader.loadBundled();
        report = engine().run(registry);
    }

    private static OfflineMatchEngine engine() {
        return new OfflineMatchEngine(table, LossyProjectionAllowlist.empty(), defaults);
    }

    private static Path runtimeDumpPath() {
        String configured = System.getProperty(DUMP_PROPERTY);
        return configured == null || configured.isBlank() ? DEFAULT_DUMP : Path.of(configured);
    }

    @Test
    void everyVerifiedDefaultIsTheRuntimeStateAtItsRecordedId() {
        Map<Integer, SourceBlockState> byId = new HashMap<>(registry.states().size());
        for (SourceBlockState state : registry.states()) {
            byId.put(state.sourceId(), state);
        }

        for (Map.Entry<String, SourceDefaults.Default> entry : defaults.defaults().entrySet()) {
            String block = entry.getKey();
            SourceDefaults.Default verified = entry.getValue();
            SourceBlockState state = byId.get(verified.stateId());
            assertNotNull(state, "no runtime state " + verified.stateId() + " for " + block);
            assertEquals(block, state.block(), "default state id points at another block");
            assertEquals(verified.properties(), state.sourceProperties(),
                    "default properties do not match the runtime dump for " + block);
        }
    }

    @Test
    void theOnlySourceOnlyPropertiesAreTheNineteenKnownPairs() {
        Map<String, Set<String>> extras = new TreeMap<>();
        int instances = 0;
        int atVerifiedDefault = 0;
        for (SourceBlockState state : registry.states()) {
            CanonicalBlockSchema schema = table.schema(state.block());
            if (schema == null) {
                continue;
            }
            for (Map.Entry<String, String> property : state.sourceProperties().entrySet()) {
                if (schema.declares(property.getKey())) {
                    continue;
                }
                extras.computeIfAbsent(state.block(), block -> new TreeSet<>()).add(property.getKey());
                instances++;
                String verifiedDefault = defaults.propertiesFor(state.block()).get(property.getKey());
                if (property.getValue().equals(verifiedDefault)) {
                    atVerifiedDefault++;
                }
            }
        }

        int pairs = extras.values().stream().mapToInt(Set::size).sum();
        assertEquals(19, pairs, "extra source property pairs: " + extras);
        assertEquals(678, instances);
        // Property instances whose value equals the verified default. The spawner only omits when
        // both multiplayer properties are at their defaults, so the report omits 337 of these 339.
        assertEquals(339, atVerifiedDefault);
        for (Map.Entry<String, Set<String>> entry : extras.entrySet()) {
            for (String property : entry.getValue()) {
                assertNotNull(defaults.propertiesFor(entry.getKey()).get(property),
                        "no verified default for " + entry.getKey() + " " + property);
            }
        }
    }

    @Test
    void emptyAllowlistReachesTheExpectedFullAccounting() {
        assertEquals(35_174, report.count(MatchOrigin.OFFICIAL_EXACT));
        assertEquals(6, report.count(MatchOrigin.OFFICIAL_RENAMED));
        assertEquals(336, report.count(MatchOrigin.OFFICIAL_RECOVERED));
        assertEquals(0, report.count(MatchOrigin.OFFICIAL_LOSSY));
        assertEquals(638, report.count(MatchOrigin.VANILLA_EXTENSION));
        assertEquals(471_593, report.count(MatchOrigin.CUSTOM));

        assertEquals(507_747, report.total());
        assertEquals(35_516, report.canonicalIdsClaimed());
        assertEquals(472_231, report.allocatedCount());
        assertEquals(35_723, report.allocatedFirstId());
        assertEquals(507_953, report.allocatedLastId());
        assertEquals(207, table.lastId() + 1 - report.canonicalIdsClaimed());

        assertEquals(35_174, report.methodCount(MatchMethod.EXACT));
        assertEquals(336, report.methodCount(MatchMethod.DEFAULT_OMISSION));
        assertEquals(0, report.methodCount(MatchMethod.DEFAULT_PROJECTION));
        assertEquals(6, report.methodCount(MatchMethod.RENAME_EXACT));
        assertEquals(638, report.methodCount(MatchMethod.EXTENSION));
        assertEquals(471_593, report.methodCount(MatchMethod.CUSTOM));

        Map<String, Integer> omitted = new TreeMap<>();
        omitted.put("boiling", 3);
        omitted.put("multiplayer_activated", 1);
        omitted.put("multiplayer_placed", 1);
        omitted.put("sporing", 52);
        omitted.put("waterlogged", 280);
        assertEquals(omitted, report.defaultOmittedPropertyCounts());
        assertEquals(337, report.defaultOmittedPropertyCount());

        assertTrue(report.aliases().isEmpty());
        assertEquals(0, report.aliasCount());
        assertEquals(0, report.lossyAliasCount());
        assertEquals(0, report.allocatedAliasCount());
        assertTrue(report.degradations().isEmpty());
        assertTrue(report.droppedPropertyCounts().isEmpty());
    }

    @Test
    void omissionRecordsKeepTheirSourcePropertiesAndCanonicalClaim() {
        int omissionRecords = 0;
        int omittedInstances = 0;
        int unknownPropertiesLost = 0;
        for (MatchRecord record : report.records()) {
            if (record.method() == MatchMethod.DEFAULT_OMISSION) {
                omissionRecords++;
                omittedInstances += record.defaultOmittedProperties().size();
                assertTrue(record.usesCanonicalId());
                assertTrue(record.assignedId() <= table.lastId());
                assertTrue(record.droppedProperties().isEmpty());
                for (Map.Entry<String, String> omitted : record.defaultOmittedProperties().entrySet()) {
                    assertEquals(omitted.getValue(),
                            record.sourceProperties().get(omitted.getKey()),
                            "source properties must keep the omitted value");
                }
            } else if (record.method() == MatchMethod.EXTENSION
                    || record.method() == MatchMethod.CUSTOM) {
                if (!record.javaProperties().equals(record.sourceProperties())) {
                    unknownPropertiesLost++;
                }
            }
        }

        assertEquals(336, omissionRecords);
        assertEquals(337, omittedInstances);
        assertEquals(0, unknownPropertiesLost, "extension/custom records must keep every source property");
    }

    @Test
    void repeatedFullRunsAreDeterministic() {
        String first = digest(engine().run(registry));
        String second = digest(engine().run(registry));
        assertEquals(first, second);
    }

    /**
     * Stable digest of every record's source id, classification, target and properties. Avoids
     * retaining two full reports at once.
     */
    private static String digest(MatchReport report) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            StringBuilder line = new StringBuilder(256);
            for (MatchRecord record : report.records()) {
                line.setLength(0);
                line.append(record.source().sourceId()).append('\t')
                        .append(record.origin().name()).append('\t')
                        .append(record.method().name()).append('\t')
                        .append(record.targetBlock()).append('\t')
                        .append(record.assignedId()).append('\t')
                        .append(record.sourceProperties()).append('\t')
                        .append(record.javaProperties()).append('\t')
                        .append(record.droppedProperties()).append('\t')
                        .append(record.defaultOmittedProperties()).append('\n');
                digest.update(line.toString().getBytes(StandardCharsets.UTF_8));
            }
            byte[] bytes = digest.digest();
            StringBuilder hex = new StringBuilder(bytes.length * 2);
            for (byte value : bytes) {
                hex.append(String.format("%02x", value));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
