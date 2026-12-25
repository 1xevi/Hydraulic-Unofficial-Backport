package org.geysermc.hydraulic.blockstate;

/**
 * Thrown when extension/custom states cannot be allocated within the configured destination-ID
 * range.
 */
public class AllocationExhaustedException extends RuntimeException {
    public AllocationExhaustedException(long requested, int firstId, int lastId) {
        super("Block-state allocator exhausted: requested " + requested + " unique extension/custom states, capacity is "
                + ((long) lastId - firstId + 1) + " (ids " + firstId + "-" + lastId + ")");
    }
}
