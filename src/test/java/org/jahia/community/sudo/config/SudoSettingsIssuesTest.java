package org.jahia.community.sudo.config;

import org.junit.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Each warning of the configuration names its key and a code, so that the page of the
 * administration shows it next to its field. The message stays the one of the log.
 */
public class SudoSettingsIssuesTest {

    private static List<String> issues(Map<String, Object> properties) {
        return SudoSettings.fromProperties(properties).getIssues().stream()
                .map(issue -> issue.getField() + " " + issue.getCode()).collect(Collectors.toList());
    }

    private static Map<String, Object> of(String... keysAndValues) {
        Map<String, Object> properties = new HashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            properties.put(keysAndValues[i], keysAndValues[i + 1]);
        }
        return properties;
    }

    @Test
    public void namesTheKeyOfANumberOutOfRange() {
        assertEquals(List.of("elevation.durationSeconds OUT_OF_RANGE"), issues(of("elevation.durationSeconds", "5")));
        assertEquals(List.of("elevation.maxAttempts OUT_OF_RANGE"), issues(of("elevation.maxAttempts", "x")));
    }

    @Test
    public void namesTheKeyOfABooleanThatCannotBeRead() {
        assertEquals(List.of("enabled INVALID_BOOLEAN"), issues(of("enabled", "yes")));
        assertEquals(List.of("rootLogin.trustContainerAddress INVALID_BOOLEAN"),
                issues(of("rootLogin.trustContainerAddress", "maybe")));
    }

    @Test
    public void namesTheAttributeOfARule() {
        assertEquals(List.of("rule.a.users INVALID_USER"), issues(of("rule.a.users", "bob,bad|name")));
        assertEquals(List.of("rule.a.groups EVERYONE_GROUP"), issues(of("rule.a.users", "bob", "rule.a.groups", "users")));
        assertEquals(List.of("rule.a.target INVALID_TARGET"), issues(of("rule.a.users", "bob", "rule.a.target", "a b")));
        assertEquals(List.of("rule.a.proofs INVALID_PROOF", "rule.a.proofs NO_PROOF"),
                issues(of("rule.a.users", "bob", "rule.a.proofs", "PASS WORD")));
        assertEquals(List.of("rule.a.users NO_PRINCIPAL"), issues(of("rule.a.target", "root")));
        assertEquals(List.of("rule.a b.users INVALID_RULE_KEY"), issues(of("rule.a b.users", "bob")));
    }

    @Test
    public void theFileCannotGiveANameThatReordersOrHidesText() {
        SudoSettings settings = SudoSettings.fromProperties(of("rule.a.users", "alice, \u202E, mal\u200Blory",
                "rule.a.groups", "sudo\u2066ers", "rule.b.users", "bob", "rule.b.target", "svc\uFEFF"));

        assertEquals(List.of("rule.a.users INVALID_USER", "rule.a.users INVALID_USER", "rule.a.groups INVALID_GROUP",
                "rule.b.target INVALID_TARGET"), settings.getIssues().stream()
                .map(issue -> issue.getField() + " " + issue.getCode()).collect(Collectors.toList()));
        assertEquals(1, settings.getRules().size());
        assertEquals(java.util.Set.of("alice"), settings.getRules().get(0).getUsers());
    }

    @Test
    public void namesTheKeysOfTheRootLogin() {
        assertEquals(List.of("rootLogin INVALID_MODE"), issues(of("rootLogin", "never")));
        assertEquals(List.of("rootLogin DENY_IGNORED"), issues(of("rootLogin", "deny")));
        assertEquals(List.of("rootLogin.allowedIps INVALID_ADDRESS"), issues(of("rootLogin.allowedIps", "host.example")));
        assertEquals(List.of("rootLogin.allowedIps ADDRESS_TOO_WIDE"), issues(of("rootLogin.allowedIps", "0.0.0.0/0")));
        assertEquals(List.of("rootLogin.clientIpHeader INVALID_HEADER"), issues(of("rootLogin.clientIpHeader", "a b")));
        assertEquals(List.of("rootLogin.clientIpHeader UNREADABLE_HEADER"),
                issues(of("rootLogin.clientIpHeader", "Forwarded")));
        assertEquals(List.of("rootLogin.clientIpPosition POSITION_IGNORED"),
                issues(of("rootLogin.clientIpPosition", "last")));
        assertEquals(List.of("rootLogin.clientIpPosition INVALID_POSITION"),
                issues(of("rootLogin.clientIpHeader", "X-Real-IP", "rootLogin.clientIpPosition", "99")));
    }

    @Test
    public void onlyTheGuardOfTheRootLoginIsAdvisory() {
        for (IssueCode code : IssueCode.values()) {
            assertEquals(code.name(), code == IssueCode.DENY_IGNORED, code.isAdvisory());
        }
    }

    @Test
    public void keepsTheMessagesOfTheLog() {
        SudoSettings settings = SudoSettings.fromProperties(of("elevation.durationSeconds", "5"));

        assertEquals(1, settings.getWarnings().size());
        assertEquals(settings.getIssues().get(0).getMessage(), settings.getWarnings().get(0));
        assertTrue(settings.getWarnings().get(0).contains("from 30 to 3600"));
    }

    @Test
    public void notifiesOfAChangeByDefault() {
        assertTrue(SudoSettings.fromProperties(null).isNotifyOnConfigChange());
        assertTrue(SudoSettings.disabled().isNotifyOnConfigChange());
        assertFalse(SudoSettings.fromProperties(of("notification.configChange", "false")).isNotifyOnConfigChange());
    }

    @Test
    public void keepsTheNotificationsWhenTheirValueCannotBeRead() {
        SudoSettings settings = SudoSettings.fromProperties(of("notification.configChange", "off"));

        assertTrue(settings.isNotifyOnConfigChange());
        assertEquals(List.of("notification.configChange INVALID_BOOLEAN"),
                issues(of("notification.configChange", "off")));
    }

    @Test
    public void knowsTheKeysThatItReads() {
        assertTrue(SudoSettings.isKnownKey("enabled"));
        assertTrue(SudoSettings.isKnownKey("notification.configChange"));
        assertTrue(SudoSettings.isKnownKey("rootLogin.clientIpPosition"));
        assertTrue(SudoSettings.isKnownKey("rule.any.users"));
        assertFalse(SudoSettings.isKnownKey("e2e.update"));
        assertFalse(SudoSettings.isKnownKey("felix.fileinstall.filename"));
        assertFalse(SudoSettings.isKnownKey(null));
    }

    @Test
    public void checksTheIdentifierOfARule() {
        assertTrue(SudoSettings.isValidRuleId("admins_1-a"));
        assertFalse(SudoSettings.isValidRuleId("a b"));
        assertFalse(SudoSettings.isValidRuleId(""));
        assertFalse(SudoSettings.isValidRuleId("x".repeat(65)));
        assertEquals("rule.a.users", SudoSettings.ruleKey("a", SudoSettings.ATTR_USERS));
    }
}
