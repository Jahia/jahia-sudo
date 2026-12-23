package org.jahia.community.sudo.admin;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The configuration of the module as it is stored, whether a file of karaf/etc holds it, and the
 * keys that this file writes with a placeholder ${...}. Immutable.
 */
public final class StoredConfiguration {

    private final Map<String, String> properties;
    private final boolean fileBacked;
    private final Set<String> placeholderKeys;

    public StoredConfiguration(Map<String, String> properties, boolean fileBacked) {
        this(properties, fileBacked, Collections.emptySet());
    }

    /**
     * @param properties      every property, as text
     * @param fileBacked      whether a file of karaf/etc holds the configuration
     * @param placeholderKeys the keys that the file writes with a placeholder
     */
    public StoredConfiguration(Map<String, String> properties, boolean fileBacked, Set<String> placeholderKeys) {
        this.properties = Collections.unmodifiableMap(new TreeMap<>(properties));
        this.fileBacked = fileBacked;
        this.placeholderKeys = Collections.unmodifiableSet(new TreeSet<>(placeholderKeys));
    }

    /** @return every property, as text; cannot be modified */
    public Map<String, String> getProperties() {
        return properties;
    }

    /**
     * @return true if a file of karaf/etc holds the configuration, so that a save writes the file;
     *         false if the configuration lives in the store of OSGi only
     */
    public boolean isFileBacked() {
        return fileBacked;
    }

    /** @return the keys that the module reads and that the file writes with a placeholder ${...} */
    public Set<String> getPlaceholderKeys() {
        return placeholderKeys;
    }
}
