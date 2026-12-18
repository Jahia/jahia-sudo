package org.jahia.community.sudo.config;

import org.jahia.community.sudo.SudoConstants;
import org.jahia.community.sudo.policy.PolicyRule;
import org.jahia.community.sudo.policy.SudoPolicy;
import org.jahia.community.sudo.rootlogin.RootLoginSettings;
import org.jahia.services.usermanager.JahiaGroupManagerService;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The settings of the module, read from the OSGi configuration. Immutable: a change of the
 * configuration builds a new instance.
 * <p>
 * A value that cannot be read never widens access: a number falls back to its default, a rule that
 * is not valid is left out, and each case adds a warning for the operator.
 */
public final class SudoSettings {

    public static final int DEFAULT_DURATION_SECONDS = 900;
    public static final int MIN_DURATION_SECONDS = 30;
    public static final int MAX_DURATION_SECONDS = 3600;

    public static final int DEFAULT_MAX_ATTEMPTS = 3;
    public static final int MIN_MAX_ATTEMPTS = 1;
    public static final int MAX_MAX_ATTEMPTS = 10;

    public static final int DEFAULT_ATTEMPT_WINDOW_SECONDS = 600;
    public static final int MIN_ATTEMPT_WINDOW_SECONDS = 60;
    public static final int MAX_ATTEMPT_WINDOW_SECONDS = 86400;

    public static final int DEFAULT_FACTOR_MIN_AGE_SECONDS = 86400;
    public static final int MIN_FACTOR_MIN_AGE_SECONDS = 0;
    public static final int MAX_FACTOR_MIN_AGE_SECONDS = 2592000;

    static final String KEY_ENABLED = "enabled";
    static final String KEY_DURATION = "elevation.durationSeconds";
    static final String KEY_MAX_ATTEMPTS = "elevation.maxAttempts";
    static final String KEY_ATTEMPT_WINDOW = "elevation.attemptWindowSeconds";
    static final String KEY_FACTOR_MIN_AGE = "proof.factorMinAgeSeconds";

    private static final String RULE_PREFIX = "rule.";
    private static final String ATTR_USERS = "users";
    private static final String ATTR_GROUPS = "groups";
    private static final String ATTR_TARGET = "target";
    private static final String ATTR_PROOFS = "proofs";
    private static final Pattern RULE_KEY =
            Pattern.compile("rule\\.([A-Za-z0-9_-]{1,64})\\.(users|groups|target|proofs)");
    private static final Pattern PRINCIPAL = Pattern.compile("[^|\\p{Cntrl}]{1,255}");
    private static final Pattern TARGET = Pattern.compile("[^|/\\s\\p{Cntrl}]{1,255}");
    private static final Pattern PROOF = Pattern.compile("[a-z0-9_-]{1,32}");
    /** Groups that hold every user: a rule that names one would let anybody elevate. */
    private static final Set<String> EVERYONE_GROUPS = Set.of(JahiaGroupManagerService.GUEST_GROUPNAME,
            JahiaGroupManagerService.USERS_GROUPNAME, JahiaGroupManagerService.SITE_USERS_GROUPNAME);

    private final boolean enabled;
    private final Limits limits;
    private final List<PolicyRule> rules;
    private final RootLoginSettings rootLogin;
    private final List<String> warnings;

    private SudoSettings(boolean enabled, Limits limits, List<PolicyRule> rules, RootLoginSettings rootLogin,
            List<String> warnings) {
        this.enabled = enabled;
        this.limits = limits;
        this.rules = Collections.unmodifiableList(new ArrayList<>(rules));
        this.rootLogin = rootLogin;
        this.warnings = Collections.unmodifiableList(new ArrayList<>(warnings));
    }

    /**
     * @return settings that allow nothing; the state of the module before it reads its configuration
     */
    public static SudoSettings disabled() {
        Limits defaults = new Limits(DEFAULT_DURATION_SECONDS, DEFAULT_MAX_ATTEMPTS, DEFAULT_ATTEMPT_WINDOW_SECONDS,
                DEFAULT_FACTOR_MIN_AGE_SECONDS);
        return new SudoSettings(false, defaults, Collections.emptyList(), RootLoginSettings.open(),
                Collections.emptyList());
    }

    /**
     * Reads the settings from the properties of the OSGi configuration.
     *
     * @param properties the properties, possibly null
     * @return the settings; with no property the module is enabled and no rule lets anybody elevate
     */
    public static SudoSettings fromProperties(Map<String, ?> properties) {
        // Sorted, so that rules and warnings come out in the same order on every node.
        Map<String, String> values = new TreeMap<>();
        if (properties != null) {
            properties.forEach((key, value) -> values.put(String.valueOf(key), value == null ? "" : String.valueOf(value).trim()));
        }
        List<String> warnings = new ArrayList<>();
        boolean enabled = readEnabled(values.get(KEY_ENABLED), warnings);
        int duration = readInt(values, KEY_DURATION, DEFAULT_DURATION_SECONDS, MIN_DURATION_SECONDS,
                MAX_DURATION_SECONDS, warnings);
        int maxAttempts = readInt(values, KEY_MAX_ATTEMPTS, DEFAULT_MAX_ATTEMPTS, MIN_MAX_ATTEMPTS,
                MAX_MAX_ATTEMPTS, warnings);
        int window = readInt(values, KEY_ATTEMPT_WINDOW, DEFAULT_ATTEMPT_WINDOW_SECONDS, MIN_ATTEMPT_WINDOW_SECONDS,
                MAX_ATTEMPT_WINDOW_SECONDS, warnings);
        int factorMinAge = readInt(values, KEY_FACTOR_MIN_AGE, DEFAULT_FACTOR_MIN_AGE_SECONDS,
                MIN_FACTOR_MIN_AGE_SECONDS, MAX_FACTOR_MIN_AGE_SECONDS, warnings);
        List<PolicyRule> rules = readRules(values, warnings);
        // Root may only be refused a direct login while an elevation can still lead to it.
        boolean rootReachable = enabled && SudoPolicy.grantsTarget(rules, SudoConstants.ROOT_TARGET);
        RootLoginSettings rootLogin = RootLoginSettings.read(values, rootReachable, warnings);
        Limits limits = new Limits(duration, maxAttempts, window, factorMinAge);
        return new SudoSettings(enabled, limits, rules, rootLogin, warnings);
    }

    private static boolean readEnabled(String value, List<String> warnings) {
        if (value == null || value.isEmpty() || "true".equalsIgnoreCase(value)) {
            return true;
        }
        if (!"false".equalsIgnoreCase(value)) {
            warnings.add("'" + KEY_ENABLED + "' must be true or false: the module is disabled until it is fixed");
        }
        return false;
    }

    private static int readInt(Map<String, String> values, String key, int defaultValue, int min, int max,
            List<String> warnings) {
        String value = values.get(key);
        if (value == null || value.isEmpty()) {
            return defaultValue;
        }
        try {
            int parsed = Integer.parseInt(value);
            if (parsed >= min && parsed <= max) {
                return parsed;
            }
        } catch (NumberFormatException e) {
            // reported below, together with a value that is out of range
        }
        warnings.add("'" + key + "' must be a number from " + min + " to " + max + ": using " + defaultValue);
        return defaultValue;
    }

    private static List<PolicyRule> readRules(Map<String, String> values, List<String> warnings) {
        Map<String, Map<String, String>> byId = new TreeMap<>();
        for (Map.Entry<String, String> entry : values.entrySet()) {
            String key = entry.getKey();
            if (!key.startsWith(RULE_PREFIX)) {
                continue;
            }
            Matcher matcher = RULE_KEY.matcher(key);
            if (matcher.matches()) {
                byId.computeIfAbsent(matcher.group(1), id -> new TreeMap<>()).put(matcher.group(2), entry.getValue());
            } else {
                warnings.add("Ignored '" + key + "': a rule key is rule.<id>.users, .groups, .target or .proofs,"
                        + " and <id> holds letters, digits, '-' and '_' only");
            }
        }
        List<PolicyRule> rules = new ArrayList<>();
        byId.forEach((id, attributes) -> {
            PolicyRule rule = readRule(id, attributes, warnings);
            if (rule != null) {
                rules.add(rule);
            }
        });
        return rules;
    }

    private static PolicyRule readRule(String id, Map<String, String> attributes, List<String> warnings) {
        String label = "Rule '" + id + "'";
        Set<String> users = readList(attributes.get(ATTR_USERS), PRINCIPAL, false, label + " user", warnings);
        Set<String> groups = readGroups(attributes.get(ATTR_GROUPS), label, warnings);
        if (users.isEmpty() && groups.isEmpty()) {
            warnings.add(label + " names no valid user and no valid group: skipped");
            return null;
        }
        String target = attributes.get(ATTR_TARGET);
        if (target == null || target.isEmpty()) {
            target = SudoConstants.ROOT_TARGET;
        } else if (!TARGET.matcher(target).matches()) {
            warnings.add(label + " has a target that is not a user name: skipped");
            return null;
        }
        Set<String> proofs;
        String proofValue = attributes.get(ATTR_PROOFS);
        if (proofValue == null || proofValue.isEmpty()) {
            proofs = Set.of(SudoConstants.PROOF_PASSWORD);
        } else {
            proofs = readList(proofValue, PROOF, true, label + " proof", warnings);
            if (proofs.isEmpty()) {
                warnings.add(label + " accepts no valid proof: skipped");
                return null;
            }
        }
        return new PolicyRule(id, users, groups, target, proofs);
    }

    private static Set<String> readGroups(String value, String label, List<String> warnings) {
        Set<String> groups = new LinkedHashSet<>();
        for (String group : readList(value, PRINCIPAL, false, label + " group", warnings)) {
            int separator = group.indexOf(':');
            String name = separator < 0 ? group : group.substring(0, separator);
            if (EVERYONE_GROUPS.contains(name)) {
                warnings.add(label + ": the group '" + group + "' holds every user and is ignored");
            } else if (name.isEmpty() || separator == group.length() - 1) {
                warnings.add(label + ": '" + group + "' is not a group; write name or name:siteKey");
            } else {
                groups.add(group);
            }
        }
        return groups;
    }

    private static Set<String> readList(String value, Pattern valid, boolean lowerCase, String label,
            List<String> warnings) {
        Set<String> result = new LinkedHashSet<>();
        if (value == null) {
            return result;
        }
        for (String part : value.split(",")) {
            String item = lowerCase ? part.trim().toLowerCase(Locale.ROOT) : part.trim();
            if (item.isEmpty()) {
                continue;
            }
            if (valid.matcher(item).matches()) {
                result.add(item);
            } else {
                warnings.add(label + " entry ignored: it holds characters that are not allowed");
            }
        }
        return result;
    }

    public boolean isEnabled() {
        return enabled;
    }

    /** @return how long an elevation lasts, in seconds; it is not extended by activity */
    public int getDurationSeconds() {
        return limits.durationSeconds;
    }

    /** @return how many failed proofs a user may give within the attempt window */
    public int getMaxAttempts() {
        return limits.maxAttempts;
    }

    /** @return length of the attempt window, in seconds */
    public int getAttemptWindowSeconds() {
        return limits.attemptWindowSeconds;
    }

    /**
     * @return how long ago, in seconds, the user must have enrolled the means of a proof (an
     *         authenticator, for example) for the proof to count
     */
    public int getFactorMinAgeSeconds() {
        return limits.factorMinAgeSeconds;
    }

    /** @return the rules, ordered by identifier; cannot be modified */
    public List<PolicyRule> getRules() {
        return rules;
    }

    /** @return whether the root account may sign in directly, and from where */
    public RootLoginSettings getRootLogin() {
        return rootLogin;
    }

    /** @return what the operator should fix in the configuration; cannot be modified */
    public List<String> getWarnings() {
        return warnings;
    }

    /** The durations and the counts of the configuration. Immutable. */
    private static final class Limits {
        private final int durationSeconds;
        private final int maxAttempts;
        private final int attemptWindowSeconds;
        private final int factorMinAgeSeconds;

        private Limits(int durationSeconds, int maxAttempts, int attemptWindowSeconds, int factorMinAgeSeconds) {
            this.durationSeconds = durationSeconds;
            this.maxAttempts = maxAttempts;
            this.attemptWindowSeconds = attemptWindowSeconds;
            this.factorMinAgeSeconds = factorMinAgeSeconds;
        }
    }
}
