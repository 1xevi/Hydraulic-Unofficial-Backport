/**
 * Offline Phase 1 block-state matcher and allocator.
 *
 * <p>This package is deliberately free of Minecraft runtime classes. It loads the bundled,
 * hash-verified 26.3 canonical table, accepts a {@link org.geysermc.hydraulic.blockstate.SourceBlockStateRegistry}
 * or the TSV fixture adapter, and produces a {@link org.geysermc.hydraulic.blockstate.MatchReport}.</p>
 *
 * <h2>Pipeline</h2>
 * <ol>
 *     <li>normalize identifiers ({@link org.geysermc.hydraulic.blockstate.BlockStateIdentifier});</li>
 *     <li>versioned, block-scoped lossy projection
 *     ({@link org.geysermc.hydraulic.blockstate.LossyProjectionAllowlist});</li>
 *     <li>exact canonical lookup;</li>
 *     <li>default-property projection;</li>
 *     <li>forward {@code chain -> iron_chain} rename;</li>
 *     <li>extension for a state of a canonical block;</li>
 *     <li>custom for a block absent from the canonical table.</li>
 * </ol>
 *
 * <p>The matcher is one-way. It never reconstructs a unique source state from a canonical id, and
 * identifiers used by Geyser APIs must come from Geyser's own registry at integration time.</p>
 */
package org.geysermc.hydraulic.blockstate;
