package org.jahia.community.sudo.admin;

import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

/**
 * The configuration of the module as it is stored, and whether a file of karaf/etc holds it.
 * Immutable.
 */
public final class StoredConfiguration {

    private final Map<String, String> properties;
    private final boolean fileBacked;

    public StoredConfiguration(Map<String, String> properties, boolean fileBacked) {
        this.properties = Collections.unmodifiableMap(new TreeMap<>(properties));
        this.fileBacked = fileBacked;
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
}
