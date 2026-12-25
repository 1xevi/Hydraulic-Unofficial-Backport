package org.geysermc.hydraulic.blockstate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Small builders shared by the offline Phase 1 tests. They exercise the same production loaders
 * that the bundled artifacts use, rather than bypassing validation.
 */
final class OfflineTestSupport {
    private OfflineTestSupport() {
    }

    static CanonicalTable canonicalTable(List<String> stateLines, List<String> defaultLines) {
        return canonicalTable(stateLines, defaultLines, Map.of());
    }

    static CanonicalTable canonicalTable(List<String> stateLines,
                                         List<String> defaultLines,
                                         Map<String, String> metadataOverrides) {
        String tableText = text(stateLines);
        String defaultsText = text(defaultLines);
        byte[] tableBytes = tableText.getBytes(StandardCharsets.UTF_8);
        byte[] defaultsBytes = defaultsText.getBytes(StandardCharsets.UTF_8);

        Set<String> blocks = new TreeSet<>();
        int maxId = -1;
        for (String line : stateLines) {
            int tab = line.indexOf('\t');
            if (tab <= 0) {
                throw new IllegalArgumentException("Bad test state line: " + line);
            }
            maxId = Math.max(maxId, Integer.parseInt(line.substring(0, tab)));
            blocks.add(line.substring(tab + 1).split("\\|", 2)[0]);
        }

        Map<String, String> metadata = new LinkedHashMap<>();
        metadata.put("referenceVersion", "26.3");
        metadata.put("dataVersion", "5023");
        metadata.put("sha1", "0000000000000000000000000000000000000000");
        metadata.put("blockCount", Integer.toString(blocks.size()));
        metadata.put("stateCount", Integer.toString(stateLines.size()));
        metadata.put("minId", "0");
        metadata.put("maxId", Integer.toString(maxId));
        metadata.put("tableSha256", sha256(tableBytes));
        metadata.put("defaultsSha256", sha256(defaultsBytes));
        metadata.putAll(metadataOverrides);

        StringBuilder metaText = new StringBuilder();
        for (Map.Entry<String, String> entry : metadata.entrySet()) {
            metaText.append(entry.getKey()).append('=').append(entry.getValue()).append('\n');
        }
        return CanonicalTableLoader.load(tableBytes, defaultsBytes, metaText.toString());
    }

    static InMemorySourceRegistry source(String version, List<String> stateLines) {
        List<SourceBlockState> states = new ArrayList<>();
        for (String line : stateLines) {
            int tab = line.indexOf('\t');
            if (tab <= 0) {
                throw new IllegalArgumentException("Bad test source line: " + line);
            }
            int id = Integer.parseInt(line.substring(0, tab));
            String body = line.substring(tab + 1);
            String[] parts = body.split("\\|", -1);
            BlockStateIdentifier identifier = BlockStateIdentifier.ofParts(
                    parts[0],
                    java.util.Arrays.asList(parts).subList(1, parts.length)
            );
            states.add(new SourceBlockState(id, identifier));
        }
        return new InMemorySourceRegistry(version, states);
    }

    static String state(int id, String identifier) {
        return id + "\t" + identifier;
    }

    static String defaultEntry(String block, String properties) {
        return properties == null || properties.isEmpty() ? block : block + "\t" + properties;
    }

    static String sha256(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder result = new StringBuilder(digest.length * 2);
            for (byte value : digest) {
                result.append(String.format("%02x", value));
            }
            return result.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String text(List<String> lines) {
        if (lines.isEmpty()) {
            return "";
        }
        return String.join("\n", lines) + "\n";
    }

    static final class InMemorySourceRegistry implements SourceBlockStateRegistry {
        private final String version;
        private final List<SourceBlockState> states;
        private final SourceRegistryMetadata metadata;

        InMemorySourceRegistry(String version, List<SourceBlockState> states) {
            this.version = version;
            this.states = List.copyOf(states);

            Set<String> blocks = new TreeSet<>();
            int min = Integer.MAX_VALUE;
            int max = -1;
            for (SourceBlockState state : states) {
                blocks.add(state.block());
                min = Math.min(min, state.sourceId());
                max = Math.max(max, state.sourceId());
            }

            this.metadata = new SourceRegistryMetadata(
                    version,
                    3955,
                    "0000000000000000000000000000000000000000",
                    blocks.size(),
                    states.size(),
                    min == Integer.MAX_VALUE ? 0 : min,
                    max,
                    "0000000000000000000000000000000000000000000000000000000000000000"
            );
        }

        @Override
        public SourceRegistryMetadata metadata() {
            return metadata;
        }

        @Override
        public List<SourceBlockState> states() {
            return states;
        }
    }
}
