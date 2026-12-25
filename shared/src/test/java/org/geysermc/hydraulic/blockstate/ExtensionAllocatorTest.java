package org.geysermc.hydraulic.blockstate;

import org.junit.jupiter.api.Test;

import java.util.AbstractList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExtensionAllocatorTest {
    private static final int FIRST_ALLOCATED_ID = 35_723;

    private static BlockStateIdentifier id(String value) {
        return BlockStateIdentifier.parse(value);
    }

    /**
     * Lazily builds {@code count} unique, structurally ordered identifiers. Keeping it lazy avoids
     * retaining a second half-million-element list on top of the allocator's own sorted set.
     */
    private static List<BlockStateIdentifier> states(int count) {
        return new AbstractList<>() {
            @Override
            public BlockStateIdentifier get(int index) {
                if (index < 0 || index >= count) {
                    throw new IndexOutOfBoundsException("index " + index + ", size " + count);
                }
                return new BlockStateIdentifier("minecraft:test_state_" + index, Map.of());
            }

            @Override
            public int size() {
                return count;
            }
        };
    }

    @Test
    void allocatesInIdentifierOrderWithNoGaps() {
        ExtensionAllocator allocator = new ExtensionAllocator(100, 200);
        ExtensionAllocator.AllocationResult result = allocator.allocateAll(List.of(
                id("minecraft:z|a=1"),
                id("minecraft:a|a=1"),
                id("minecraft:b|a=1")
        ));

        assertEquals(100, result.firstId());
        assertEquals(102, result.lastId());
        assertEquals(100, result.ids().get(id("minecraft:a|a=1")));
        assertEquals(101, result.ids().get(id("minecraft:b|a=1")));
        assertEquals(102, result.ids().get(id("minecraft:z|a=1")));
    }

    @Test
    void allocationIsIndependentOfInputOrder() {
        List<BlockStateIdentifier> forward = List.of(
                id("minecraft:a|a=1"),
                id("minecraft:b|a=1"),
                id("minecraft:c|a=1")
        );
        List<BlockStateIdentifier> reversed = List.of(
                id("minecraft:c|a=1"),
                id("minecraft:b|a=1"),
                id("minecraft:a|a=1")
        );

        ExtensionAllocator.AllocationResult first = new ExtensionAllocator(100, 200).allocateAll(forward);
        ExtensionAllocator.AllocationResult second = new ExtensionAllocator(100, 200).allocateAll(reversed);

        assertEquals(first.ids(), second.ids());
        assertEquals(first.firstId(), second.firstId());
        assertEquals(first.lastId(), second.lastId());
    }

    @Test
    void capacityExhaustionFailsExplicitly() {
        List<BlockStateIdentifier> states = List.of(
                id("minecraft:a|a=1"),
                id("minecraft:b|a=1"),
                id("minecraft:c|a=1"),
                id("minecraft:d|a=1"),
                id("minecraft:e|a=1"),
                id("minecraft:f|a=1"),
                id("minecraft:g|a=1")
        );
        ExtensionAllocator allocator = new ExtensionAllocator(100, 105);

        AllocationExhaustedException exception = assertThrows(AllocationExhaustedException.class,
                () -> allocator.allocateAll(states));
        assertEquals(true, exception.getMessage().contains("exhausted"));
        assertEquals(true, exception.getMessage().contains("7"));
        assertEquals(true, exception.getMessage().contains("6"));
    }

    @Test
    void emptyAllocationHasNoRange() {
        ExtensionAllocator.AllocationResult result = new ExtensionAllocator(100, 105).allocateAll(List.of());
        assertEquals(0, result.count());
        assertEquals(-1, result.firstId());
        assertEquals(-1, result.lastId());
    }

    @Test
    void duplicateIdentifiersReceiveOneAllocation() {
        ExtensionAllocator.AllocationResult result = new ExtensionAllocator(100, 105).allocateAll(List.of(
                id("minecraft:a|a=1"),
                id("minecraft:a|a=1")
        ));
        assertEquals(1, result.count());
        assertEquals(100, result.ids().get(id("minecraft:a|a=1")));
    }

    @Test
    void currentUnionOf472231AllocationsEndsAt507953() {
        ExtensionAllocator.AllocationResult result = new ExtensionAllocator(
                FIRST_ALLOCATED_ID, ExtensionAllocator.MAX_BLOCK_STATE_ID)
                .allocateAll(states(472_231));

        assertEquals(472_231, result.count());
        assertEquals(FIRST_ALLOCATED_ID, result.firstId());
        assertEquals(ExtensionAllocator.CURRENT_UNION_LAST_ID, result.lastId());
        assertEquals(507_953, result.lastId());
    }

    @Test
    void allocationPastTheCurrentUnionEndsAt507954() {
        ExtensionAllocator.AllocationResult result = new ExtensionAllocator(
                FIRST_ALLOCATED_ID, ExtensionAllocator.MAX_BLOCK_STATE_ID)
                .allocateAll(states(472_232));

        assertEquals(472_232, result.count());
        assertEquals(FIRST_ALLOCATED_ID, result.firstId());
        assertEquals(507_954, result.lastId());
    }

    @Test
    void exactlyTheNineteenBitCapacitySucceeds() {
        ExtensionAllocator.AllocationResult result = new ExtensionAllocator(
                FIRST_ALLOCATED_ID, ExtensionAllocator.MAX_BLOCK_STATE_ID)
                .allocateAll(states(488_565));

        assertEquals(488_565, result.count());
        assertEquals(FIRST_ALLOCATED_ID, result.firstId());
        assertEquals(524_287, result.lastId());
    }

    @Test
    void onePastTheNineteenBitCapacityFails() {
        ExtensionAllocator allocator = new ExtensionAllocator(
                FIRST_ALLOCATED_ID, ExtensionAllocator.MAX_BLOCK_STATE_ID);

        AllocationExhaustedException exception = assertThrows(AllocationExhaustedException.class,
                () -> allocator.allocateAll(states(488_566)));
        assertTrue(exception.getMessage().contains("488566"));
        assertTrue(exception.getMessage().contains("488565"));
    }
}
