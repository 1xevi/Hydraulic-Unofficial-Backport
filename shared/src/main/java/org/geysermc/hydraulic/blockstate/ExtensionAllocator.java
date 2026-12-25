package org.geysermc.hydraulic.blockstate;

import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Deterministic allocator for states that have no canonical id.
 *
 * <p>Allocation works on the unique, lexicographically sorted target identifiers, so the result is
 * independent of registry iteration order. It starts immediately after the canonical table and uses
 * every id in sequence, leaving no order-dependent gaps. Exhaustion throws explicitly.</p>
 *
 * <p>The ids produced here are destination/canonical ids: they live in the same space as
 * {@link CanonicalBlockState#id()} and are consumed by Geyser's block-state tables. They are not
 * source ids and must never be used in place of {@link SourceBlockState#sourceId()}. Keeping the
 * two spaces separate is required because the current source and destination ranges overlap
 * numerically.</p>
 */
public final class ExtensionAllocator {
    /**
     * Last id of the current canonical-plus-fallback union: {@code 35,723} canonical states plus
     * {@code 472,231} allocated fallback states. This is a dataset fact, not a limit.
     */
    public static final int CURRENT_UNION_LAST_ID = 507_953;

    /**
     * Highest destination id that still fits the 19-bit direct/global palette used by the current
     * destination registry ({@code 2^19 - 1 = 524,287}).
     *
     * <p>This is an encoding-compatibility ceiling, not a Geyser, Minecraft, or protocol hard limit.
     * {@code SimpleBitStorage}/{@code BitStorage} accept 1–32 bits, so a caller may pass a larger
     * {@code lastId} explicitly when a wider palette is acceptable. The value applies to
     * destination/canonical ids only; it says nothing about the source registry's id range.</p>
     */
    public static final int MAX_BLOCK_STATE_ID = 524_287;

    private final int firstId;
    private final int lastId;

    public ExtensionAllocator(int firstId, int lastId) {
        if (firstId < 0) {
            throw new IllegalArgumentException("Negative first id");
        }
        if (lastId < firstId - 1) {
            throw new IllegalArgumentException("Invalid allocator range " + firstId + "-" + lastId);
        }
        this.firstId = firstId;
        this.lastId = lastId;
    }

    public AllocationResult allocateAll(Collection<BlockStateIdentifier> states) {
        Objects.requireNonNull(states, "states");

        TreeSet<BlockStateIdentifier> unique = new TreeSet<>(states);
        long capacity = (long) lastId - firstId + 1;
        if (unique.size() > capacity) {
            throw new AllocationExhaustedException(unique.size(), firstId, lastId);
        }

        TreeMap<BlockStateIdentifier, Integer> result = new TreeMap<>();
        int next = firstId;
        for (BlockStateIdentifier state : unique) {
            result.put(state, next++);
        }

        int allocatedFirst = result.isEmpty() ? -1 : firstId;
        int allocatedLast = result.isEmpty() ? -1 : next - 1;
        return new AllocationResult(result, allocatedFirst, allocatedLast);
    }

    public int firstId() {
        return firstId;
    }

    public int lastId() {
        return lastId;
    }

    public record AllocationResult(
            Map<BlockStateIdentifier, Integer> ids,
            int firstId,
            int lastId
    ) {
        public AllocationResult {
            Objects.requireNonNull(ids, "ids");
            TreeMap<BlockStateIdentifier, Integer> copy = new TreeMap<>(ids);
            ids = Collections.unmodifiableMap(copy);

            if (ids.isEmpty()) {
                if (firstId != -1 || lastId != -1) {
                    throw new IllegalArgumentException("Empty allocation must use -1 range markers");
                }
            } else {
                int min = copy.values().stream().mapToInt(Integer::intValue).min().orElseThrow();
                int max = copy.values().stream().mapToInt(Integer::intValue).max().orElseThrow();
                if (min != firstId || max != lastId) {
                    throw new IllegalArgumentException("Allocation range does not match ids");
                }
                if (copy.values().stream().distinct().count() != copy.size()) {
                    throw new IllegalArgumentException("Duplicate allocated ids");
                }
            }
        }

        public int count() {
            return ids.size();
        }
    }
}
