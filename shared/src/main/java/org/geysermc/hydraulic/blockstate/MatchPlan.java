package org.geysermc.hydraulic.blockstate;

import java.util.List;

/**
 * Candidates grouped by the stage that produced them. Conflict resolution happens in the engine.
 */
public record MatchPlan(
        List<MatchCandidate> exact,
        List<MatchCandidate> defaultOmitted,
        List<MatchCandidate> defaultProjected,
        List<MatchCandidate> renamed,
        List<MatchCandidate> extensions,
        List<MatchCandidate> customs
) {
    public MatchPlan {
        exact = List.copyOf(exact);
        defaultOmitted = List.copyOf(defaultOmitted);
        defaultProjected = List.copyOf(defaultProjected);
        renamed = List.copyOf(renamed);
        extensions = List.copyOf(extensions);
        customs = List.copyOf(customs);
    }
}
