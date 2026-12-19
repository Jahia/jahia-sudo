package org.jahia.community.sudo.admin;

import org.jahia.community.sudo.config.IssueCode;
import org.jahia.community.sudo.config.SettingsIssue;
import org.jahia.community.sudo.config.SudoSettings;
import org.jahia.community.sudo.rootlogin.ClientAddressSource;
import org.jahia.community.sudo.rootlogin.RootLoginSettings;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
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
    private static final Pattern RULE_FIELD = RuleReader.RULE_KEY;
    private static final int ID_GROUP = RuleReader.ID_GROUP;
    private static final int ATTRIBUTE_GROUP = RuleReader.ATTRIBUTE_GROUP;

    /** The longest value that a save of the page writes, in characters. */
    static final int MAX_VALUE_LENGTH = 2000;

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
        return validate(form, current, Collections.emptySet(), confirmed);
    }

    /**
     * @param form            the values to save
     * @param current         the properties of the configuration now
     * @param placeholderKeys the keys that the file writes with a placeholder: the save may keep
     *                        them, not change them
     * @param confirmed       the risky changes that the request confirms
     * @return what the save must refuse, tell or ask
     */
    static Validation validate(SettingsForm form, Map<String, String> current, Set<String> placeholderKeys,
            Set<Confirmation> confirmed) {
        return validate(form, current, placeholderKeys, confirmed, Collections.emptySet());
    }

    /**
     * @param removeKeys the keys that the file holds with an empty value and that the person chose to
     *                   remove
     * @see #validate(SettingsForm, Map, Set, Set)
     */
    static Validation validate(SettingsForm form, Map<String, String> current, Set<String> placeholderKeys,
            Set<Confirmation> confirmed, Set<String> removeKeys) {
        List<FieldError> errors = new ArrayList<>();
        Map<String, Integer> indexById = checkRuleIds(form.getRules(), errors);
        Set<String> wrongIds = wrongIds(form.getRules(), indexById);
        Map<String, String> written = form.toProperties();
        checkLengths(written, indexById, errors);
        List<SettingsIssue> advisories = new ArrayList<>();
        SudoSettings read = SudoSettings.fromProperties(written);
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
        checkFilePlaceholders(written, current, placeholderKeys, indexById, errors);
        checkEmptyInFile(written, current, removeKeys, indexById, errors);
        return new Validation(onlyPlaceholderWhereFound(errors), advisories,
                missingConfirmations(form, read, current, confirmed));
    }

    /** A value that the page writes has a length that the mail and the audit can show whole. */
    private static void checkLengths(Map<String, String> written, Map<String, Integer> indexById,
            List<FieldError> errors) {
        written.forEach((key, value) -> {
            if (value.length() > MAX_VALUE_LENGTH) {
                errors.add(new FieldError(field(key, indexById), IssueCode.VALUE_TOO_LONG.name(),
                        "'" + key + "' holds " + value.length() + " characters; at most " + MAX_VALUE_LENGTH));
            }
        });
    }

    /**
     * A key that the file writes with a placeholder ${...} keeps it when the form keeps its value.
     * A change would replace the placeholder with a fixed value, silently: the save refuses it, and
     * the operator changes the file. Removing a whole rule is allowed: it gives less access.
     */
    private static void checkFilePlaceholders(Map<String, String> written, Map<String, String> current,
            Set<String> placeholderKeys, Map<String, Integer> indexById, List<FieldError> errors) {
        for (String key : new TreeSet<>(placeholderKeys)) {
            Matcher matcher = RULE_FIELD.matcher(key);
            boolean isRemovedRule = matcher.matches() && !indexById.containsKey(matcher.group(ID_GROUP));
            if (!isRemovedRule && !ConfigProperties.isSameValue(key, current.get(key), written.get(key))) {
                errors.add(new FieldError(field(key, indexById), IssueCode.FILE_PLACEHOLDER.name(),
                        "The file writes '" + key + "' with a placeholder ${...}: change it in the file "
                                + "karaf/etc/org.jahia.community.sudo.cfg, not here"));
            }
        }
    }

    /**
     * A key that the file holds with an empty value shows empty on the page, as a key that is not
     * there does. A save that leaves the field empty would remove the key, and give it its default,
     * which can give more access: an empty target would become root. The save refuses it, unless
     * the person removes the key on purpose or removes its rule.
     */
    private static void checkEmptyInFile(Map<String, String> written, Map<String, String> current,
            Set<String> removeKeys, Map<String, Integer> indexById, List<FieldError> errors) {
        for (String key : ConfigProperties.emptyKeys(current)) {
            Matcher matcher = RULE_FIELD.matcher(key);
            boolean isRemovedRule = matcher.matches() && !indexById.containsKey(matcher.group(ID_GROUP));
            if (!written.containsKey(key) && !isRemovedRule && !removeKeys.contains(key)) {
                errors.add(new FieldError(field(key, indexById), IssueCode.EMPTY_IN_FILE.name(),
                        "The file holds '" + key + "' with an empty value, which the module refuses: give a value,"
                                + " or remove the key on purpose"));
            }
        }
    }

    /** @return the field of the form for a key: rules.&lt;index&gt;.&lt;attribute&gt; for a rule of the form */
    private static String field(String key, Map<String, Integer> indexById) {
        Matcher matcher = RULE_FIELD.matcher(key);
        if (matcher.matches() && indexById.containsKey(matcher.group(ID_GROUP))) {
            return RULES_FIELD + indexById.get(matcher.group(ID_GROUP)) + "." + matcher.group(ATTRIBUTE_GROUP);
        }
        return key;
    }

    /**
     * A placeholder is the cause of the other errors of its field: the page names it alone. The same
     * error of the same field shows once: a rule with no user is named by the form and by the module.
     */
    private static List<FieldError> onlyPlaceholderWhereFound(List<FieldError> errors) {
        Set<String> withPlaceholder = new HashSet<>();
        errors.stream().filter(error -> IssueCode.PLACEHOLDER.name().equals(error.getCode()))
                .forEach(error -> withPlaceholder.add(error.getField()));
        List<FieldError> kept = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (FieldError error : errors) {
            if (!seen.add(error.getField() + " " + error.getCode())) {
                continue;
            }
            boolean isNoProof = IssueCode.NO_PROOF.name().equals(error.getCode());
            if (!withPlaceholder.contains(error.getField()) || isNoProof
                    || IssueCode.PLACEHOLDER.name().equals(error.getCode())
                    || IssueCode.VALUE_TOO_LONG.name().equals(error.getCode())) {
                kept.add(error);
            }
        }
        return kept;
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
     * deny yet, no rule when the module uses a rule now, and another address to compare with the
     * allowed addresses while root is denied outside them.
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
        if (changesTheComparedAddress(form, currentMode, current)) {
            missing.add(Confirmation.CLIENT_ADDRESS);
        }
        missing.removeAll(confirmed);
        return missing;
    }

    /**
     * While root is denied outside a list of addresses, the header of the address, its position and
     * the trust in the address of the container say which address the list is compared with. A
     * change of one of them can let every client match the list, for example when the list holds
     * the address of the proxy: it needs a confirmation. Allow, or deny with no address, compares
     * no address, so nothing is asked there.
     */
    private static boolean changesTheComparedAddress(SettingsForm form, String currentMode, Map<String, String> current) {
        boolean isDeniedWithAddresses = RootLoginSettings.MODE_DENY.equals(currentMode)
                && !RuleReader.split(current.get(RootLoginSettings.KEY_ALLOWED_IPS)).isEmpty();
        boolean staysDeniedWithAddresses = RootLoginSettings.MODE_DENY.equals(form.getRootLoginMode())
                && !form.getAllowedIps().isEmpty();
        if (!isDeniedWithAddresses || !staysDeniedWithAddresses) {
            return false;
        }
        return !header(current.get(ClientAddressSource.KEY_HEADER)).equals(header(form.getClientIpHeader()))
                || !position(current.get(ClientAddressSource.KEY_POSITION)).equals(position(form.getClientIpPosition()))
                || isTrue(current.get(ClientAddressSource.KEY_TRUST_CONTAINER)) != form.isTrustContainerAddress();
    }

    /** @return the name of a header as HTTP compares it: without case and spaces */
    private static String header(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    /** @return the place of the address, with the three ways to write the last one as one */
    private static String position(String value) {
        String position = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        return position.isEmpty() || "1".equals(position) ? "last" : position;
    }

    private static boolean isTrue(String value) {
        return value != null && "true".equalsIgnoreCase(value.trim());
    }
}
