package org.geysermc.hydraulic.blockstate;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * Offline Phase 1 orchestrator: guard, projection, matching, deterministic conflict resolution,
 * allocation and reporting.
 */
public final class OfflineMatchEngine {
    private final CanonicalTable table;
    private final LossyProjectionAllowlist allowlist;
    private final SourceDefaults defaults;

    /**
     * Runs with the bundled, hash-verified source defaults, so verified-default omission is active.
     */
    public OfflineMatchEngine(CanonicalTable table, LossyProjectionAllowlist allowlist) {
        this(table, allowlist, SourceDefaultsLoader.loadBundled());
    }

    /**
     * Runs with explicit defaults. Pass {@link SourceDefaults#empty()} to disable omission.
     */
    public OfflineMatchEngine(CanonicalTable table,
                              LossyProjectionAllowlist allowlist,
                              SourceDefaults defaults) {
        this.table = Objects.requireNonNull(table, "table");
        this.allowlist = Objects.requireNonNull(allowlist, "allowlist");
        this.defaults = Objects.requireNonNull(defaults, "defaults");
    }

    public MatchReport run(SourceBlockStateRegistry registry) {
        Objects.requireNonNull(registry, "registry");
        MatchingGuard.verify(registry.metadata());
        verifyDefaults(registry.metadata());

        List<String> allowlistErrors = allowlist.validate(table, registry);
        LossyProjectionAllowlist effectiveAllowlist = allowlistErrors.isEmpty()
                ? allowlist
                : LossyProjectionAllowlist.empty();

        MatchPlan plan = new BlockStateMatcher(table, effectiveAllowlist, BlockRenames.renames(), defaults)
                .match(registry);

        List<MatchCandidate> official = new ArrayList<>();
        List<MatchCandidate> fallback = new ArrayList<>();
        List<AliasRecord> aliases = new ArrayList<>();
        List<MatchCandidate> lossy = new ArrayList<>();
        Map<Integer, MatchCandidate> claimed = new TreeMap<>();

        // Lossless candidates resolve first, in stage order. This preserves exact > default
        // omission > default projection > rename and keeps DEFAULT_OMISSION recovered.
        resolveLossless(plan.exact(), lossy, claimed, official, fallback, aliases, table,
                "exact conflict");
        resolveLossless(plan.defaultOmitted(), lossy, claimed, official, fallback, aliases, table,
                "default-omission conflict");
        resolveLossless(plan.defaultProjected(), lossy, claimed, official, fallback, aliases, table,
                "default-projection conflict");
        resolveLossless(plan.renamed(), lossy, claimed, official, fallback, aliases, table,
                "rename conflict");

        // Every lossy match shares its canonical id with the owner. It never falls back to an
        // allocated extension/custom id, regardless of the lexicographic ordering.
        resolveLossy(lossy, claimed, official, aliases);

        fallback.addAll(plan.extensions());
        fallback.addAll(plan.customs());

        verifyDistinctFallbackTargets(fallback);

        ExtensionAllocator allocator = new ExtensionAllocator(
                table.lastId() + 1,
                ExtensionAllocator.MAX_BLOCK_STATE_ID
        );
        ExtensionAllocator.AllocationResult allocation = allocator.allocateAll(
                fallback.stream().map(MatchCandidate::projectedState).toList()
        );

        List<MatchRecord> records = new ArrayList<>(official.size() + fallback.size());
        for (MatchCandidate candidate : official) {
            records.add(new MatchRecord(
                    candidate.source(),
                    originFor(candidate),
                    candidate.method(),
                    candidate.targetBlock(),
                    candidate.canonicalId(),
                    candidate.source().sourceProperties(),
                    candidate.javaProperties(),
                    candidate.droppedProperties(),
                    candidate.defaultOmittedProperties()
            ));
        }
        for (MatchCandidate candidate : fallback) {
            Integer assignedId = allocation.ids().get(candidate.projectedState());
            if (assignedId == null) {
                throw new IllegalStateException("Missing allocation for " + candidate.rawIdentifier());
            }
            MatchOrigin origin = candidate.method() == MatchMethod.CUSTOM
                    ? MatchOrigin.CUSTOM
                    : MatchOrigin.VANILLA_EXTENSION;
            records.add(new MatchRecord(
                    candidate.source(),
                    origin,
                    candidate.method(),
                    candidate.targetBlock(),
                    assignedId,
                    candidate.source().sourceProperties(),
                    candidate.javaProperties(),
                    candidate.droppedProperties(),
                    candidate.defaultOmittedProperties()
            ));
        }

        if (records.size() != registry.states().size()) {
            throw new IllegalStateException("Matcher produced " + records.size() + " records for "
                    + registry.states().size() + " source states");
        }

        List<DegradationRecord> degradations = new ArrayList<>();
        for (MatchRecord record : records) {
            for (Map.Entry<String, String> dropped : record.droppedProperties().entrySet()) {
                degradations.add(new DegradationRecord(
                        record.source().sourceId(),
                        record.sourceIdentifier(),
                        record.targetBlock(),
                        dropped.getKey(),
                        dropped.getValue(),
                        StructuralProperties.degradationNote(dropped.getKey()),
                        record.origin()
                ));
            }
        }

        return new MatchReport(
                table.metadata().referenceVersion(),
                registry.metadata().sourceVersion(),
                records,
                aliases,
                degradations,
                allowlistErrors,
                allocation.firstId(),
                allocation.lastId()
        );
    }

    /**
     * Splits a stage bucket into lossless and lossy candidates. Lossless candidates go through the
     * strict, stage-ordered conflict resolution; lossy candidates are resolved separately so they
     * can share canonical ids instead of consuming extension ids.
     */
    private static void resolveLossless(List<MatchCandidate> candidates,
                                        List<MatchCandidate> lossy,
                                        Map<Integer, MatchCandidate> claimed,
                                        List<MatchCandidate> official,
                                        List<MatchCandidate> fallback,
                                        List<AliasRecord> aliases,
                                        CanonicalTable table,
                                        String reason) {
        List<MatchCandidate> lossless = new ArrayList<>(candidates.size());
        for (MatchCandidate candidate : candidates) {
            if (candidate.lossy()) {
                lossy.add(candidate);
            } else {
                lossless.add(candidate);
            }
        }
        resolveStrict(lossless, claimed, official, fallback, aliases, table, reason);
    }

    /**
     * Resolves lossless canonical-id collisions deterministically: earlier stages already claim
     * their ids, then the lexicographically smallest source identifier wins. Every remaining
     * candidate becomes an extension (canonical block) or custom (non-canonical block) state.
     */
    private static void resolveStrict(List<MatchCandidate> candidates,
                                      Map<Integer, MatchCandidate> claimed,
                                      List<MatchCandidate> official,
                                      List<MatchCandidate> fallback,
                                      List<AliasRecord> aliases,
                                      CanonicalTable table,
                                      String reason) {
        for (Map.Entry<Integer, List<MatchCandidate>> entry : group(candidates).entrySet()) {
            int canonicalId = entry.getKey();
            List<MatchCandidate> group = new ArrayList<>(entry.getValue());
            group.sort(Comparator.comparing(MatchCandidate::rawIdentifier)
                    .thenComparingInt(candidate -> candidate.source().sourceId()));

            Set<String> rawIdentifiers = new HashSet<>();
            for (MatchCandidate candidate : group) {
                if (!rawIdentifiers.add(candidate.rawIdentifier())) {
                    throw new IllegalStateException("Duplicate source state " + candidate.rawIdentifier()
                            + " maps to canonical id " + canonicalId);
                }
            }

            MatchCandidate incumbent = claimed.get(canonicalId);
            MatchCandidate winner;
            if (incumbent == null) {
                winner = group.get(0);
                claimed.put(canonicalId, winner);
                official.add(winner);
            } else {
                winner = incumbent;
            }

            for (MatchCandidate candidate : group) {
                if (candidate == winner) {
                    continue;
                }
                aliases.add(new AliasRecord(
                        canonicalId,
                        candidate.targetBlock(),
                        winner.source().sourceId(),
                        winner.rawIdentifier(),
                        candidate.source().sourceId(),
                        candidate.rawIdentifier(),
                        reason
                ));

                MatchMethod fallbackMethod = table.hasBlock(candidate.projectedState().block())
                        ? MatchMethod.EXTENSION
                        : MatchMethod.CUSTOM;
                fallback.add(candidate.asFallback(fallbackMethod));
            }
        }
    }

    /**
     * Resolves lossy candidates without ever allocating an extension id. The first lossless owner
     * of a canonical id wins; otherwise the lexicographically smallest lossy identifier owns it.
     * Every other lossy candidate keeps the same canonical id and is recorded as an explicit alias.
     */
    private static void resolveLossy(List<MatchCandidate> candidates,
                                     Map<Integer, MatchCandidate> claimed,
                                     List<MatchCandidate> official,
                                     List<AliasRecord> aliases) {
        for (Map.Entry<Integer, List<MatchCandidate>> entry : group(candidates).entrySet()) {
            int canonicalId = entry.getKey();
            List<MatchCandidate> group = new ArrayList<>(entry.getValue());
            group.sort(Comparator.comparing(MatchCandidate::rawIdentifier)
                    .thenComparingInt(candidate -> candidate.source().sourceId()));

            Set<String> rawIdentifiers = new HashSet<>();
            for (MatchCandidate candidate : group) {
                if (!rawIdentifiers.add(candidate.rawIdentifier())) {
                    throw new IllegalStateException("Duplicate source state " + candidate.rawIdentifier()
                            + " maps to canonical id " + canonicalId);
                }
            }

            MatchCandidate owner = claimed.get(canonicalId);
            if (owner == null) {
                owner = group.get(0);
                claimed.put(canonicalId, owner);
                official.add(owner);
            }

            for (MatchCandidate candidate : group) {
                if (candidate == owner) {
                    continue;
                }
                official.add(candidate);
                aliases.add(new AliasRecord(
                        canonicalId,
                        candidate.targetBlock(),
                        owner.source().sourceId(),
                        owner.rawIdentifier(),
                        candidate.source().sourceId(),
                        candidate.rawIdentifier(),
                        AliasRecord.REASON_LOSSY_COLLAPSE
                ));
            }
        }
    }

    /**
     * Two source states that project to the same extension/custom target cannot both be represented
     * by distinct ids. This is a malformed input or an over-aggressive lossy projection, so it fails
     * closed instead of silently sharing an id.
     */
    private static void verifyDistinctFallbackTargets(List<MatchCandidate> fallback) {
        Map<BlockStateIdentifier, MatchCandidate> targets = new HashMap<>();
        for (MatchCandidate candidate : fallback) {
            MatchCandidate existing = targets.putIfAbsent(candidate.projectedState(), candidate);
            if (existing != null) {
                throw new IllegalStateException("Source states " + existing.rawIdentifier() + " (id "
                        + existing.source().sourceId() + ") and " + candidate.rawIdentifier() + " (id "
                        + candidate.source().sourceId() + ") project to the same extension state "
                        + candidate.projectedState());
            }
        }
    }

    private static Map<Integer, List<MatchCandidate>> group(List<MatchCandidate> candidates) {
        TreeMap<Integer, List<MatchCandidate>> result = new TreeMap<>();
        for (MatchCandidate candidate : candidates) {
            if (candidate.canonicalId() == null) {
                throw new IllegalArgumentException("Official candidate is missing a canonical id");
            }
            result.computeIfAbsent(candidate.canonicalId(), id -> new ArrayList<>()).add(candidate);
        }
        return result;
    }

    private static MatchOrigin originFor(MatchCandidate candidate) {
        if (!candidate.droppedProperties().isEmpty()) {
            return MatchOrigin.OFFICIAL_LOSSY;
        }
        return switch (candidate.method()) {
            case EXACT -> MatchOrigin.OFFICIAL_EXACT;
            case DEFAULT_OMISSION, DEFAULT_PROJECTION -> MatchOrigin.OFFICIAL_RECOVERED;
            case RENAME_EXACT, RENAME_DEFAULT -> MatchOrigin.OFFICIAL_RENAMED;
            case EXTENSION -> MatchOrigin.VANILLA_EXTENSION;
            case CUSTOM -> MatchOrigin.CUSTOM;
        };
    }

    /**
     * Verified defaults are version-bound. An empty map disables omission and is never checked.
     */
    private void verifyDefaults(SourceRegistryMetadata metadata) {
        if (defaults.isEmpty()) {
            return;
        }
        if (!defaults.sourceVersion().equals(metadata.sourceVersion())) {
            throw new VersionMismatchException("Verified source defaults were exported from "
                    + defaults.sourceVersion() + "; the source registry is "
                    + metadata.sourceVersion());
        }
    }
}
