package org.jahia.community.sudo.admin;

import org.jahia.community.sudo.config.SudoSettings;
import org.jahia.community.sudo.rootlogin.ClientAddressSource;
import org.jahia.community.sudo.rootlogin.RootLoginSettings;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Every key of the configuration of the module, as the page of the administration edits it.
 * Immutable: build it with {@link #builder()}.
 * <p>
 * It holds the values as they are written. The module reads them with {@link SudoSettings}, which
 * stays the only place that decides what a value means.
 */
public final class SettingsForm {

    private static final String LIST_SEPARATOR = ", ";

    private final boolean enabled;
    private final int durationSeconds;
    private final int maxAttempts;
    private final int attemptWindowSeconds;
    private final int factorMinAgeSeconds;
    private final List<RuleForm> rules;
    private final String rootLoginMode;
    private final List<String> allowedIps;
    private final String clientIpHeader;
    private final String clientIpPosition;
    private final boolean trustContainerAddress;
    private final boolean notifyOnConfigChange;

    private SettingsForm(Builder builder) {
        this.enabled = builder.enabled;
        this.durationSeconds = builder.durationSeconds;
        this.maxAttempts = builder.maxAttempts;
        this.attemptWindowSeconds = builder.attemptWindowSeconds;
        this.factorMinAgeSeconds = builder.factorMinAgeSeconds;
        this.rules = Collections.unmodifiableList(new ArrayList<>(builder.rules));
        // The module reads the mode in any case; the form keeps it in lower case, so that a check of deny cannot miss it.
        this.rootLoginMode = trim(builder.rootLoginMode).toLowerCase(Locale.ROOT);
        this.allowedIps = RuleForm.cleanList(builder.allowedIps);
        this.clientIpHeader = trim(builder.clientIpHeader);
        this.clientIpPosition = trim(builder.clientIpPosition);
        this.trustContainerAddress = builder.trustContainerAddress;
        this.notifyOnConfigChange = builder.notifyOnConfigChange;
    }

    public static Builder builder() {
        return new Builder();
    }

    /**
     * The values that the page shows: what the file holds, so that the operator sees and fixes a
     * value that the module cannot use. A number that cannot be read shows the value that the
     * module uses instead; the warnings of the module say why.
     *
     * @param raw       the properties of the configuration
     * @param effective what the module read from them
     */
    public static SettingsForm fromProperties(Map<String, String> raw, SudoSettings effective) {
        return builder()
                .enabled(effective.isEnabled())
                .durationSeconds(effective.getDurationSeconds())
                .maxAttempts(effective.getMaxAttempts())
                .attemptWindowSeconds(effective.getAttemptWindowSeconds())
                .factorMinAgeSeconds(effective.getFactorMinAgeSeconds())
                .rules(RuleReader.read(raw))
                .rootLoginMode(RootLoginSettings.MODE_DENY.equalsIgnoreCase(trim(raw.get(RootLoginSettings.KEY_MODE)))
                        ? RootLoginSettings.MODE_DENY : RootLoginSettings.MODE_ALLOW)
                .allowedIps(RuleReader.split(raw.get(RootLoginSettings.KEY_ALLOWED_IPS)))
                .clientIpHeader(raw.get(ClientAddressSource.KEY_HEADER))
                .clientIpPosition(raw.get(ClientAddressSource.KEY_POSITION))
                .trustContainerAddress(isTrue(raw.get(ClientAddressSource.KEY_TRUST_CONTAINER)))
                .notifyOnConfigChange(effective.isNotifyOnConfigChange())
                .build();
    }

    /**
     * @return every key that the form sets, with its value as the file holds it. A value that is
     *         not set writes no key: the module refuses an empty value, and uses its default only for
     *         a key that is not there. A rule writes only the attributes that it sets.
     */
    public Map<String, String> toProperties() {
        Map<String, String> properties = new LinkedHashMap<>();
        properties.put(SudoSettings.KEY_ENABLED, String.valueOf(enabled));
        properties.put(SudoSettings.KEY_DURATION, String.valueOf(durationSeconds));
        properties.put(SudoSettings.KEY_MAX_ATTEMPTS, String.valueOf(maxAttempts));
        properties.put(SudoSettings.KEY_ATTEMPT_WINDOW, String.valueOf(attemptWindowSeconds));
        properties.put(SudoSettings.KEY_FACTOR_MIN_AGE, String.valueOf(factorMinAgeSeconds));
        properties.put(SudoSettings.KEY_NOTIFY_CONFIG_CHANGE, String.valueOf(notifyOnConfigChange));
        putIfSet(properties, RootLoginSettings.KEY_MODE, rootLoginMode);
        putIfSet(properties, RootLoginSettings.KEY_ALLOWED_IPS, String.join(LIST_SEPARATOR, allowedIps));
        putIfSet(properties, ClientAddressSource.KEY_HEADER, clientIpHeader);
        putIfSet(properties, ClientAddressSource.KEY_POSITION, clientIpPosition);
        properties.put(ClientAddressSource.KEY_TRUST_CONTAINER, String.valueOf(trustContainerAddress));
        for (RuleForm rule : rules) {
            putIfSet(properties, SudoSettings.ruleKey(rule.getId(), SudoSettings.ATTR_USERS),
                    String.join(LIST_SEPARATOR, rule.getUsers()));
            putIfSet(properties, SudoSettings.ruleKey(rule.getId(), SudoSettings.ATTR_GROUPS),
                    String.join(LIST_SEPARATOR, rule.getGroups()));
            putIfSet(properties, SudoSettings.ruleKey(rule.getId(), SudoSettings.ATTR_TARGET), rule.getTarget());
            putIfSet(properties, SudoSettings.ruleKey(rule.getId(), SudoSettings.ATTR_PROOFS),
                    String.join(LIST_SEPARATOR, rule.getProofs()));
        }
        return properties;
    }

    private static void putIfSet(Map<String, String> properties, String key, String value) {
        if (!value.isEmpty()) {
            properties.put(key, value);
        }
    }

    private static boolean isTrue(String value) {
        return "true".equalsIgnoreCase(trim(value));
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }

    public boolean isEnabled() {
        return enabled;
    }

    public int getDurationSeconds() {
        return durationSeconds;
    }

    public int getMaxAttempts() {
        return maxAttempts;
    }

    public int getAttemptWindowSeconds() {
        return attemptWindowSeconds;
    }

    public int getFactorMinAgeSeconds() {
        return factorMinAgeSeconds;
    }

    public List<RuleForm> getRules() {
        return rules;
    }

    public String getRootLoginMode() {
        return rootLoginMode;
    }

    public List<String> getAllowedIps() {
        return allowedIps;
    }

    public String getClientIpHeader() {
        return clientIpHeader;
    }

    public String getClientIpPosition() {
        return clientIpPosition;
    }

    public boolean isTrustContainerAddress() {
        return trustContainerAddress;
    }

    public boolean isNotifyOnConfigChange() {
        return notifyOnConfigChange;
    }

    /** Collects the values of a form. Not thread-safe; used once. */
    public static final class Builder {
        private boolean enabled = true;
        private int durationSeconds = SudoSettings.DEFAULT_DURATION_SECONDS;
        private int maxAttempts = SudoSettings.DEFAULT_MAX_ATTEMPTS;
        private int attemptWindowSeconds = SudoSettings.DEFAULT_ATTEMPT_WINDOW_SECONDS;
        private int factorMinAgeSeconds = SudoSettings.DEFAULT_FACTOR_MIN_AGE_SECONDS;
        private List<RuleForm> rules = Collections.emptyList();
        private String rootLoginMode = RootLoginSettings.MODE_ALLOW;
        private List<String> allowedIps = Collections.emptyList();
        private String clientIpHeader = "";
        private String clientIpPosition = "";
        private boolean trustContainerAddress;
        private boolean notifyOnConfigChange = true;

        private Builder() {
        }

        public Builder enabled(boolean value) {
            enabled = value;
            return this;
        }

        public Builder durationSeconds(int value) {
            durationSeconds = value;
            return this;
        }

        public Builder maxAttempts(int value) {
            maxAttempts = value;
            return this;
        }

        public Builder attemptWindowSeconds(int value) {
            attemptWindowSeconds = value;
            return this;
        }

        public Builder factorMinAgeSeconds(int value) {
            factorMinAgeSeconds = value;
            return this;
        }

        public Builder rules(List<RuleForm> value) {
            rules = value == null ? Collections.emptyList() : value;
            return this;
        }

        public Builder rootLoginMode(String value) {
            rootLoginMode = value;
            return this;
        }

        public Builder allowedIps(List<String> value) {
            allowedIps = value;
            return this;
        }

        public Builder clientIpHeader(String value) {
            clientIpHeader = value;
            return this;
        }

        public Builder clientIpPosition(String value) {
            clientIpPosition = value;
            return this;
        }

        public Builder trustContainerAddress(boolean value) {
            trustContainerAddress = value;
            return this;
        }

        public Builder notifyOnConfigChange(boolean value) {
            notifyOnConfigChange = value;
            return this;
        }

        public SettingsForm build() {
            return new SettingsForm(this);
        }
    }
}
