package org.jahia.community.sudo.config;

import org.jahia.community.sudo.SudoConstants;
import org.jahia.community.sudo.policy.PolicyRule;
import org.jahia.community.sudo.policy.SudoPolicy;
import org.jahia.community.sudo.rootlogin.ClientAddressSource;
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
 * A value that cannot be read never widens access: a number takes the strictest value of its range,
 * a rule that is not valid is left out, and each case adds a warning for the operator. A key that is there with
 * an empty value is such a value: Felix FileInstall writes an empty value for a placeholder whose
 * variable is not set. Only a key that is not there takes its default.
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

    public static final String KEY_ENABLED = "enabled";
    public static final String KEY_DURATION = "elevation.durationSeconds";
    public static final String KEY_MAX_ATTEMPTS = "elevation.maxAttempts";
    public static final String KEY_ATTEMPT_WINDOW = "elevation.attemptWindowSeconds";
    public static final String KEY_FACTOR_MIN_AGE = "proof.factorMinAgeSeconds";
    public static final String KEY_NOTIFY_CONFIG_CHANGE = "notification.configChange";

    /** Start of every key of a rule: rule.&lt;id&gt;.&lt;attribute&gt;. */
    public static final String RULE_PREFIX = "rule.";
    public static final String ATTR_USERS = "users";
    public static final String ATTR_GROUPS = "groups";
    public static final String ATTR_TARGET = "target";
    public static final String ATTR_PROOFS = "proofs";
    private static final String RULE_ID = "[A-Za-z0-9_-]{1,64}";
    private static final Pattern RULE_ID_PATTERN = Pattern.compile(RULE_ID);
    private static final Pattern RULE_KEY =
            Pattern.compile("rule\\.(" + RULE_ID + ")\\.(users|groups|target|proofs)");
    /**
     * The characters that no name holds: '|', and the Unicode categories Cc (controls), Cf (format
     * characters such as bidi overrides and zero-width characters), Zl and Zp (line and paragraph
     * separators). They could start a new line, reorder the text after them, or hide a part of a name.
     */
    private static final String NOT_IN_A_NAME = "|\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}";
    private static final Pattern PRINCIPAL = Pattern.compile("[^" + NOT_IN_A_NAME + "]{1,255}");
    private static final Pattern TARGET = Pattern.compile("[^/\\s" + NOT_IN_A_NAME + "]{1,255}");
    private static final Pattern PROOF = Pattern.compile("[a-z0-9_-]{1,32}");
    private static final String PLACEHOLDER_START = "${";
    /** Groups that hold every user: a rule that names one would let anybody elevate. */
    /** The keys that the module reads, besides the keys of the rules. */
    private static final Set<String> KNOWN_KEYS = Set.of(KEY_ENABLED, KEY_DURATION, KEY_MAX_ATTEMPTS,
            KEY_ATTEMPT_WINDOW, KEY_FACTOR_MIN_AGE, KEY_NOTIFY_CONFIG_CHANGE, RootLoginSettings.KEY_MODE,
            RootLoginSettings.KEY_ALLOWED_IPS, ClientAddressSource.KEY_HEADER, ClientAddressSource.KEY_POSITION,
            ClientAddressSource.KEY_TRUST_CONTAINER);
    private static final Set<String> EVERYONE_GROUPS = Set.of(JahiaGroupManagerService.GUEST_GROUPNAME,
            JahiaGroupManagerService.USERS_GROUPNAME, JahiaGroupManagerService.SITE_USERS_GROUPNAME);

    private final boolean enabled;
    private final boolean notifyOnConfigChange;
    private final Limits limits;
    private final List<PolicyRule> rules;
    private final RootLoginSettings rootLogin;
    private final List<SettingsIssue> issues;

    private SudoSettings(boolean enabled, boolean notifyOnConfigChange, Limits limits, List<PolicyRule> rules,
            RootLoginSettings rootLogin, List<SettingsIssue> issues) {
        this.enabled = enabled;
        this.notifyOnConfigChange = notifyOnConfigChange;
        this.limits = limits;
        this.rules = Collections.unmodifiableList(new ArrayList<>(rules));
        this.rootLogin = rootLogin;
        this.issues = Collections.unmodifiableList(new ArrayList<>(issues));
    }

    /**
     * @return settings that allow nothing; the state of the module before it reads its configuration
     */
    public static SudoSettings disabled() {
        Limits defaults = new Limits(DEFAULT_DURATION_SECONDS, DEFAULT_MAX_ATTEMPTS, DEFAULT_ATTEMPT_WINDOW_SECONDS,
                DEFAULT_FACTOR_MIN_AGE_SECONDS);
        return new SudoSettings(false, true, defaults, Collections.emptyList(), RootLoginSettings.open(),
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
        SettingsIssues found = new SettingsIssues();
        reportPlaceholders(values, found);
        boolean enabled = readEnabled(values.get(KEY_ENABLED), found);
        // A number that cannot be used takes the strictest end of its range: the shortest
        // elevation, the fewest attempts, the longest window, the oldest authenticator.
        int duration = readInt(values, new Range(KEY_DURATION, DEFAULT_DURATION_SECONDS, MIN_DURATION_SECONDS,
                MAX_DURATION_SECONDS, MIN_DURATION_SECONDS), found);
        int maxAttempts = readInt(values, new Range(KEY_MAX_ATTEMPTS, DEFAULT_MAX_ATTEMPTS, MIN_MAX_ATTEMPTS,
                MAX_MAX_ATTEMPTS, MIN_MAX_ATTEMPTS), found);
        int window = readInt(values, new Range(KEY_ATTEMPT_WINDOW, DEFAULT_ATTEMPT_WINDOW_SECONDS,
                MIN_ATTEMPT_WINDOW_SECONDS, MAX_ATTEMPT_WINDOW_SECONDS, MAX_ATTEMPT_WINDOW_SECONDS), found);
        int factorMinAge = readInt(values, new Range(KEY_FACTOR_MIN_AGE, DEFAULT_FACTOR_MIN_AGE_SECONDS,
                MIN_FACTOR_MIN_AGE_SECONDS, MAX_FACTOR_MIN_AGE_SECONDS, MAX_FACTOR_MIN_AGE_SECONDS), found);
        List<PolicyRule> rules = readRules(values, found);
        // Root may only be refused a direct login while an elevation can still lead to it.
        boolean rootReachable = enabled && SudoPolicy.grantsTarget(rules, SudoConstants.ROOT_TARGET);
        RootLoginSettings rootLogin = RootLoginSettings.read(values, rootReachable, found);
        boolean notify = readNotify(values.get(KEY_NOTIFY_CONFIG_CHANGE), found);
        Limits limits = new Limits(duration, maxAttempts, window, factorMinAge);
        return new SudoSettings(enabled, notify, limits, rules, rootLogin, found.all());
    }

    /**
     * @param key a key of the configuration
     * @return true if the module reads this key: a key of its own or a key of a rule
     */
    public static boolean isKnownKey(String key) {
        return key != null && (KNOWN_KEYS.contains(key) || key.startsWith(RULE_PREFIX));
    }

    /**
     * @param id an identifier of a rule
     * @return true if the identifier can be written in the keys of a rule
     */
    public static boolean isValidRuleId(String id) {
        return id != null && RULE_ID_PATTERN.matcher(id).matches();
    }

    /** @return the key of an attribute of a rule: rule.&lt;id&gt;.&lt;attribute&gt; */
    public static String ruleKey(String id, String attribute) {
        return RULE_PREFIX + id + "." + attribute;
    }

    /**
     * @param value a value of the configuration, possibly null
     * @return true if it holds a placeholder ${...}, which Felix FileInstall would resolve when it
     *         reads the file again; an unknown variable then becomes an empty value
     */
    public static boolean hasPlaceholder(String value) {
        return value != null && value.contains(PLACEHOLDER_START);
    }

    /**
     * Names each key besides the keys of the rules that holds a placeholder. Its value is then read
     * as any value that cannot be read: it never gives more access. The rules report their own.
     */
    private static void reportPlaceholders(Map<String, String> values, SettingsIssues found) {
        values.forEach((key, value) -> {
            if (KNOWN_KEYS.contains(key) && hasPlaceholder(value)) {
                found.add(key, IssueCode.PLACEHOLDER, "'" + key + "' holds a placeholder " + PLACEHOLDER_START
                        + "...}, which the module does not use");
            }
        });
    }

    private static boolean readEnabled(String value, SettingsIssues found) {
        if (value == null || "true".equalsIgnoreCase(value)) {
            return true;
        }
        if (!"false".equalsIgnoreCase(value)) {
            found.add(KEY_ENABLED, IssueCode.INVALID_BOOLEAN,
                    "'" + KEY_ENABLED + "' must be true or false: the module is disabled until it is fixed");
        }
        return false;
    }

    /** A value that cannot be read keeps the notifications: one mail too many is the safe side. */
    private static boolean readNotify(String value, SettingsIssues found) {
        if (value == null || "true".equalsIgnoreCase(value)) {
            return true;
        }
        if ("false".equalsIgnoreCase(value)) {
            return false;
        }
        found.add(KEY_NOTIFY_CONFIG_CHANGE, IssueCode.INVALID_BOOLEAN,
                "'" + KEY_NOTIFY_CONFIG_CHANGE + "' must be true or false: using true");
        return true;
    }

    /**
     * Reads a number. A key that is not there takes its default; a value that is empty, not a
     * number or out of range takes the strictest value of the range, so that it never gives more
     * access than the operator meant.
     */
    private static int readInt(Map<String, String> values, Range range, SettingsIssues found) {
        String value = values.get(range.key);
        if (value == null) {
            return range.defaultValue;
        }
        try {
            int parsed = Integer.parseInt(value);
            if (parsed >= range.min && parsed <= range.max) {
                return parsed;
            }
        } catch (NumberFormatException e) {
            // reported below, together with a value that is out of range
        }
        found.add(range.key, IssueCode.OUT_OF_RANGE, "'" + range.key + "' must be a number from " + range.min + " to "
                + range.max + ": using " + range.strictest + ", the strictest value");
        return range.strictest;
    }

    /** The range of a number of the configuration, its default, and its strictest value. Immutable. */
    private static final class Range {
        private final String key;
        private final int defaultValue;
        private final int min;
        private final int max;
        private final int strictest;

        private Range(String key, int defaultValue, int min, int max, int strictest) {
            this.key = key;
            this.defaultValue = defaultValue;
            this.min = min;
            this.max = max;
            this.strictest = strictest;
        }
    }

    private static List<PolicyRule> readRules(Map<String, String> values, SettingsIssues found) {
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
                found.add(key, IssueCode.INVALID_RULE_KEY, "Ignored '" + key + "': a rule key is rule.<id>.users,"
                        + " .groups, .target or .proofs, and <id> holds letters, digits, '-' and '_' only");
            }
        }
        List<PolicyRule> rules = new ArrayList<>();
        byId.forEach((id, attributes) -> {
            PolicyRule rule = readRule(id, attributes, found);
            if (rule != null) {
                rules.add(rule);
            }
        });
        return rules;
    }

    private static PolicyRule readRule(String id, Map<String, String> attributes, SettingsIssues found) {
        String label = "Rule '" + id + "'";
        Set<String> users = readList(attributes.get(ATTR_USERS), PRINCIPAL, false,
                new ListContext(ruleKey(id, ATTR_USERS), IssueCode.INVALID_USER, label + " user"), found);
        Set<String> groups = readGroups(attributes.get(ATTR_GROUPS), id, found);
        if (users.isEmpty() && groups.isEmpty()) {
            found.add(ruleKey(id, ATTR_USERS), IssueCode.NO_PRINCIPAL,
                    label + " names no valid user and no valid group: skipped");
            return null;
        }
        String target = attributes.get(ATTR_TARGET);
        if (hasPlaceholder(target)) {
            found.add(ruleKey(id, ATTR_TARGET), IssueCode.PLACEHOLDER, label + " has a target that holds a placeholder "
                    + PLACEHOLDER_START + "...}: skipped");
            return null;
        }
        if (target == null) {
            target = SudoConstants.ROOT_TARGET;
        } else if (target.isEmpty()) {
            found.add(ruleKey(id, ATTR_TARGET), IssueCode.INVALID_TARGET, label + " has an empty target: skipped."
                    + " Write root or a user name");
            return null;
        } else if (!TARGET.matcher(target).matches()) {
            found.add(ruleKey(id, ATTR_TARGET), IssueCode.INVALID_TARGET,
                    label + " has a target that is not a user name: skipped");
            return null;
        }
        Set<String> proofs;
        String proofValue = attributes.get(ATTR_PROOFS);
        if (proofValue == null) {
            proofs = Set.of(SudoConstants.PROOF_PASSWORD);
        } else {
            proofs = readList(proofValue, PROOF, true,
                    new ListContext(ruleKey(id, ATTR_PROOFS), IssueCode.INVALID_PROOF, label + " proof"), found);
            if (proofs.isEmpty()) {
                found.add(ruleKey(id, ATTR_PROOFS), IssueCode.NO_PROOF, label + " accepts no valid proof: skipped");
                return null;
            }
        }
        return new PolicyRule(id, users, groups, target, proofs);
    }

    private static Set<String> readGroups(String value, String id, SettingsIssues found) {
        String label = "Rule '" + id + "'";
        String field = ruleKey(id, ATTR_GROUPS);
        Set<String> groups = new LinkedHashSet<>();
        for (String group : readList(value, PRINCIPAL, false,
                new ListContext(field, IssueCode.INVALID_GROUP, label + " group"), found)) {
            int separator = group.indexOf(':');
            String name = separator < 0 ? group : group.substring(0, separator);
            if (EVERYONE_GROUPS.contains(name)) {
                found.add(field, IssueCode.EVERYONE_GROUP,
                        label + ": the group '" + group + "' holds every user and is ignored");
            } else if (name.isEmpty() || separator == group.length() - 1) {
                found.add(field, IssueCode.INVALID_GROUP,
                        label + ": '" + group + "' is not a group; write name or name:siteKey");
            } else {
                groups.add(group);
            }
        }
        return groups;
    }

    private static Set<String> readList(String value, Pattern valid, boolean lowerCase, ListContext context,
            SettingsIssues found) {
        Set<String> result = new LinkedHashSet<>();
        if (value == null) {
            return result;
        }
        if (value.trim().isEmpty()) {
            found.add(context.field, context.code, context.label + " list is empty, which the module refuses");
            return result;
        }
        for (String part : value.split(",")) {
            String item = lowerCase ? part.trim().toLowerCase(Locale.ROOT) : part.trim();
            if (item.isEmpty()) {
                continue;
            }
            if (hasPlaceholder(item)) {
                found.add(context.field, IssueCode.PLACEHOLDER,
                        context.label + " entry ignored: it holds a placeholder " + PLACEHOLDER_START + "...}");
            } else if (valid.matcher(item).matches()) {
                result.add(item);
            } else {
                found.add(context.field, context.code,
                        context.label + " entry ignored: it holds characters that are not allowed");
            }
        }
        return result;
    }

    /** Where the entries of a list come from, to name them in an issue. Immutable. */
    private static final class ListContext {
        private final String field;
        private final IssueCode code;
        private final String label;

        private ListContext(String field, IssueCode code, String label) {
            this.field = field;
            this.code = code;
            this.label = label;
        }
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

    /** @return true if a change of the configuration sends a mail to the administrator */
    public boolean isNotifyOnConfigChange() {
        return notifyOnConfigChange;
    }

    /** @return what the operator should fix in the configuration, in words; cannot be modified */
    public List<String> getWarnings() {
        List<String> messages = new ArrayList<>(issues.size());
        issues.forEach(issue -> messages.add(issue.getMessage()));
        return Collections.unmodifiableList(messages);
    }

    /** @return what the operator should fix in the configuration, with the key and a code; cannot be modified */
    public List<SettingsIssue> getIssues() {
        return issues;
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
