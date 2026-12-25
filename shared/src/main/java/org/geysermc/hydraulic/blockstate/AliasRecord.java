package org.geysermc.hydraulic.blockstate;

import java.util.Objects;

/**
 * A deterministic non-injectivity record for a canonical id.
 *
 * <p>There are two kinds:</p>
 * <ul>
 *     <li><b>Lossy alias</b> — the loser shares the owner's canonical id. It reached the same
 *     canonical state only after an explicitly allowlisted source-only property was dropped, so it
 *     is an {@link MatchOrigin#OFFICIAL_LOSSY} record and never consumes an extension id.</li>
 *     <li><b>Allocated alias</b> — the loser lost a lossless conflict and was demoted to an
 *     extension/custom state with its own allocated id. Exact matches, default omission, default
 *     projection and renames still follow this rule.</li>
 * </ul>
 */
public record AliasRecord(
        int canonicalId,
        String targetBlock,
        int winnerSourceId,
        String winner,
        int loserSourceId,
        String loser,
        String reason
) {
    /** Reason used when lossy projection made several source states share one canonical id. */
    public static final String REASON_LOSSY_COLLAPSE = "lossy collapse";

    public AliasRecord {
        Objects.requireNonNull(targetBlock, "targetBlock");
        Objects.requireNonNull(winner, "winner");
        Objects.requireNonNull(loser, "loser");
        Objects.requireNonNull(reason, "reason");
        if (canonicalId < 0 || winnerSourceId < 0 || loserSourceId < 0) {
            throw new IllegalArgumentException("Negative alias id");
        }
    }
}
