package org.geysermc.hydraulic.blockstate;

/**
 * The matching stage that produced a candidate, before lossy-origin classification.
 */
public enum MatchMethod {
    /** The source state exists verbatim in the canonical table. */
    EXACT,
    /**
     * The source state reached an exact canonical state after verified source-default properties that
     * the canonical schema does not declare were omitted.
     */
    DEFAULT_OMISSION,
    /** The source state was recovered by filling absent canonical properties with their defaults. */
    DEFAULT_PROJECTION,
    /** The source state exists verbatim under the renamed canonical block. */
    RENAME_EXACT,
    /** The renamed state was recovered by filling absent canonical properties with their defaults. */
    RENAME_DEFAULT,
    /** The block exists canonically, but this state does not; it receives an allocated id. */
    EXTENSION,
    /** The block is absent from the canonical table; it receives an allocated id. */
    CUSTOM
}
