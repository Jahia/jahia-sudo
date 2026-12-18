package org.jahia.community.sudo.admin;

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

    private static final int ID_GROUP = 1;
    private static final int ATTRIBUTE_GROUP = 2;
    private static final Pattern RULE_KEY =
            Pattern.compile("rule\\.([^.]+)\\.(users|groups|target|proofs)");

    private RuleReader() {
        // static helpers only
    }

    /** @return the rules, ordered by identifier, as the module orders them */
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
                attributes.get(SudoSettings.ATTR_TARGET),
                split(attributes.get(SudoSettings.ATTR_PROOFS)))));
        return rules;
    }

    /** @return the entries of a comma-separated list, trimmed, without the empty ones */
    static List<String> split(String value) {
        return value == null ? List.of() : RuleForm.cleanList(Arrays.asList(value.split(",")));
    }
}
