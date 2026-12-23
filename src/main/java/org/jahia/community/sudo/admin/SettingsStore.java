package org.jahia.community.sudo.admin;

import java.io.IOException;
import java.util.Map;

/**
 * Where the configuration of the module is read and written.
 */
public interface SettingsStore {

    /** @return the configuration now */
    StoredConfiguration read() throws IOException;

    /**
     * Replaces the whole configuration.
     *
     * @param properties every property to keep, as text
     */
    void write(Map<String, String> properties) throws IOException;
}
