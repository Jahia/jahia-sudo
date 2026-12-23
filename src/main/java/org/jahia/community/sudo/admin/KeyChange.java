package org.jahia.community.sudo.admin;

/**
 * One key of the configuration whose value changed. Immutable.
 */
public final class KeyChange {

    private final String key;
    private final String oldValue;
    private final String newValue;

    /**
     * @param key      the key
     * @param oldValue the value before, or null when the key was not set
     * @param newValue the value after, or null when the key is not set any more
     */
    public KeyChange(String key, String oldValue, String newValue) {
        this.key = key;
        this.oldValue = oldValue;
        this.newValue = newValue;
    }

    public String getKey() {
        return key;
    }

    /** @return the value before, or null when the key was not set */
    public String getOldValue() {
        return oldValue;
    }

    /** @return the value after, or null when the key is not set any more */
    public String getNewValue() {
        return newValue;
    }
}
