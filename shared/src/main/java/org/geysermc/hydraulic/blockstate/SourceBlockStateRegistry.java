package org.geysermc.hydraulic.blockstate;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Read-only input interface for the source registry.
 *
 * <p>Runtime adapters can enumerate the live Java registry; the offline adapter in this package
 * reads a data-generator report converted to TSV. The matcher only needs complete states and their
 * declared properties.</p>
 */
public interface SourceBlockStateRegistry {
    SourceRegistryMetadata metadata();

    List<SourceBlockState> states();

    default Set<String> blocks() {
        return states().stream()
                .map(state -> state.state().block())
                .collect(Collectors.toCollection(TreeSet::new));
    }

    default Map<String, Set<String>> declaredProperties() {
        TreeMap<String, Set<String>> result = new TreeMap<>();
        for (SourceBlockState state : states()) {
            Set<String> properties = result.computeIfAbsent(state.block(), block -> new TreeSet<>());
            properties.addAll(state.sourceProperties().keySet());
        }
        return result;
    }
}
