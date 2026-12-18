package org.jahia.community.sudo.admin;

import org.jahia.community.sudo.config.IssueCode;
import org.jahia.community.sudo.config.SettingsIssue;
import org.jahia.community.sudo.config.SudoSettings;
import org.jahia.community.sudo.rootlogin.RootLoginSettings;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Checks a form with the code that reads the file: {@link SudoSettings} reads the properties that
 * the save would write, and each of its warnings becomes an error of the field that it names. So
 * the page refuses exactly what the module would ignore or replace.
 * <p>
 * The one exception is the guard of the root login: deny is kept in the file and ignored while no
 * rule has root as its target. It is an advisory, not an error.
 */
final class SettingsValidator {

    private static final String RULES_FIELD = "rules.";
    private static final String ATTR_ID = "id";
    private static final Pattern RULE_FIELD = Pattern.compile("rule\\.(.+)\\.(users|groups|target|proofs)");
    private static final int ID_GROUP = 1;
    private static final int ATTRIBUTE_GROUP = 2;

    private SettingsValidator() {
        // static helpers only
    }

    /**
     * @param form      the values to save
     * @param current   the properties of the configuration now
     * @param confirmed the risky changes that the request confirms
     * @return what the save must refuse, tell or ask
     */
    static Validation validate(SettingsForm form, Map<String, String> current, Set<Confirmation> confirmed) {
        List<FieldError> errors = new ArrayList<>();
        Map<String, Integer> indexById = checkRuleIds(form.getRules(), errors);
        Set<String> wrongIds = wrongIds(form.getRules(), indexById);
        List<SettingsIssue> advisories = new ArrayList<>();
        SudoSettings read = SudoSettings.fromProperties(form.toProperties());
        for (SettingsIssue issue : read.getIssues()) {
            if (issue.getCode().isAdvisory()) {
                advisories.add(issue);
            } else {
                toFieldError(issue, indexById, wrongIds).ifPresent(errors::add);
            }
        }
        if (form.getRootLoginMode().isEmpty()) {
            errors.add(new FieldError(RootLoginSettings.KEY_MODE, IssueCode.INVALID_MODE.name(),
                    "'" + RootLoginSettings.KEY_MODE + "' must be allow or deny"));
        }
        return new Validation(errors, advisories, missingConfirmations(form, read, current, confirmed));
    }

    /** Each rule needs an identifier that a key can hold, and that no other rule of the form has. */
    private static Map<String, Integer> checkRuleIds(List<RuleForm> rules, List<FieldError> errors) {
        Map<String, Integer> indexById = new HashMap<>();
        for (int index = 0; index < rules.size(); index++) {
            String id = rules.get(index).getId();
            String field = RULES_FIELD + index + "." + ATTR_ID;
            if (!SudoSettings.isValidRuleId(id)) {
                errors.add(new FieldError(field, IssueCode.INVALID_RULE_ID.name(),
                        "The identifier of a rule holds 1 to 64 letters, digits, '-' and '_'"));
            } else if (indexById.containsKey(id)) {
                errors.add(new FieldError(field, IssueCode.DUPLICATE_RULE_ID.name(),
                        "Another rule has the identifier '" + id + "'"));
            } else {
                indexById.put(id, index);
                checkPrincipals(rules.get(index), index, errors);
            }
        }
        return indexById;
    }

    /**
     * A rule with no user and no group writes no key at all: the module would not even see it, so
     * the save must say it instead of dropping the rule.
     */
    private static void checkPrincipals(RuleForm rule, int index, List<FieldError> errors) {
        if (rule.getUsers().isEmpty() && rule.getGroups().isEmpty()) {
            errors.add(new FieldError(RULES_FIELD + index + "." + SudoSettings.ATTR_USERS, IssueCode.NO_PRINCIPAL.name(),
                    "Rule '" + rule.getId() + "' names no valid user and no valid group"));
        }
    }

    private static Set<String> wrongIds(List<RuleForm> rules, Map<String, Integer> indexById) {
        Set<String> wrong = new HashSet<>();
        rules.forEach(rule -> {
            if (!indexById.containsKey(rule.getId())) {
                wrong.add(rule.getId());
            }
        });
        return wrong;
    }

    /** A key of a rule becomes the field of the rule in the form; its identifier is already reported when wrong. */
    private static Optional<FieldError> toFieldError(SettingsIssue issue, Map<String, Integer> indexById,
            Set<String> wrongIds) {
        String field = issue.getField();
        if (!field.startsWith(SudoSettings.RULE_PREFIX)) {
            return Optional.of(new FieldError(field, issue.getCode().name(), issue.getMessage()));
        }
        Matcher matcher = RULE_FIELD.matcher(field);
        if (matcher.matches() && indexById.containsKey(matcher.group(ID_GROUP))) {
            String ruleField = RULES_FIELD + indexById.get(matcher.group(ID_GROUP)) + "." + matcher.group(ATTRIBUTE_GROUP);
            return Optional.of(new FieldError(ruleField, issue.getCode().name(), issue.getMessage()));
        }
        boolean isReported = wrongIds.stream().anyMatch(id -> field.startsWith(SudoSettings.RULE_PREFIX + id + "."));
        return isReported ? Optional.empty()
                : Optional.of(new FieldError(field, issue.getCode().name(), issue.getMessage()));
    }

    /**
     * A risky change needs a confirmation when the save makes it: deny when the file does not say
     * deny yet, no rule when the module uses a rule now.
     */
    private static Set<Confirmation> missingConfirmations(SettingsForm form, SudoSettings read,
            Map<String, String> current, Set<Confirmation> confirmed) {
        Set<Confirmation> missing = EnumSet.noneOf(Confirmation.class);
        String currentMode = current.getOrDefault(RootLoginSettings.KEY_MODE, "").trim().toLowerCase(Locale.ROOT);
        if (RootLoginSettings.MODE_DENY.equals(form.getRootLoginMode())
                && !RootLoginSettings.MODE_DENY.equals(currentMode)) {
            missing.add(Confirmation.ROOT_LOGIN_DENY);
        }
        if (read.getRules().isEmpty() && !SudoSettings.fromProperties(current).getRules().isEmpty()) {
            missing.add(Confirmation.NO_RULE);
        }
        missing.removeAll(confirmed);
        return missing;
    }
}
