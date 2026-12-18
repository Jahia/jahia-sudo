package org.jahia.community.sudo.admin;

import org.jahia.community.sudo.config.SudoSettings;
import org.jahia.community.sudo.rootlogin.ClientAddressSource;
import org.jahia.community.sudo.rootlogin.RootLoginSettings;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Dictionary;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Helpers on the properties of the configuration: the keys that the module reads, the revision
 * that the page sends back, and the properties that a save writes.
 */
public final class ConfigProperties {

    /** Properties that OSGi and Felix FileInstall add to a configuration: never part of a revision. */
    static final Set<String> FRAMEWORK_KEYS = Set.of("service.pid", "service.factoryPid", "service.bundleLocation");

    /**
     * The value that the module uses when a key is not in the file. A save does not add a key whose
     * value is this one, so that the file only grows with what the operator changed.
     */
    private static final Map<String, String> DEFAULTS = defaults();
    /** The keys whose value the module reads whatever its case. */
    private static final Set<String> CASE_INSENSITIVE_KEYS = Set.of(SudoSettings.KEY_ENABLED,
            SudoSettings.KEY_NOTIFY_CONFIG_CHANGE, RootLoginSettings.KEY_MODE, ClientAddressSource.KEY_TRUST_CONTAINER);
    private static final char[] HEX = "0123456789abcdef".toCharArray();
    private static final int NIBBLE_BITS = 4;
    private static final int NIBBLE_MASK = 0x0F;

    private ConfigProperties() {
        // static helpers only
    }

    /**
     * @param key a key of the configuration
     * @return true if its value is a comma-separated list: the users, groups and proofs of a rule,
     *         and the allowed addresses of the root login
     */
    static boolean isListKey(String key) {
        return key != null && (RootLoginSettings.KEY_ALLOWED_IPS.equals(key) || (key.startsWith(SudoSettings.RULE_PREFIX)
                && (key.endsWith("." + SudoSettings.ATTR_USERS) || key.endsWith("." + SudoSettings.ATTR_GROUPS)
                || key.endsWith("." + SudoSettings.ATTR_PROOFS))));
    }

    private static Map<String, String> defaults() {
        Map<String, String> defaults = new HashMap<>();
        defaults.put(SudoSettings.KEY_ENABLED, "true");
        defaults.put(SudoSettings.KEY_DURATION, String.valueOf(SudoSettings.DEFAULT_DURATION_SECONDS));
        defaults.put(SudoSettings.KEY_MAX_ATTEMPTS, String.valueOf(SudoSettings.DEFAULT_MAX_ATTEMPTS));
        defaults.put(SudoSettings.KEY_ATTEMPT_WINDOW, String.valueOf(SudoSettings.DEFAULT_ATTEMPT_WINDOW_SECONDS));
        defaults.put(SudoSettings.KEY_FACTOR_MIN_AGE, String.valueOf(SudoSettings.DEFAULT_FACTOR_MIN_AGE_SECONDS));
        defaults.put(SudoSettings.KEY_NOTIFY_CONFIG_CHANGE, "true");
        defaults.put(RootLoginSettings.KEY_MODE, RootLoginSettings.MODE_ALLOW);
        defaults.put(RootLoginSettings.KEY_ALLOWED_IPS, "");
        defaults.put(ClientAddressSource.KEY_HEADER, "");
        defaults.put(ClientAddressSource.KEY_POSITION, "");
        defaults.put(ClientAddressSource.KEY_TRUST_CONTAINER, "false");
        return defaults;
    }

    /**
     * @param properties the properties of an OSGi configuration, possibly null
     * @return each property as text, sorted by key
     */
    public static Map<String, String> asText(Map<String, ?> properties) {
        Map<String, String> text = new TreeMap<>();
        if (properties != null) {
            properties.forEach((key, value) -> text.put(String.valueOf(key), value == null ? "" : String.valueOf(value)));
        }
        return text;
    }

    /** @return each property of an OSGi configuration as text, sorted by key */
    public static Map<String, String> fromDictionary(Dictionary<String, ?> properties) {
        Map<String, String> text = new TreeMap<>();
        if (properties != null) {
            Enumeration<String> keys = properties.keys();
            while (keys.hasMoreElements()) {
                String key = keys.nextElement();
                Object value = properties.get(key);
                text.put(key, value == null ? "" : String.valueOf(value));
            }
        }
        return text;
    }

    /**
     * @return the keys that the module reads, with their trimmed values. A key with an empty value
     *         stays: the module refuses an empty value, and uses the default of a key that is not there
     */
    public static Map<String, String> known(Map<String, String> properties) {
        Map<String, String> known = new TreeMap<>();
        properties.forEach((key, value) -> {
            String trimmed = value == null ? "" : value.trim();
            if (SudoSettings.isKnownKey(key)) {
                known.put(key, trimmed);
            }
        });
        return known;
    }

    /**
     * The revision of a configuration: it changes when a value that the module reads changes, and
     * only then. The page sends back the revision that it read, so that a save cannot overwrite a
     * change that it did not see.
     *
     * @return a hash of the keys that the module reads and of their values
     */
    public static String revision(Map<String, String> properties) {
        StringBuilder text = new StringBuilder();
        known(properties).forEach((key, value) -> text.append(key).append('=').append(value).append('\n'));
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(HEX[(b >> NIBBLE_BITS) & NIBBLE_MASK]).append(HEX[b & NIBBLE_MASK]);
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    /**
     * The properties that a save writes. A key that the module does not know stays, and so do the
     * properties of Felix FileInstall. A key that the module reads and that the form does not write
     * is removed: the keys of a rule that the form removed, and a value that the form leaves empty.
     * The module then uses the default of the key, where an empty value would be a value that it
     * refuses. A key that was not there is not added with its default value.
     *
     * @param current the properties of the configuration now
     * @param form    the keys of the form, as {@link SettingsForm#toProperties()} gives them
     * @return the new properties, without the properties that OSGi manages
     */
    public static Map<String, String> merge(Map<String, String> current, Map<String, String> form) {
        Map<String, String> merged = new TreeMap<>();
        current.forEach((key, value) -> {
            if (!FRAMEWORK_KEYS.contains(key) && !(SudoSettings.isKnownKey(key) && !form.containsKey(key))) {
                merged.put(key, value);
            }
        });
        form.forEach((key, value) -> {
            boolean isNew = !current.containsKey(key);
            boolean isDefault = value.equals(DEFAULTS.getOrDefault(key, ""));
            if (isSameValue(key, current.get(key), value)) {
                // The text that Felix FileInstall gave: it then keeps the line of the file, with its placeholder.
                merged.put(key, current.get(key));
            } else if (!(isNew && isDefault)) {
                merged.put(key, value);
            }
        });
        return merged;
    }

    /**
     * @param key       a key of the configuration
     * @param current   its value in the configuration now, possibly null
     * @param formValue its value in the form, as {@link SettingsForm#toProperties()} writes it
     * @return true if the form keeps the value: the same text once trimmed, the same entries of a
     *         list in the same order, or the same word whatever its case
     */
    static boolean isSameValue(String key, String current, String formValue) {
        if (current == null || formValue == null) {
            return false;
        }
        if (isListKey(key)) {
            return String.join(", ", RuleReader.split(current)).equals(formValue);
        }
        if (CASE_INSENSITIVE_KEYS.contains(key)) {
            return current.trim().equalsIgnoreCase(formValue);
        }
        return current.trim().equals(formValue);
    }
}
