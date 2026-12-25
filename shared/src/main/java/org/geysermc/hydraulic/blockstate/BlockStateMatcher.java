package org.geysermc.hydraulic.blockstate;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Applies the agreed one-way matching pipeline:
 * normalize -> versioned block-scoped lossy projection -> exact -> verified default omission ->
 * default-property projection -> forward rename -> extension/custom classification.
 *
 * <p>Default omission is deliberately narrow. A property is omitted only when</p>
 * <ol>
 *     <li>the canonical schema for the same block does not declare it, and</li>
 *     <li>the source value equals the block's verified {@code defaultBlockState()} value exported
 *     from the live source runtime.</li>
 * </ol>
 *
 * <p>Everything else is left untouched: non-default extra properties keep the state an extension,
 * unknown properties are never discarded, and an empty {@link SourceDefaults} disables omission
 * entirely.</p>
 */
public final class BlockStateMatcher {
    private final CanonicalTable table;
    private final LossyProjectionAllowlist allowlist;
    private final SourceDefaults defaults;
    private final Map<String, String> renames;

    public BlockStateMatcher(CanonicalTable table, LossyProjectionAllowlist allowlist) {
        this(table, allowlist, BlockRenames.renames(), SourceDefaults.empty());
    }

    public BlockStateMatcher(CanonicalTable table, LossyProjectionAllowlist allowlist, Map<String, String> renames) {
        this(table, allowlist, renames, SourceDefaults.empty());
    }

    public BlockStateMatcher(CanonicalTable table,
                             LossyProjectionAllowlist allowlist,
                             Map<String, String> renames,
                             SourceDefaults defaults) {
        this.table = Objects.requireNonNull(table, "table");
        this.allowlist = Objects.requireNonNull(allowlist, "allowlist");
        this.defaults = Objects.requireNonNull(defaults, "defaults");

        TreeMap<String, String> renameCopy = new TreeMap<>();
        for (Map.Entry<String, String> entry : renames.entrySet()) {
            String from = BlockStateIdentifier.normalizeBlock(entry.getKey());
            String to = BlockStateIdentifier.normalizeBlock(entry.getValue());
            if (from.equals(to)) {
                throw new IllegalArgumentException("Rename maps " + from + " to itself");
            }
            renameCopy.put(from, to);
        }
        this.renames = Collections.unmodifiableMap(renameCopy);
    }

    public MatchPlan match(SourceBlockStateRegistry registry) {
        Objects.requireNonNull(registry, "registry");

        List<MatchCandidate> exact = new ArrayList<>();
        List<MatchCandidate> defaultOmitted = new ArrayList<>();
        List<MatchCandidate> defaultProjected = new ArrayList<>();
        List<MatchCandidate> renamed = new ArrayList<>();
        List<MatchCandidate> extensions = new ArrayList<>();
        List<MatchCandidate> customs = new ArrayList<>();

        for (SourceBlockState source : registry.states()) {
            MatchCandidate candidate = matchOne(source);
            switch (candidate.method()) {
                case EXACT -> exact.add(candidate);
                case DEFAULT_OMISSION -> defaultOmitted.add(candidate);
                case DEFAULT_PROJECTION -> defaultProjected.add(candidate);
                case RENAME_EXACT, RENAME_DEFAULT -> renamed.add(candidate);
                case EXTENSION -> extensions.add(candidate);
                case CUSTOM -> customs.add(candidate);
            }
        }

        return new MatchPlan(exact, defaultOmitted, defaultProjected, renamed, extensions, customs);
    }

    private MatchCandidate matchOne(SourceBlockState source) {
        ProjectionResult projection = allowlist.project(source.state(), table);
        BlockStateIdentifier projected = projection.state();
        Map<String, String> dropped = projection.droppedProperties();

        CanonicalBlockState exact = exact(projected);
        if (exact != null) {
            return official(source, MatchMethod.EXACT, projected, exact, dropped, Map.of());
        }

        Map<String, String> omitted = verifiedDefaultOmission(projected);
        if (!omitted.isEmpty()) {
            BlockStateIdentifier reduced = without(projected, omitted);
            CanonicalBlockState recovered = exact(reduced);
            if (recovered == null) {
                recovered = defaultProjection(reduced);
            }
            if (recovered != null) {
                return official(source, MatchMethod.DEFAULT_OMISSION, projected, recovered, dropped, omitted);
            }
        }

        CanonicalBlockState recovered = defaultProjection(projected);
        if (recovered != null) {
            return official(source, MatchMethod.DEFAULT_PROJECTION, projected, recovered, dropped, Map.of());
        }

        String renamedBlock = renames.get(projected.block());
        if (renamedBlock != null) {
            BlockStateIdentifier renamedState = projected.withBlock(renamedBlock);
            CanonicalBlockState renamedExact = exact(renamedState);
            if (renamedExact != null) {
                return official(source, MatchMethod.RENAME_EXACT, projected, renamedExact, dropped, Map.of());
            }

            CanonicalBlockState renamedRecovered = defaultProjection(renamedState);
            if (renamedRecovered != null) {
                return official(source, MatchMethod.RENAME_DEFAULT, projected, renamedRecovered, dropped, Map.of());
            }
        }

        if (table.hasBlock(projected.block())) {
            return fallback(source, MatchMethod.EXTENSION, projected, dropped);
        }
        return fallback(source, MatchMethod.CUSTOM, projected, dropped);
    }

    /**
     * Returns the source properties that may be omitted: absent from the canonical block schema and
     * equal to the verified source default for that block. Returns an empty map when the block has
     * no verified defaults, so omission never guesses.
     */
    private Map<String, String> verifiedDefaultOmission(BlockStateIdentifier state) {
        CanonicalBlockSchema schema = table.schema(state.block());
        if (schema == null) {
            return Map.of();
        }
        Map<String, String> verifiedDefaults = defaults.propertiesFor(state.block());
        if (verifiedDefaults.isEmpty()) {
            return Map.of();
        }

        TreeMap<String, String> omitted = new TreeMap<>();
        for (Map.Entry<String, String> property : state.properties().entrySet()) {
            String name = property.getKey();
            if (schema.declares(name)) {
                continue;
            }
            String verifiedDefault = verifiedDefaults.get(name);
            if (verifiedDefault != null && verifiedDefault.equals(property.getValue())) {
                omitted.put(name, property.getValue());
            }
        }
        return omitted;
    }

    private static BlockStateIdentifier without(BlockStateIdentifier state, Map<String, String> omitted) {
        TreeMap<String, String> remaining = new TreeMap<>(state.properties());
        remaining.keySet().removeAll(omitted.keySet());
        return new BlockStateIdentifier(state.block(), remaining);
    }

    private CanonicalBlockState exact(BlockStateIdentifier state) {
        Integer id = table.findExact(state);
        return id == null ? null : table.require(id);
    }

    /**
     * Fills every canonical property that the source state does not carry with its canonical
     * default, then performs an exact lookup. Source properties outside the canonical schema make
     * recovery impossible (they are never silently discarded).
     */
    private CanonicalBlockState defaultProjection(BlockStateIdentifier state) {
        CanonicalBlockSchema schema = table.schema(state.block());
        if (schema == null) {
            return null;
        }

        for (Map.Entry<String, String> property : state.properties().entrySet()) {
            if (!schema.accepts(property.getKey(), property.getValue())) {
                return null;
            }
        }

        TreeMap<String, String> filled = new TreeMap<>(state.properties());
        for (String property : schema.propertyNames()) {
            if (filled.containsKey(property)) {
                continue;
            }
            String defaultValue = schema.defaultValue(property);
            if (defaultValue == null) {
                return null;
            }
            filled.put(property, defaultValue);
        }

        return exact(new BlockStateIdentifier(state.block(), filled));
    }

    private static MatchCandidate official(SourceBlockState source,
                                           MatchMethod method,
                                           BlockStateIdentifier projected,
                                           CanonicalBlockState canonical,
                                           Map<String, String> dropped,
                                           Map<String, String> defaultOmitted) {
        return new MatchCandidate(
                source,
                method,
                canonical.id(),
                projected,
                canonical.state(),
                canonical.state().properties(),
                dropped,
                defaultOmitted
        );
    }

    private static MatchCandidate fallback(SourceBlockState source,
                                           MatchMethod method,
                                           BlockStateIdentifier projected,
                                           Map<String, String> dropped) {
        return new MatchCandidate(
                source,
                method,
                null,
                projected,
                null,
                projected.properties(),
                dropped,
                Map.of()
        );
    }
}
