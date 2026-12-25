package org.geysermc.hydraulic.blockstate;

/**
 * The provenance of a final source state mapping.
 */
public enum MatchOrigin {
    /** The state exists verbatim in the canonical table and no property was dropped. */
    OFFICIAL_EXACT,
    /** The state was recovered by filling absent canonical properties with their defaults. */
    OFFICIAL_RECOVERED,
    /** The state was matched after applying a versioned block rename (chain -> iron_chain). */
    OFFICIAL_RENAMED,
    /** The state matched the canonical table only after an allowlisted source-only property was dropped. */
    OFFICIAL_LOSSY,
    /** The block exists in the canonical table, but this state does not; it gets an allocated extension id. */
    VANILLA_EXTENSION,
    /** The block is absent from the canonical table; it gets an allocated custom id. */
    CUSTOM
}
