package org.jahia.community.sudo.admin;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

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
 * The last settings that the module saw, kept in a small file under the data folder of Karaf: out
 * of the JCR, out of karaf/etc, and out of the data of the bundle, so that it survives an upgrade
 * of the module. At its start, the module compares the configuration with it, to tell about a
 * change made while it was not running.
 */
final class SettingsSnapshot {

    private static final Logger LOGGER = LoggerFactory.getLogger(SettingsSnapshot.class);
    private static final String FOLDER = "jahia-sudo";
    private static final String FILE_NAME = "last-settings.properties";

    private final Path file;

    /** @param file where the snapshot is kept; null to keep none */
    SettingsSnapshot(Path file) {
        this.file = file;
    }

    /** @return the snapshot under karaf.data; one that keeps nothing when Karaf names no data folder */
    static SettingsSnapshot inKarafData() {
        String data = System.getProperty("karaf.data");
        if (data == null || data.isEmpty()) {
            LOGGER.warn("Karaf names no data folder: the sudo module cannot tell about a change made while it was stopped");
            return new SettingsSnapshot(null);
        }
        return new SettingsSnapshot(Paths.get(data, FOLDER, FILE_NAME));
    }

    boolean isEnabled() {
        return file != null;
    }

    /**
     * @return the settings of the snapshot; empty when there is none yet, as after the first
     *         installation
     * @throws IOException when the snapshot exists but cannot be read
     */
    Optional<Map<String, String>> read() throws IOException {
        if (file == null || !Files.exists(file)) {
            return Optional.empty();
        }
        Properties properties = new Properties();
        try (InputStream input = Files.newInputStream(file)) {
            properties.load(input);
        } catch (IllegalArgumentException e) {
            throw new IOException("The snapshot " + file + " is not a file of properties", e);
        }
        Map<String, String> values = new TreeMap<>();
        properties.stringPropertyNames().forEach(key -> values.put(key, properties.getProperty(key)));
        return Optional.of(values);
    }

    /**
     * Replaces the snapshot at once: a temporary file, then an atomic move.
     *
     * @param known the keys that the module reads, with their values
     */
    void write(Map<String, String> known) throws IOException {
        if (file == null) {
            return;
        }
        Path folder = file.toAbsolutePath().getParent();
        Files.createDirectories(folder);
        Properties properties = new Properties();
        properties.putAll(known);
        Path temporary = Files.createTempFile(folder, "." + FILE_NAME, ".tmp");
        try {
            try (OutputStream output = Files.newOutputStream(temporary)) {
                properties.store(output, "The last settings that the sudo module saw. Do not edit.");
            }
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
