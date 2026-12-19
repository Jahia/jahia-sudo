package org.jahia.community.sudo.admin;

import java.util.Optional;

/**
 * A field of the input of the settings API that a request may omit: an omitted field keeps the
 * value that the configuration holds. The fields enabled, rootLogin, trustContainerAddress and
 * notifyOnConfigChange are required, so they are not here.
 */
public enum FormField {
    DURATION("durationSeconds"),
    MAX_ATTEMPTS("maxAttempts"),
    ATTEMPT_WINDOW("attemptWindowSeconds"),
    FACTOR_MIN_AGE("factorMinAgeSeconds"),
    RULES("rules"),
    ALLOWED_IPS("allowedIps"),
    CLIENT_IP_HEADER("clientIpHeader"),
    CLIENT_IP_POSITION("clientIpPosition");

    private final String inputName;

    FormField(String inputName) {
        this.inputName = inputName;
    }

    /** @return the name of the field in the GraphQL input */
    public String inputName() {
        return inputName;
    }

    /** @return the field that has this name in the GraphQL input; empty for a required field */
    public static Optional<FormField> fromInputName(String name) {
        for (FormField field : values()) {
            if (field.inputName.equals(name)) {
                return Optional.of(field);
            }
        }
        return Optional.empty();
    }
}
