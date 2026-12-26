package org.geysermc.hydraulic.pack;

import org.geysermc.pack.converter.PackConverter;
import org.geysermc.pack.converter.PackageHandler;
import org.geysermc.pack.converter.util.LogListener;
import org.jetbrains.annotations.NotNull;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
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

        Map<String, Path> files = new TreeMap<>();
        try (Stream<Path> walker = Files.walk(sourceDir)) {
            for (Path file : (Iterable<Path>) walker.filter(Files::isRegularFile)::iterator) {
                StringBuilder name = new StringBuilder();
                for (Path part : sourceDir.relativize(file)) {
                    if (!name.isEmpty()) name.append('/');
                    name.append(part);
                }
                files.put(name.toString(), file);
            }
        }

        // Bedrock clients can fail to load files whose path inside the pack is 80 characters or
        // longer (Geyser warns about this). Move long texture paths to a short, stable name and
        // rewrite every JSON reference to them (references are written with and without ".png").
        Map<String, String> renames = new LinkedHashMap<>();
        for (String name : files.keySet()) {
            if (name.length() >= MAX_PATH_LENGTH && name.startsWith("textures/")) {
                int dot = name.lastIndexOf('.');
                String extension = dot > name.lastIndexOf('/') ? name.substring(dot) : "";
                renames.put(name, "textures/hydraulic_long/" + shortHash(name) + extension);
            }
        }
        Map<String, String> quotedReplacements = new LinkedHashMap<>();
        for (Map.Entry<String, String> rename : renames.entrySet()) {
            quotedReplacements.put('"' + rename.getKey() + '"', '"' + rename.getValue() + '"');
            quotedReplacements.put('"' + stripExtension(rename.getKey()) + '"', '"' + stripExtension(rename.getValue()) + '"');
        }

        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(outputPath))) {
            for (Map.Entry<String, Path> entry : files.entrySet()) {
                String name = renames.getOrDefault(entry.getKey(), entry.getKey());
                zip.putNextEntry(new ZipEntry(name));
                byte[] firstFrame;
                if (!quotedReplacements.isEmpty() && name.endsWith(".json")) {
                    String json = Files.readString(entry.getValue(), StandardCharsets.UTF_8);
                    for (Map.Entry<String, String> replacement : quotedReplacements.entrySet()) {
                        json = json.replace(replacement.getKey(), replacement.getValue());
                    }
                    zip.write(json.getBytes(StandardCharsets.UTF_8));
                } else if (entry.getKey().startsWith("textures/items/") && entry.getKey().endsWith(".png")
                        && (firstFrame = firstAnimationFrame(entry.getValue())) != null) {
                    zip.write(firstFrame);
                } else {
                    Files.copy(entry.getValue(), zip);
                }
                zip.closeEntry();
            }
        }
    }

    private static final int MAX_PATH_LENGTH = 80;

    /**
     * Java animated textures are vertical strips of square frames (e.g. 32x1920 = 60 frames).
     * Bedrock item icons cannot animate, so the whole strip gets squashed into one item square.
     * Returns the top (first) frame as PNG bytes, or null if the image is not a frame strip.
     */
    private static byte[] firstAnimationFrame(@NotNull Path file) {
        try {
            BufferedImage image = ImageIO.read(file.toFile());
            if (image == null) {
                return null;
            }
            int width = image.getWidth();
            int height = image.getHeight();
            if (width <= 0 || height <= width || height % width != 0) {
                return null;
            }
            BufferedImage frame = new BufferedImage(width, width, BufferedImage.TYPE_INT_ARGB);
            Graphics2D graphics = frame.createGraphics();
            graphics.drawImage(image.getSubimage(0, 0, width, width), 0, 0, null);
            graphics.dispose();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (!ImageIO.write(frame, "png", out)) {
                return null;
            }
            return out.toByteArray();
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static String stripExtension(String path) {
        int dot = path.lastIndexOf('.');
        return dot > path.lastIndexOf('/') ? path.substring(0, dot) : path;
    }

    private static String shortHash(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-1").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
