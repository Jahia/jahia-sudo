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
import java.util.Set;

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
    private final Integer durationSeconds;
    private final Integer maxAttempts;
    private final Integer attemptWindowSeconds;
    private final Integer factorMinAgeSeconds;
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
     * value that the module cannot use. The page never shows another value instead of the one of
     * the file: a number that is not a number shows no value, a mode that is neither allow nor deny
     * shows no choice, and an empty value shows empty. A key that is not there shows the value
     * that the module uses for it. The warnings of the module say what is wrong.
     *
     * @param raw       the properties of the configuration
     * @param effective what the module read from them
     */
    public static SettingsForm fromProperties(Map<String, String> raw, SudoSettings effective) {
        return builder()
                .enabled(effective.isEnabled())
                .durationSeconds(number(raw, SudoSettings.KEY_DURATION, effective.getDurationSeconds()))
                .maxAttempts(number(raw, SudoSettings.KEY_MAX_ATTEMPTS, effective.getMaxAttempts()))
                .attemptWindowSeconds(number(raw, SudoSettings.KEY_ATTEMPT_WINDOW, effective.getAttemptWindowSeconds()))
                .factorMinAgeSeconds(number(raw, SudoSettings.KEY_FACTOR_MIN_AGE, effective.getFactorMinAgeSeconds()))
                .rules(RuleReader.read(raw))
                .rootLoginMode(mode(raw.get(RootLoginSettings.KEY_MODE)))
                .allowedIps(RuleReader.split(raw.get(RootLoginSettings.KEY_ALLOWED_IPS)))
                .clientIpHeader(raw.get(ClientAddressSource.KEY_HEADER))
                .clientIpPosition(raw.get(ClientAddressSource.KEY_POSITION))
                .trustContainerAddress(isTrue(raw.get(ClientAddressSource.KEY_TRUST_CONTAINER)))
                .notifyOnConfigChange(effective.isNotifyOnConfigChange())
                .build();
    }

    /**
     * A request of the API may give only the fields that it changes: each field that it omits takes
     * the value of the stored form, so a removal is always explicit.
     *
     * @param stored  the form of the configuration now, as {@link #fromProperties} reads it
     * @param omitted the fields that the request omits
     * @return a new form; this form when nothing is omitted
     */
    public SettingsForm keeping(SettingsForm stored, Set<FormField> omitted) {
        if (omitted.isEmpty()) {
            return this;
        }
        Builder kept = toBuilder();
        Builder source = stored.toBuilder();
        if (omitted.contains(FormField.DURATION)) {
            kept.durationSeconds(source.durationSeconds);
        }
        if (omitted.contains(FormField.MAX_ATTEMPTS)) {
            kept.maxAttempts(source.maxAttempts);
        }
        if (omitted.contains(FormField.ATTEMPT_WINDOW)) {
            kept.attemptWindowSeconds(source.attemptWindowSeconds);
        }
        if (omitted.contains(FormField.FACTOR_MIN_AGE)) {
            kept.factorMinAgeSeconds(source.factorMinAgeSeconds);
        }
        if (omitted.contains(FormField.RULES)) {
            kept.rules(source.rules);
        }
        if (omitted.contains(FormField.ALLOWED_IPS)) {
            kept.allowedIps(source.allowedIps);
        }
        if (omitted.contains(FormField.CLIENT_IP_HEADER)) {
            kept.clientIpHeader(source.clientIpHeader);
        }
        if (omitted.contains(FormField.CLIENT_IP_POSITION)) {
            kept.clientIpPosition(source.clientIpPosition);
        }
        return kept.build();
    }

    private Builder toBuilder() {
        return builder().enabled(enabled).durationSeconds(durationSeconds).maxAttempts(maxAttempts)
                .attemptWindowSeconds(attemptWindowSeconds).factorMinAgeSeconds(factorMinAgeSeconds).rules(rules)
                .rootLoginMode(rootLoginMode).allowedIps(allowedIps).clientIpHeader(clientIpHeader)
                .clientIpPosition(clientIpPosition).trustContainerAddress(trustContainerAddress)
                .notifyOnConfigChange(notifyOnConfigChange);
    }

    /** @return the number that the file writes, even out of range; null when it is not a number; the value in use when there is no key */
    private static Integer number(Map<String, String> raw, String key, int inUse) {
        String value = raw.get(key);
        if (value == null) {
            return inUse;
        }
        try {
            return Integer.valueOf(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** @return allow or deny as the file writes it; allow when there is no key; empty for a mode that cannot be read */
    private static String mode(String value) {
        if (value == null) {
            return RootLoginSettings.MODE_ALLOW;
        }
        String mode = value.trim().toLowerCase(Locale.ROOT);
        return RootLoginSettings.MODE_ALLOW.equals(mode) || RootLoginSettings.MODE_DENY.equals(mode) ? mode : "";
    }

    /**
     * @return every key that the form sets, with its value as the file holds it. A number, the
     *         target and the proofs of a rule are always written, so that the check of the module
     *         refuses a missing value instead of taking its default. Any other value that is not set
     *         writes no key, so that a save may remove it: the users or the groups of a rule, the
     *         mode, the addresses and the header.
     */
    public Map<String, String> toProperties() {
        Map<String, String> properties = new LinkedHashMap<>();
        properties.put(SudoSettings.KEY_ENABLED, String.valueOf(enabled));
        properties.put(SudoSettings.KEY_DURATION, text(durationSeconds));
        properties.put(SudoSettings.KEY_MAX_ATTEMPTS, text(maxAttempts));
        properties.put(SudoSettings.KEY_ATTEMPT_WINDOW, text(attemptWindowSeconds));
        properties.put(SudoSettings.KEY_FACTOR_MIN_AGE, text(factorMinAgeSeconds));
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
            properties.put(SudoSettings.ruleKey(rule.getId(), SudoSettings.ATTR_TARGET), rule.getTarget());
            properties.put(SudoSettings.ruleKey(rule.getId(), SudoSettings.ATTR_PROOFS),
                    String.join(LIST_SEPARATOR, rule.getProofs()));
        }
        return properties;
    }

    private static String text(Integer number) {
        return number == null ? "" : String.valueOf(number);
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

    public Integer getDurationSeconds() {
        return durationSeconds;
    }

    public Integer getMaxAttempts() {
        return maxAttempts;
    }

    public Integer getAttemptWindowSeconds() {
        return attemptWindowSeconds;
    }

    public Integer getFactorMinAgeSeconds() {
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
        private Integer durationSeconds = SudoSettings.DEFAULT_DURATION_SECONDS;
        private Integer maxAttempts = SudoSettings.DEFAULT_MAX_ATTEMPTS;
        private Integer attemptWindowSeconds = SudoSettings.DEFAULT_ATTEMPT_WINDOW_SECONDS;
        private Integer factorMinAgeSeconds = SudoSettings.DEFAULT_FACTOR_MIN_AGE_SECONDS;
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

        public Builder durationSeconds(Integer value) {
            durationSeconds = value;
            return this;
        }

        public Builder maxAttempts(Integer value) {
            maxAttempts = value;
            return this;
        }

        public Builder attemptWindowSeconds(Integer value) {
            attemptWindowSeconds = value;
            return this;
        }

        public Builder factorMinAgeSeconds(Integer value) {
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
