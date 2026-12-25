package org.geysermc.hydraulic.blockstate;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * Immutable result of an offline matching run.
 */
public final class MatchReport {
    private final String canonicalReference;
    private final String sourceVersion;
    private final List<MatchRecord> records;
    private final Map<MatchOrigin, Integer> counts;
    private final List<AliasRecord> aliases;
    private final List<DegradationRecord> degradations;
    private final List<String> allowlistErrors;
    private final int allocatedFirstId;
    private final int allocatedLastId;
    private final int canonicalIdsClaimed;
    private final int lossyAliasCount;
    private final int allocatedAliasCount;
    private final Map<String, Integer> droppedPropertyCounts;
    private final Map<String, Integer> defaultOmittedPropertyCounts;
    private final Map<MatchMethod, Integer> methodCounts;

    MatchReport(String canonicalReference,
                String sourceVersion,
                List<MatchRecord> records,
                List<AliasRecord> aliases,
                List<DegradationRecord> degradations,
                List<String> allowlistErrors,
                int allocatedFirstId,
                int allocatedLastId) {
        this.canonicalReference = Objects.requireNonNull(canonicalReference, "canonicalReference");
        this.sourceVersion = Objects.requireNonNull(sourceVersion, "sourceVersion");
        this.records = records.stream()
                .sorted(Comparator.comparingInt((MatchRecord record) -> record.source().sourceId()))
                .toList();
        this.aliases = aliases.stream()
                .sorted(Comparator.comparingInt(AliasRecord::canonicalId)
                        .thenComparingInt(AliasRecord::loserSourceId)
                        .thenComparing(AliasRecord::loser))
                .toList();
        this.degradations = degradations.stream()
                .sorted(Comparator.comparingInt(DegradationRecord::sourceId)
                        .thenComparing(DegradationRecord::property))
                .toList();
        this.allowlistErrors = List.copyOf(allowlistErrors);
        this.allocatedFirstId = allocatedFirstId;
        this.allocatedLastId = allocatedLastId;

        EnumMap<MatchOrigin, Integer> counts = new EnumMap<>(MatchOrigin.class);
        for (MatchOrigin origin : MatchOrigin.values()) {
            counts.put(origin, 0);
        }
        for (MatchRecord record : this.records) {
            counts.merge(record.origin(), 1, Integer::sum);
        }
        this.counts = Collections.unmodifiableMap(counts);

        Set<Integer> canonicalIds = new HashSet<>();
        int allocatedCount = 0;
        for (MatchRecord record : this.records) {
            if (record.usesCanonicalId()) {
                canonicalIds.add(record.assignedId());
            } else {
                allocatedCount++;
            }
        }
        this.canonicalIdsClaimed = canonicalIds.size();

        Map<Integer, MatchRecord> recordBySourceId = new HashMap<>();
        for (MatchRecord record : this.records) {
            recordBySourceId.putIfAbsent(record.source().sourceId(), record);
        }
        int lossyAliases = 0;
        int allocatedAliases = 0;
        for (AliasRecord alias : this.aliases) {
            MatchRecord loser = recordBySourceId.get(alias.loserSourceId());
            if (loser != null && loser.usesCanonicalId()) {
                lossyAliases++;
            } else {
                allocatedAliases++;
            }
        }
        this.lossyAliasCount = lossyAliases;
        this.allocatedAliasCount = allocatedAliases;
        validateAliasOwnership(this.records, this.aliases);

        if (allocatedCount == 0) {
            if (allocatedFirstId != -1 || allocatedLastId != -1) {
                throw new IllegalStateException("Report has no allocated ids but a non-empty range");
            }
        } else {
            if (allocatedFirstId < 0 || allocatedLastId < allocatedFirstId) {
                throw new IllegalStateException("Report has allocated ids but no range");
            }
            Set<Integer> allocated = new HashSet<>();
            for (MatchRecord record : this.records) {
                if (record.usesCanonicalId()) {
                    continue;
                }
                if (record.assignedId() < allocatedFirstId || record.assignedId() > allocatedLastId) {
                    throw new IllegalStateException("Allocated id " + record.assignedId() + " is outside the range");
                }
                if (!allocated.add(record.assignedId())) {
                    throw new IllegalStateException("Duplicate allocated id " + record.assignedId());
                }
            }
        }

        TreeMap<String, Integer> dropped = new TreeMap<>();
        for (MatchRecord record : this.records) {
            for (String property : record.droppedProperties().keySet()) {
                dropped.merge(property, 1, Integer::sum);
            }
        }
        this.droppedPropertyCounts = Collections.unmodifiableMap(dropped);

        TreeMap<String, Integer> omitted = new TreeMap<>();
        for (MatchRecord record : this.records) {
            for (String property : record.defaultOmittedProperties().keySet()) {
                omitted.merge(property, 1, Integer::sum);
            }
        }
        this.defaultOmittedPropertyCounts = Collections.unmodifiableMap(omitted);

        EnumMap<MatchMethod, Integer> methods = new EnumMap<>(MatchMethod.class);
        for (MatchMethod method : MatchMethod.values()) {
            methods.put(method, 0);
        }
        for (MatchRecord record : this.records) {
            methods.merge(record.method(), 1, Integer::sum);
        }
        this.methodCounts = Collections.unmodifiableMap(methods);
    }

    /**
     * Validates that every canonical id has exactly one owner and that every additional record
     * sharing it is a documented, lossy alias. Conventional conflict aliases (whose loser received
     * an allocated extension/custom id) are validated separately: they must point at the owner and
     * may not masquerade as canonical records.
     *
     * <p>Release gate: a lossy-collapse alias must resolve its winner and loser to the same
     * canonical destination id, and a conflict alias must resolve its loser to an allocated id.
     * An alias that claims one relationship while the records show the other is rejected.</p>
     */
    private static void validateAliasOwnership(List<MatchRecord> records, List<AliasRecord> aliases) {
        Map<Integer, MatchRecord> bySourceId = new HashMap<>();
        Map<Integer, List<MatchRecord>> canonicalRecords = new TreeMap<>();
        for (MatchRecord record : records) {
            if (bySourceId.put(record.source().sourceId(), record) != null) {
                throw new IllegalStateException("Duplicate source id " + record.source().sourceId()
                        + " in final report");
            }
            if (record.usesCanonicalId()) {
                canonicalRecords.computeIfAbsent(record.assignedId(), id -> new ArrayList<>()).add(record);
            }
        }

        Map<Integer, List<AliasRecord>> aliasesByCanonicalId = new TreeMap<>();
        for (AliasRecord alias : aliases) {
            MatchRecord winner = bySourceId.get(alias.winnerSourceId());
            if (winner == null) {
                throw new IllegalStateException("Alias for canonical id " + alias.canonicalId()
                        + " names unknown winner source id " + alias.winnerSourceId());
            }
            MatchRecord loser = bySourceId.get(alias.loserSourceId());
            if (loser == null) {
                throw new IllegalStateException("Alias for canonical id " + alias.canonicalId()
                        + " names unknown loser source id " + alias.loserSourceId());
            }
            if (!alias.winner().equals(winner.sourceIdentifier())) {
                throw new IllegalStateException("Alias for canonical id " + alias.canonicalId()
                        + " records winner " + alias.winner() + " but source "
                        + alias.winnerSourceId() + " is " + winner.sourceIdentifier());
            }
            if (!alias.loser().equals(loser.sourceIdentifier())) {
                throw new IllegalStateException("Alias for canonical id " + alias.canonicalId()
                        + " records loser " + alias.loser() + " but source "
                        + alias.loserSourceId() + " is " + loser.sourceIdentifier());
            }
            if (!winner.usesCanonicalId() || winner.assignedId() != alias.canonicalId()) {
                throw new IllegalStateException("Alias winner " + alias.winnerSourceId()
                        + " does not own canonical id " + alias.canonicalId());
            }
            if (!winner.targetBlock().equals(alias.targetBlock())) {
                throw new IllegalStateException("Alias target block " + alias.targetBlock()
                        + " does not match owner target " + winner.targetBlock());
            }
            aliasesByCanonicalId.computeIfAbsent(alias.canonicalId(), id -> new ArrayList<>()).add(alias);
        }

        for (Map.Entry<Integer, List<MatchRecord>> entry : canonicalRecords.entrySet()) {
            int canonicalId = entry.getKey();
            List<MatchRecord> group = entry.getValue();
            List<AliasRecord> canonicalAliases = aliasesByCanonicalId.getOrDefault(canonicalId, List.of());

            Set<Integer> aliasLoserIds = new HashSet<>();
            for (AliasRecord alias : canonicalAliases) {
                aliasLoserIds.add(alias.loserSourceId());
            }

            List<MatchRecord> owners = new ArrayList<>();
            for (MatchRecord record : group) {
                if (!aliasLoserIds.contains(record.source().sourceId())) {
                    owners.add(record);
                }
            }
            if (owners.size() != 1) {
                throw new IllegalStateException("Canonical id " + canonicalId + " has "
                        + owners.size() + " owners; exactly one is required");
            }
            MatchRecord owner = owners.get(0);

            for (AliasRecord alias : canonicalAliases) {
                if (alias.winnerSourceId() != owner.source().sourceId()) {
                    throw new IllegalStateException("Alias for canonical id " + canonicalId
                            + " names " + alias.winnerSourceId() + " as winner, but the owner is "
                            + owner.source().sourceId());
                }

                MatchRecord loser = bySourceId.get(alias.loserSourceId());
                boolean lossyCollapse = AliasRecord.REASON_LOSSY_COLLAPSE.equals(alias.reason());
                if (loser.usesCanonicalId()) {
                    if (loser.assignedId() != canonicalId) {
                        throw new IllegalStateException("Lossy alias " + alias.loserSourceId()
                                + " uses canonical id " + loser.assignedId() + " instead of " + canonicalId);
                    }
                    // Release gate: winner and loser of a lossy collapse must resolve to the same
                    // canonical destination id. Any other reason names a conflict whose loser must
                    // own an allocated id instead.
                    if (!lossyCollapse) {
                        throw new IllegalStateException("Alias for canonical id " + canonicalId
                                + " records reason '" + alias.reason() + "' but loser "
                                + alias.loserSourceId() + " resolves to canonical id "
                                + loser.assignedId() + "; only '" + AliasRecord.REASON_LOSSY_COLLAPSE
                                + "' may share a canonical id");
                    }
                    if (loser.origin() != MatchOrigin.OFFICIAL_LOSSY) {
                        throw new IllegalStateException("Canonical alias " + alias.loserSourceId()
                                + " must be OFFICIAL_LOSSY, not " + loser.origin());
                    }
                    if (loser.droppedProperties().isEmpty()) {
                        throw new IllegalStateException("Lossy alias " + alias.loserSourceId()
                                + " has no dropped properties");
                    }
                } else {
                    // A lossy collapse asserts both source states resolve to one canonical id. If the
                    // loser owns an allocated id, the alias misrepresents that relationship.
                    if (lossyCollapse) {
                        throw new IllegalStateException("Lossy alias " + alias.loserSourceId()
                                + " resolves to allocated id " + loser.assignedId()
                                + " instead of canonical id " + canonicalId);
                    }
                    if (loser.origin() != MatchOrigin.VANILLA_EXTENSION
                            && loser.origin() != MatchOrigin.CUSTOM) {
                        throw new IllegalStateException("Allocated alias " + alias.loserSourceId()
                                + " has unexpected origin " + loser.origin());
                    }
                }
            }

            for (MatchRecord record : group) {
                if (record.source().sourceId() == owner.source().sourceId()) {
                    continue;
                }
                if (record.origin() != MatchOrigin.OFFICIAL_LOSSY) {
                    throw new IllegalStateException("Only lossy aliases may share canonical id "
                            + canonicalId + "; source " + record.source().sourceId()
                            + " is " + record.origin());
                }
                if (record.droppedProperties().isEmpty()) {
                    throw new IllegalStateException("Canonical alias " + record.source().sourceId()
                            + " has no dropped properties");
                }
                boolean documented = false;
                for (AliasRecord alias : canonicalAliases) {
                    if (alias.winnerSourceId() == owner.source().sourceId()
                            && alias.loserSourceId() == record.source().sourceId()) {
                        documented = true;
                        break;
                    }
                }
                if (!documented) {
                    throw new IllegalStateException("Lossy alias " + record.source().sourceId()
                            + " sharing canonical id " + canonicalId + " has no AliasRecord");
                }
            }
        }

        for (int canonicalId : aliasesByCanonicalId.keySet()) {
            if (!canonicalRecords.containsKey(canonicalId)) {
                throw new IllegalStateException("Alias references canonical id " + canonicalId
                        + " that no record uses");
            }
        }
    }

    public String canonicalReference() {
        return canonicalReference;
    }

    public String sourceVersion() {
        return sourceVersion;
    }

    public List<MatchRecord> records() {
        return records;
    }

    public Map<MatchOrigin, Integer> counts() {
        return counts;
    }

    public int count(MatchOrigin origin) {
        return counts.getOrDefault(origin, 0);
    }

    public List<AliasRecord> aliases() {
        return aliases;
    }

    public List<DegradationRecord> degradations() {
        return degradations;
    }

    public List<String> allowlistErrors() {
        return allowlistErrors;
    }

    public boolean allowlistAccepted() {
        return allowlistErrors.isEmpty();
    }

    public int allocatedFirstId() {
        return allocatedFirstId;
    }

    public int allocatedLastId() {
        return allocatedLastId;
    }

    public int allocatedCount() {
        return count(MatchOrigin.VANILLA_EXTENSION) + count(MatchOrigin.CUSTOM);
    }

    public int canonicalIdsClaimed() {
        return canonicalIdsClaimed;
    }

    public int aliasCount() {
        return aliases.size();
    }

    /**
     * Aliases whose loser shares the owner's canonical id because an allowlisted property was
     * dropped. These never consume an allocated id.
     */
    public int lossyAliasCount() {
        return lossyAliasCount;
    }

    /**
     * Aliases whose loser lost a lossless conflict and received its own extension/custom id.
     */
    public int allocatedAliasCount() {
        return allocatedAliasCount;
    }

    public Map<String, Integer> droppedPropertyCounts() {
        return droppedPropertyCounts;
    }

    /**
     * Per-property counts of verified source defaults omitted from recovered states.
     */
    public Map<String, Integer> defaultOmittedPropertyCounts() {
        return defaultOmittedPropertyCounts;
    }

    /**
     * Total number of omitted default property instances across all records.
     */
    public int defaultOmittedPropertyCount() {
        int total = 0;
        for (int count : defaultOmittedPropertyCounts.values()) {
            total += count;
        }
        return total;
    }

    public int defaultOmittedPropertyCount(String property) {
        return defaultOmittedPropertyCounts.getOrDefault(property, 0);
    }

    /**
     * Per-stage counts. This distinguishes verified default omission from ordinary default
     * projection and from exact matches.
     */
    public Map<MatchMethod, Integer> methodCounts() {
        return methodCounts;
    }

    public int methodCount(MatchMethod method) {
        return methodCounts.getOrDefault(method, 0);
    }

    public int total() {
        return records.size();
    }

    /**
     * Writes a deterministic JSON summary with up to {@code samplesPerOrigin} sample records for
     * each origin. All aliases and degradation records are included.
     */
    public String toJson(int samplesPerOrigin) {
        if (samplesPerOrigin < 0) {
            throw new IllegalArgumentException("Negative sample count");
        }

        StringBuilder json = new StringBuilder();
        json.append("{\n");
        json.append("  \"canonicalReference\": ").append(string(canonicalReference)).append(",\n");
        json.append("  \"sourceVersion\": ").append(string(sourceVersion)).append(",\n");
        json.append("  \"allowlist\": {\"accepted\": ").append(allowlistErrors.isEmpty())
                .append(", \"errors\": ").append(stringList(allowlistErrors)).append("},\n");
        json.append("  \"counts\": ").append(originCounts()).append(",\n");
        json.append("  \"methods\": ").append(methodCountsJson()).append(",\n");
        json.append("  \"total\": ").append(records.size()).append(",\n");
        json.append("  \"canonicalIdsClaimed\": ").append(canonicalIdsClaimed).append(",\n");
        json.append("  \"allocated\": {\"count\": ").append(allocatedCount())
                .append(", \"firstId\": ").append(allocatedCount() == 0 ? "null" : allocatedFirstId)
                .append(", \"lastId\": ").append(allocatedCount() == 0 ? "null" : allocatedLastId)
                .append("},\n");
        json.append("  \"droppedProperties\": ").append(integerMap(droppedPropertyCounts)).append(",\n");
        json.append("  \"defaultOmittedProperties\": ").append(integerMap(defaultOmittedPropertyCounts)).append(",\n");
        json.append("  \"aliasCounts\": {\"lossy\": ").append(lossyAliasCount)
                .append(", \"allocated\": ").append(allocatedAliasCount).append("},\n");

        json.append("  \"aliases\": [");
        for (int i = 0; i < aliases.size(); i++) {
            AliasRecord alias = aliases.get(i);
            if (i > 0) {
                json.append(',');
            }
            json.append("\n    {\"canonicalId\": ").append(alias.canonicalId())
                    .append(", \"targetBlock\": ").append(string(alias.targetBlock()))
                    .append(", \"winnerSourceId\": ").append(alias.winnerSourceId())
                    .append(", \"winner\": ").append(string(alias.winner()))
                    .append(", \"loserSourceId\": ").append(alias.loserSourceId())
                    .append(", \"loser\": ").append(string(alias.loser()))
                    .append(", \"reason\": ").append(string(alias.reason())).append('}');
        }
        json.append(aliases.isEmpty() ? "],\n" : "\n  ],\n");

        json.append("  \"degradations\": [");
        for (int i = 0; i < degradations.size(); i++) {
            DegradationRecord degradation = degradations.get(i);
            if (i > 0) {
                json.append(',');
            }
            json.append("\n    {\"sourceId\": ").append(degradation.sourceId())
                    .append(", \"sourceState\": ").append(string(degradation.sourceState()))
                    .append(", \"targetBlock\": ").append(string(degradation.targetBlock()))
                    .append(", \"property\": ").append(string(degradation.property()))
                    .append(", \"value\": ").append(string(degradation.value()))
                    .append(", \"note\": ").append(string(degradation.note()))
                    .append(", \"origin\": ").append(string(degradation.origin().name())).append('}');
        }
        json.append(degradations.isEmpty() ? "],\n" : "\n  ],\n");

        json.append("  \"samples\": {");
        boolean firstOrigin = true;
        for (MatchOrigin origin : MatchOrigin.values()) {
            if (!firstOrigin) {
                json.append(',');
            }
            firstOrigin = false;

            json.append("\n    ").append(string(origin.name())).append(": [");
            int written = 0;
            for (MatchRecord record : records) {
                if (record.origin() != origin || written >= samplesPerOrigin) {
                    continue;
                }
                if (written > 0) {
                    json.append(',');
                }
                json.append("\n      {\"sourceId\": ").append(record.source().sourceId())
                        .append(", \"source\": ").append(string(record.sourceIdentifier()))
                        .append(", \"origin\": ").append(string(record.origin().name()))
                        .append(", \"method\": ").append(string(record.method().name()))
                        .append(", \"targetBlock\": ").append(string(record.targetBlock()))
                        .append(", \"assignedId\": ").append(record.assignedId())
                        .append(", \"sourceProperties\": ").append(stringMap(record.sourceProperties()))
                        .append(", \"javaProperties\": ").append(stringMap(record.javaProperties()))
                        .append(", \"droppedProperties\": ").append(stringMap(record.droppedProperties()))
                        .append(", \"defaultOmittedProperties\": ").append(stringMap(record.defaultOmittedProperties()))
                        .append('}');
                written++;
            }
            if (written > 0) {
                json.append('\n').append("    ");
            }
            json.append(']');
        }
        json.append("\n  }\n}\n");
        return json.toString();
    }

    public String toJson() {
        return toJson(5);
    }

    private String originCounts() {
        StringBuilder result = new StringBuilder("{");
        boolean first = true;
        for (MatchOrigin origin : MatchOrigin.values()) {
            if (!first) {
                result.append(", ");
            }
            result.append(string(origin.name())).append(": ").append(counts.get(origin));
            first = false;
        }
        return result.append('}').toString();
    }

    private String methodCountsJson() {
        StringBuilder result = new StringBuilder("{");
        boolean first = true;
        for (MatchMethod method : MatchMethod.values()) {
            if (!first) {
                result.append(", ");
            }
            result.append(string(method.name())).append(": ").append(methodCounts.get(method));
            first = false;
        }
        return result.append('}').toString();
    }

    private static String stringList(List<String> values) {
        StringBuilder result = new StringBuilder("[");
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                result.append(", ");
            }
            result.append(string(values.get(i)));
        }
        return result.append(']').toString();
    }

    private static String stringMap(Map<String, String> map) {
        StringBuilder result = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, String> entry : map.entrySet()) {
            if (!first) {
                result.append(", ");
            }
            result.append(string(entry.getKey())).append(": ").append(string(entry.getValue()));
            first = false;
        }
        return result.append('}').toString();
    }

    private static String integerMap(Map<String, Integer> map) {
        StringBuilder result = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Integer> entry : map.entrySet()) {
            if (!first) {
                result.append(", ");
            }
            result.append(string(entry.getKey())).append(": ").append(entry.getValue());
            first = false;
        }
        return result.append('}').toString();
    }

    private static String string(String value) {
        if (value == null) {
            return "null";
        }
        StringBuilder result = new StringBuilder(value.length() + 2).append('"');
        for (int i = 0; i < value.length(); i++) {
            char character = value.charAt(i);
            switch (character) {
                case '"' -> result.append("\\\"");
                case '\\' -> result.append("\\\\");
                case '\n' -> result.append("\\n");
                case '\r' -> result.append("\\r");
                case '\t' -> result.append("\\t");
                default -> {
                    if (character < 0x20) {
                        result.append(String.format("\\u%04x", (int) character));
                    } else {
                        result.append(character);
                    }
                }
            }
        }
        return result.append('"').toString();
    }
}
