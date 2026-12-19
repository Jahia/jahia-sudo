package org.jahia.community.sudo.admin;

import org.jahia.community.sudo.config.IssueCode;
import org.junit.Test;

import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SettingsValidatorTest {

    private static final Map<String, String> CURRENT_WITH_A_ROOT_RULE = Map.of("rule.admins.users", "alice");
    private static final RuleForm ROOT_RULE = new RuleForm("admins", List.of("alice"), List.of(), "root", List.of("password"));

    private static SettingsForm.Builder valid() {
        return SettingsForm.builder().rules(List.of(ROOT_RULE));
    }

    private static Validation validate(UnaryOperator<SettingsForm.Builder> change) {
        return SettingsValidator.validate(change.apply(valid()).build(), CURRENT_WITH_A_ROOT_RULE, Collections.emptySet());
    }

    private static List<String> errors(UnaryOperator<SettingsForm.Builder> change) {
        return validate(change).getErrors().stream().map(FieldError::toString).collect(Collectors.toList());
    }

    private static UnaryOperator<SettingsForm.Builder> rule(RuleForm rule) {
        return builder -> builder.rules(List.of(rule));
    }

    @Test
    public void acceptsAValidForm() {
        Validation validation = validate(builder -> builder);

        assertFalse(validation.hasErrors());
        assertTrue(validation.getMissingConfirmations().isEmpty());
    }

    @Test
    public void refusesEachNumberOutsideOfItsRangeWithTheNameOfItsField() {
        assertEquals(List.of("elevation.durationSeconds OUT_OF_RANGE"), errors(b -> b.durationSeconds(29)));
        assertEquals(List.of("elevation.durationSeconds OUT_OF_RANGE"), errors(b -> b.durationSeconds(3601)));
        assertEquals(List.of("elevation.maxAttempts OUT_OF_RANGE"), errors(b -> b.maxAttempts(0)));
        assertEquals(List.of("elevation.attemptWindowSeconds OUT_OF_RANGE"), errors(b -> b.attemptWindowSeconds(59)));
        assertEquals(List.of("proof.factorMinAgeSeconds OUT_OF_RANGE"), errors(b -> b.factorMinAgeSeconds(-1)));
        assertTrue(errors(b -> b.durationSeconds(30).maxAttempts(10).attemptWindowSeconds(86400)
                .factorMinAgeSeconds(2592000)).isEmpty());
    }

    @Test
    public void refusesAWrongValueOfARuleOnTheFieldOfTheRule() {
        assertEquals(List.of("rules.0.users INVALID_USER"),
                errors(rule(new RuleForm("a", List.of("bob", "x|y"), List.of(), "root", List.of("password")))));
        assertEquals(List.of("rules.0.groups EVERYONE_GROUP"),
                errors(rule(new RuleForm("a", List.of("bob"), List.of("users"), "root", List.of("password")))));
        assertEquals(List.of("rules.0.groups INVALID_GROUP"),
                errors(rule(new RuleForm("a", List.of("bob"), List.of("admins:"), "root", List.of("password")))));
        assertEquals(List.of("rules.0.target INVALID_TARGET"),
                errors(rule(new RuleForm("a", List.of("bob"), List.of(), "a b", List.of("password")))));
        assertEquals(List.of("rules.0.proofs INVALID_PROOF", "rules.0.proofs NO_PROOF"),
                errors(rule(new RuleForm("a", List.of("bob"), List.of(), "root", List.of("pass word")))));
        assertEquals(List.of("rules.0.users NO_PRINCIPAL"),
                errors(rule(new RuleForm("a", List.of(), List.of(), "root", List.of("password")))));
    }

    @Test
    public void refusesAWrongOrDuplicateIdentifierOfARule() {
        assertEquals(List.of("rules.0.id INVALID_RULE_ID"),
                errors(rule(new RuleForm("a b", List.of("bob"), List.of(), "root", List.of("password")))));
        assertEquals(List.of("rules.0.id INVALID_RULE_ID"),
                errors(rule(new RuleForm("", List.of("bob"), List.of(), "root", List.of("password")))));
        assertEquals(List.of("rules.1.id DUPLICATE_RULE_ID"), errors(b -> b.rules(List.of(ROOT_RULE, ROOT_RULE))));
    }

    @Test
    public void namesTheRightRuleOfSeveral() {
        RuleForm wrong = new RuleForm("zeta", List.of("bad|user"), List.of(), "root", List.of("password"));

        assertEquals(List.of("rules.1.users INVALID_USER", "rules.1.users NO_PRINCIPAL"),
                errors(b -> b.rules(List.of(ROOT_RULE, wrong))));
    }

    @Test
    public void refusesTheValuesOfTheRootLoginThatTheModuleWouldIgnore() {
        assertEquals(List.of("rootLogin INVALID_MODE"), errors(b -> b.rootLoginMode("never")));
        assertEquals(List.of("rootLogin INVALID_MODE"), errors(b -> b.rootLoginMode("")));
        assertEquals(List.of("rootLogin.allowedIps INVALID_ADDRESS"), errors(b -> b.allowedIps(List.of("host.example"))));
        assertEquals(List.of("rootLogin.allowedIps ADDRESS_TOO_WIDE"), errors(b -> b.allowedIps(List.of("::/0"))));
        assertEquals(List.of("rootLogin.clientIpHeader INVALID_HEADER"), errors(b -> b.clientIpHeader("X Real")));
        assertEquals(List.of("rootLogin.clientIpHeader UNREADABLE_HEADER"), errors(b -> b.clientIpHeader("Forwarded")));
        assertEquals(List.of("rootLogin.clientIpPosition POSITION_IGNORED"), errors(b -> b.clientIpPosition("last")));
        assertEquals(List.of("rootLogin.clientIpPosition INVALID_POSITION"),
                errors(b -> b.clientIpHeader("X-Real-IP").clientIpPosition("21")));
        assertEquals(List.of("rootLogin.trustContainerAddress TRUST_IGNORED"),
                errors(b -> b.clientIpHeader("X-Real-IP").trustContainerAddress(true)));
    }

    @Test
    public void keepsDenyWithoutARuleForRootAsAWarningOnly() {
        RuleForm toAnotherAccount = new RuleForm("deploy", List.of("bob"), List.of(), "deployer", List.of("password"));

        Validation validation = SettingsValidator.validate(valid().rules(List.of(toAnotherAccount))
                .rootLoginMode("deny").build(), Map.of("rootLogin", "deny"), Collections.emptySet());

        assertFalse(validation.hasErrors());
        assertEquals(IssueCode.DENY_IGNORED, validation.getAdvisories().get(0).getCode());
    }

    @Test
    public void asksToConfirmDenyWhenTheSaveSetsIt() {
        assertEquals(Set.of(Confirmation.ROOT_LOGIN_DENY), validate(b -> b.rootLoginMode("deny")).getMissingConfirmations());
        assertEquals(Set.of(Confirmation.ROOT_LOGIN_DENY), validate(b -> b.rootLoginMode("DENY")).getMissingConfirmations());
    }

    @Test
    public void doesNotAskAgainWhenTheFileSaysDenyAlready() {
        Validation validation = SettingsValidator.validate(valid().rootLoginMode("deny").build(),
                Map.of("rule.admins.users", "alice", "rootLogin", "deny"), Collections.emptySet());

        assertTrue(validation.getMissingConfirmations().isEmpty());
    }

    @Test
    public void asksToConfirmASaveThatLeavesNoRule() {
        assertEquals(Set.of(Confirmation.NO_RULE), validate(b -> b.rules(List.of())).getMissingConfirmations());
    }

    @Test
    public void doesNotAskWhenNoRuleWorkedBefore() {
        Validation validation = SettingsValidator.validate(valid().rules(List.of()).build(),
                Map.of("rule.broken.users", "x|y"), Collections.emptySet());

        assertTrue(validation.getMissingConfirmations().isEmpty());
    }

    @Test
    public void aConfirmationOfTheRequestCountsForItsChangeOnly() {
        Validation both = SettingsValidator.validate(valid().rules(List.of()).rootLoginMode("deny").build(),
                CURRENT_WITH_A_ROOT_RULE, EnumSet.of(Confirmation.NO_RULE));

        assertEquals(Set.of(Confirmation.ROOT_LOGIN_DENY), both.getMissingConfirmations());
    }

    @Test
    public void refusesAPlaceholderInEachValueThatThePageWritesWithACodeOfItsOwn() {
        assertEquals(List.of("rules.0.users PLACEHOLDER"),
                errors(rule(new RuleForm("a", List.of("bob", "${env:OPS}"), List.of(), "root", List.of("password")))));
        assertEquals(List.of("rules.0.groups PLACEHOLDER"),
                errors(rule(new RuleForm("a", List.of("bob"), List.of("${g}"), "root", List.of("password")))));
        assertEquals(List.of("rules.0.target PLACEHOLDER"),
                errors(rule(new RuleForm("a", List.of("bob"), List.of(), "${nothing}", List.of("password")))));
        assertEquals(List.of("rules.0.proofs PLACEHOLDER", "rules.0.proofs NO_PROOF"),
                errors(rule(new RuleForm("a", List.of("bob"), List.of(), "root", List.of("${p}")))));
        assertEquals(List.of("rootLogin PLACEHOLDER"), errors(b -> b.rootLoginMode("${mode}")));
        assertEquals(List.of("rootLogin.allowedIps PLACEHOLDER"), errors(b -> b.allowedIps(List.of("${ips}"))));
        assertEquals(List.of("rootLogin.clientIpHeader PLACEHOLDER"), errors(b -> b.clientIpHeader("${h}")));
        assertEquals(List.of("rootLogin.clientIpPosition PLACEHOLDER"),
                errors(b -> b.clientIpHeader("X-Real-IP").clientIpPosition("${p}")));
    }

    @Test
    public void refusesAValueThatIsTooLong() {
        List<String> many = new java.util.ArrayList<>();
        for (int i = 0; i < 300; i++) {
            many.add("user" + i);
        }
        assertEquals(List.of("rules.0.users VALUE_TOO_LONG"),
                errors(rule(new RuleForm("a", many, List.of(), "root", List.of("password")))));
        assertTrue(errors(b -> b.clientIpHeader("X".repeat(SettingsValidator.MAX_VALUE_LENGTH + 1)))
                .contains("rootLogin.clientIpHeader VALUE_TOO_LONG"));
        List<String> justFits = new java.util.ArrayList<>();
        for (int i = 0; i < 7; i++) {
            justFits.add(i + "u".repeat(249));
        }
        justFits.add("v".repeat(SettingsValidator.MAX_VALUE_LENGTH - 7 * (250 + 2)));
        assertEquals(SettingsValidator.MAX_VALUE_LENGTH, String.join(", ", justFits).length());
        assertTrue(errors(rule(new RuleForm("a", justFits, List.of(), "root", List.of("password")))).isEmpty());
    }

    @Test
    public void keepsAKeyThatTheFileWritesWithAPlaceholderWhenItsValueDidNotChange() {
        Map<String, String> current = Map.of("rule.ops.users", "alice,bob", "rule.ops.target", "svc");
        RuleForm same = new RuleForm("ops", List.of("alice", "bob"), List.of(), "svc", List.of("password"));

        Validation validation = SettingsValidator.validate(valid().rules(List.of(same)).build(), current,
                Set.of("rule.ops.users"), Collections.emptySet());

        assertFalse(validation.getErrors().toString(), validation.hasErrors());
    }

    @Test
    public void refusesToReplaceAPlaceholderOfTheFile() {
        Map<String, String> current = Map.of("rule.ops.users", "alice,bob", "rule.ops.target", "svc",
                "rootLogin.allowedIps", "10.0.0.1");
        RuleForm changed = new RuleForm("ops", List.of("alice"), List.of(), "svc", List.of("password"));

        Validation validation = SettingsValidator.validate(valid().rules(List.of(changed))
                .allowedIps(List.of("10.0.0.2")).build(), current,
                Set.of("rule.ops.users", "rootLogin.allowedIps"), Collections.emptySet());

        assertEquals(List.of("rootLogin.allowedIps FILE_PLACEHOLDER", "rules.0.users FILE_PLACEHOLDER"),
                validation.getErrors().stream().map(FieldError::toString).collect(Collectors.toList()));
    }

    @Test
    public void letsTheFormRemoveARuleThatTheFileWritesWithAPlaceholder() {
        Map<String, String> current = Map.of("rule.admins.users", "alice", "rule.ops.users", "alice,bob");

        Validation validation = SettingsValidator.validate(valid().build(), current, Set.of("rule.ops.users"),
                Collections.emptySet());

        assertFalse(validation.getErrors().toString(), validation.hasErrors());
    }

    @Test
    public void theFormWritesNoEmptyValueSinceTheModuleRefusesAnEmptyValue() {
        Map<String, String> written = valid().allowedIps(List.of()).clientIpHeader("").clientIpPosition("").build()
                .toProperties();

        assertTrue(written.toString(), written.values().stream().noneMatch(value -> value.trim().isEmpty()));
        assertFalse(written.containsKey("rootLogin.allowedIps"));
        assertFalse(written.containsKey("rootLogin.clientIpHeader"));
        assertFalse(written.containsKey("rootLogin.clientIpPosition"));
        assertEquals("a rule writes its target, root included", "root", written.get("rule.admins.target"));
    }

    @Test
    public void refusesInvisibleAndReorderingCharactersInNamesAndTargets() {
        for (String character : List.of("\u202E", "\u2066", "\u200B", "\u200F", "\uFEFF", "\u0085", "\u2028",
                "\u2029", "\uDB40\uDC01")) {
            assertEquals(character, List.of("rules.0.users INVALID_USER"),
                    errors(rule(new RuleForm("a", List.of("alice", "mal" + character + "lory"), List.of(), "root",
                            List.of("password")))));
            assertEquals(character, List.of("rules.0.users INVALID_USER"),
                    errors(rule(new RuleForm("a", List.of("alice", character), List.of(), "root", List.of("password")))));
            assertEquals(character, List.of("rules.0.groups INVALID_GROUP"),
                    errors(rule(new RuleForm("a", List.of("alice"), List.of("sudo" + character + "ers"), "root",
                            List.of("password")))));
            assertEquals(character, List.of("rules.0.target INVALID_TARGET"),
                    errors(rule(new RuleForm("a", List.of("alice"), List.of(), "svc" + character, List.of("password")))));
        }
        assertTrue("letters of any script stay allowed",
                errors(rule(new RuleForm("a", List.of("\u00e9lodie", "\u5f20\u4f1f"), List.of("\u00e9quipe"),
                        "\u00e9lodie", List.of("password")))).isEmpty());
    }
}
