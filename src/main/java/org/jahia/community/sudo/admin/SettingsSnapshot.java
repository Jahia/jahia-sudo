package org.jahia.community.sudo.admin;

import org.jahia.community.sudo.config.KarafDataFile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;

/**
 * The last settings that the module saw, kept in a small file under the data folder of Karaf: out
 * of the JCR, out of karaf/etc, and out of the data of the bundle, so that it survives an upgrade
 * of the module. At its start, the module compares the configuration with it, to tell about a
 * change made while it was not running.
 */
final class SettingsSnapshot {

    private static final Logger LOGGER = LoggerFactory.getLogger(SettingsSnapshot.class);
    private static final String FILE_NAME = "last-settings.properties";

    private final KarafDataFile file;

    /** @param file where the snapshot is kept; null to keep none */
    SettingsSnapshot(Path file) {
        this(new KarafDataFile(file));
    }

    private SettingsSnapshot(KarafDataFile file) {
        this.file = file;
    }

    /** @return the snapshot under karaf.data; one that keeps nothing when Karaf names no data folder */
    static SettingsSnapshot inKarafData() {
        KarafDataFile file = KarafDataFile.named(FILE_NAME);
        if (!file.isEnabled()) {
            LOGGER.warn("Karaf names no data folder: the sudo module cannot tell about a change made while it was stopped");
        }
        return new SettingsSnapshot(file);
    }

    boolean isEnabled() {
        return file.isEnabled();
    }

    /**
     * @return the settings of the snapshot; empty when there is none yet, as after the first
     *         installation
     * @throws IOException when the snapshot exists but cannot be read
     */
    Optional<Map<String, String>> read() throws IOException {
        return file.read();
    }

    /**
     * Replaces the snapshot at once: a temporary file, then an atomic move.
     *
     * @param known the keys that the module reads, with their values
     */
    void write(Map<String, String> known) throws IOException {
        file.write(known, "The last settings that the sudo module saw. Do not edit.");
    }
}
