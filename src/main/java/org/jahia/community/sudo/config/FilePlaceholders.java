package org.jahia.community.sudo.config;

import org.jahia.community.sudo.audit.SudoAudit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemNotFoundException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The placeholders ${...} that the file of the configuration writes.
 * <p>
 * Felix FileInstall resolves a placeholder when it reads the file, and an unknown variable becomes
 * an empty value. The module refuses an empty value by itself (see {@link SudoSettings}). An empty
 * value that the file writes as a placeholder also takes the text of the file again, so that the
 * warning names the placeholder. A file that cannot be read again leaves the empty value, which the
 * module still refuses, and writes an audit line. Immutable.
 */
public final class FilePlaceholders {

    /** Set by Felix FileInstall on a configuration that it read from a file. */
    public static final String FILE_KEY = "felix.fileinstall.filename";

    private static final Logger LOGGER = LoggerFactory.getLogger(FilePlaceholders.class);

    private final Map<String, String> values;
    private final Set<String> keys;

    private FilePlaceholders(Map<String, String> values, Set<String> keys) {
        this.values = Collections.unmodifiableMap(values);
        this.keys = Collections.unmodifiableSet(keys);
    }

    /**
     * Reads the file of the configuration, if it has one. A file that cannot be read changes no
     * value, and writes the audit line CONFIG_FILE_UNREADABLE.
     *
     * @param delivered the properties that the ConfigurationAdmin delivers, possibly null
     * @return the placeholders of the file, and the values for the module
     */
    public static FilePlaceholders read(Map<String, ?> delivered) {
        Map<String, String> values = new TreeMap<>();
        if (delivered != null) {
            delivered.forEach((key, value) -> values.put(String.valueOf(key), value == null ? "" : String.valueOf(value)));
        }
        Set<String> keys = new TreeSet<>();
        Properties file = load(values.get(FILE_KEY));
        file.stringPropertyNames().forEach(key -> {
            String raw = file.getProperty(key);
            if (SudoSettings.isKnownKey(key) && SudoSettings.hasPlaceholder(raw)) {
                keys.add(key);
                if (values.getOrDefault(key, "").trim().isEmpty()) {
                    values.put(key, raw);
                }
            }
        });
        return new FilePlaceholders(values, keys);
    }

    private static Properties load(String fileName) {
        Properties properties = new Properties();
        if (fileName == null || fileName.isEmpty()) {
            return properties;
        }
        Path path = toPath(fileName);
        if (path == null) {
            unreadable(fileName, "NOT_A_FILE");
            return properties;
        }
        try (InputStream input = Files.newInputStream(path);
             Reader reader = new InputStreamReader(input, StandardCharsets.UTF_8)) {
            properties.load(reader);
        } catch (IOException | IllegalArgumentException e) {
            LOGGER.warn("The file {} of the configuration could not be read to find its placeholders", path, e);
            unreadable(fileName, e.getClass().getSimpleName());
        }
        return properties;
    }

    private static void unreadable(String fileName, String reason) {
        SudoAudit.warn("sudo: CONFIG_FILE_UNREADABLE file={} reason={}", fileName, reason);
    }

    private static Path toPath(String fileName) {
        try {
            URI uri = new URI(fileName);
            if (uri.getScheme() == null) {
                return Paths.get(fileName);
            }
            return "file".equals(uri.getScheme()) ? Paths.get(uri) : null;
        } catch (URISyntaxException | IllegalArgumentException | FileSystemNotFoundException | SecurityException e) {
            LOGGER.debug("The name {} of the file of the configuration is not a file", fileName, e);
            return null;
        }
    }

    /**
     * @return the delivered properties as text; an empty value that the file writes as a
     *         placeholder holds the text of the file instead
     */
    public Map<String, String> values() {
        return values;
    }

    /** @return the keys that the module reads and that the file writes with a placeholder */
    public Set<String> keys() {
        return keys;
    }
}
