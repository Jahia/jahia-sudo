package org.jahia.community.sudo.admin;

import org.jahia.community.sudo.SudoConstants;
import org.jahia.community.sudo.config.FilePlaceholders;
import org.osgi.service.cm.Configuration;
import org.osgi.service.cm.ConfigurationAdmin;

import java.io.IOException;
import java.util.Hashtable;
import java.util.Map;

/**
 * The configuration of the module in the ConfigurationAdmin of OSGi.
 * <p>
 * When the configuration comes from the file {@code karaf/etc/org.jahia.community.sudo.cfg}, it
 * carries the property {@value #FILE_KEY}, and Felix FileInstall writes each update back to that
 * file: the file stays the source of truth, and an update survives a restart. The update keeps the
 * property, so that the configuration stays the one of its file.
 */
final class ConfigAdminSettingsStore implements SettingsStore {

    /** Set by Felix FileInstall on a configuration that it read from a file. */
    static final String FILE_KEY = FilePlaceholders.FILE_KEY;

    private final ConfigurationAdmin configurationAdmin;

    ConfigAdminSettingsStore(ConfigurationAdmin configurationAdmin) {
        this.configurationAdmin = configurationAdmin;
    }

    private Configuration configuration() throws IOException {
        // A null location: the configuration stays bound to the bundle that reads it.
        return configurationAdmin.getConfiguration(SudoConstants.CONFIG_PID, null);
    }

    @Override
    public StoredConfiguration read() throws IOException {
        Map<String, String> properties = ConfigProperties.fromDictionary(configuration().getProperties());
        FilePlaceholders file = FilePlaceholders.read(properties);
        return new StoredConfiguration(file.values(), properties.containsKey(FILE_KEY), file.keys());
    }

    @Override
    public void write(Map<String, String> properties) throws IOException {
        configuration().update(new Hashtable<>(properties));
    }
}
