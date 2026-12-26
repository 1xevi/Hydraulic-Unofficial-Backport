package org.geysermc.hydraulic.pack;

import org.geysermc.pack.converter.PackConverter;
import org.geysermc.pack.converter.PackageHandler;
import org.geysermc.pack.converter.util.LogListener;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Packs the pack into a zip file unless its empty.
 * <p>
 * Passes over to {@link PackageHandler#ZIP} after its finished its checks.
 */
public class PackPackager implements PackageHandler {
    @Override
    public void pack(@NotNull PackConverter converter, @NotNull Path path, @NotNull Path outputPath, @NotNull LogListener logger) throws IOException {
        boolean notEmptyPack = true;
        try (Stream<Path> walker = Files.walk(path)) {
            // Check if there is a file other than manifest.json and pack_icon.png
            notEmptyPack = walker.filter(Files::isRegularFile).anyMatch(filePath -> !(filePath.getFileName().toString().equals("manifest.json") || filePath.getFileName().toString().equals("pack_icon.png")));
        } catch (IOException ignored) {
        }

        // Ignore empty packs
        if (!notEmptyPack) {
            return;
        }

        zip(path, outputPath);
    }

    /**
     * Replaces {@link PackageHandler#ZIP}. pack-converter 3.2.1 builds zip entry names with
     * {@code File.separator}, so on a Windows host every entry is written as
     * {@code textures\item\...}. The zip format requires '/', and Bedrock clients resolve
     * {@code textures/item/...} from item_texture.json, so those packs render with missing
     * textures. Always use '/' regardless of host OS.
     */
    private static void zip(@NotNull Path sourceDir, @NotNull Path outputPath) throws IOException {
        Files.deleteIfExists(outputPath);
        if (outputPath.getParent() != null) {
            Files.createDirectories(outputPath.getParent());
        }

        try (Stream<Path> walker = Files.walk(sourceDir);
             ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(outputPath))) {
            for (Path file : (Iterable<Path>) walker.filter(Files::isRegularFile).sorted()::iterator) {
                StringBuilder name = new StringBuilder();
                for (Path part : sourceDir.relativize(file)) {
                    if (!name.isEmpty()) name.append('/');
                    name.append(part);
                }
                zip.putNextEntry(new ZipEntry(name.toString()));
                Files.copy(file, zip);
                zip.closeEntry();
            }
        }
    }
}
