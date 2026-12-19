package org.jahia.community.sudo.config;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.TreeMap;

/**
 * A small file of properties that the module keeps under the data folder of Karaf: out of the JCR,
 * out of karaf/etc, and out of the data of the bundle, so that it survives an upgrade of the module
 * and a restart of the node. Immutable; a write replaces the whole file at once.
 */
public final class KarafDataFile {

    private static final String FOLDER = "jahia-sudo";

    private final Path file;

    /** @param file where the file is kept; null to keep nothing */
    public KarafDataFile(Path file) {
        this.file = file;
    }

    /**
     * @param fileName the name of the file in the folder of the module under karaf.data
     * @return the file; one that keeps nothing when Karaf names no data folder
     */
    public static KarafDataFile named(String fileName) {
        String data = System.getProperty("karaf.data");
        return new KarafDataFile(data == null || data.isEmpty() ? null : Paths.get(data, FOLDER, fileName));
    }

    /** @return false when the file keeps nothing, because Karaf names no data folder */
    public boolean isEnabled() {
        return file != null;
    }

    /**
     * @return the properties of the file; empty when there is no file yet
     * @throws IOException when the file exists but cannot be read
     */
    public Optional<Map<String, String>> read() throws IOException {
        if (file == null || !Files.exists(file)) {
            return Optional.empty();
        }
        Properties properties = new Properties();
        try (InputStream input = Files.newInputStream(file)) {
            properties.load(input);
        } catch (IllegalArgumentException e) {
            throw new IOException("The file " + file + " is not a file of properties", e);
        }
        Map<String, String> values = new TreeMap<>();
        properties.stringPropertyNames().forEach(key -> values.put(key, properties.getProperty(key)));
        return Optional.of(values);
    }

    /** @return true when the file is gone, or when nothing is kept; false when it cannot be removed */
    public boolean delete() {
        if (file == null) {
            return true;
        }
        try {
            Files.deleteIfExists(file);
            return true;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    /**
     * Replaces the file at once: a temporary file, then an atomic move.
     *
     * @param values  the properties to keep
     * @param comment the first line of the file
     */
    public void write(Map<String, String> values, String comment) throws IOException {
        if (file == null) {
            return;
        }
        Path folder = file.toAbsolutePath().getParent();
        Files.createDirectories(folder);
        Properties properties = new Properties();
        properties.putAll(values);
        Path temporary = Files.createTempFile(folder, "." + file.getFileName(), ".tmp");
        try {
            try (OutputStream output = Files.newOutputStream(temporary)) {
                properties.store(output, comment);
            }
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
