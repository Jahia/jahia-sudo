package org.jahia.community.sudo.admin;

import org.jahia.community.sudo.SudoConstants;
import org.jahia.community.sudo.config.SudoSettings;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the rules as the file writes them, also a rule that the module skips, so that the page
 * shows it and the operator can fix it or remove it.
 */
final class RuleReader {

    /** The group of {@link #RULE_KEY} that holds the identifier of the rule. */
    static final int ID_GROUP = 1;
    /** The group of {@link #RULE_KEY} that holds the attribute of the rule. */
    static final int ATTRIBUTE_GROUP = 2;
    /**
     * A key of a rule as the file or the page may write it. The identifier is wider than the one that
     * the module accepts ({@code [A-Za-z0-9_-]{1,64}}, see {@link SudoSettings}), so that a rule that
     * the module skips still shows: any characters but a dot, at most 255 of them, matched once and
     * possessively, so that the match never backtracks.
     */
    static final Pattern RULE_KEY =
            Pattern.compile("rule\\.([^.]{1,255}+)\\.(users|groups|target|proofs)");

    private RuleReader() {
        // static helpers only
    }

    /**
     * @return the rules, ordered by identifier, as the module orders them. A rule that does not write
     *         its target or its proofs shows the value that the module uses: root and the password.
     *         A key that the file holds with an empty value shows empty, so that the page never shows
     *         another meaning than the one of the file.
     */
    static List<RuleForm> read(Map<String, String> raw) {
        Map<String, Map<String, String>> byId = new TreeMap<>();
        raw.forEach((key, value) -> {
            Matcher matcher = RULE_KEY.matcher(key);
            if (matcher.matches()) {
                byId.computeIfAbsent(matcher.group(ID_GROUP), id -> new TreeMap<>())
                        .put(matcher.group(ATTRIBUTE_GROUP), value);
            }
        });
        List<RuleForm> rules = new ArrayList<>();
        byId.forEach((id, attributes) -> rules.add(new RuleForm(id,
                split(attributes.get(SudoSettings.ATTR_USERS)),
                split(attributes.get(SudoSettings.ATTR_GROUPS)),
                attributes.getOrDefault(SudoSettings.ATTR_TARGET, SudoConstants.ROOT_TARGET),
                attributes.containsKey(SudoSettings.ATTR_PROOFS) ? split(attributes.get(SudoSettings.ATTR_PROOFS))
                        : List.of(SudoConstants.PROOF_PASSWORD))));
        return rules;
    }

    /** @return true if the page shows this key: a key of a rule that the page reads */
    static boolean isRuleKey(String key) {
        return key != null && RULE_KEY.matcher(key).matches();
    }

    /** @return the entries of a comma-separated list, trimmed, without the empty ones */
    static List<String> split(String value) {
        return value == null ? List.of() : RuleForm.cleanList(Arrays.asList(value.split(",")));
    }
}
