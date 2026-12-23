package org.jahia.community.sudo.config;

import org.junit.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Felix FileInstall resolves a placeholder ${...} of the file when it reads the file: an unknown
 * variable becomes an empty value. A value that still holds ${ is one that the module cannot use,
 * and it never gives more access.
 */
public class SudoSettingsPlaceholderTest {

    private static Map<String, Object> of(String... keysAndValues) {
        Map<String, Object> properties = new HashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            properties.put(keysAndValues[i], keysAndValues[i + 1]);
        }
        return properties;
    }

    private static List<String> issues(SudoSettings settings) {
        return settings.getIssues().stream().map(issue -> issue.getField() + " " + issue.getCode())
                .collect(Collectors.toList());
    }

    @Test
    public void aRuleWhoseTargetHoldsAPlaceholderIsSkippedAndNeverActsAsRoot() {
        SudoSettings settings = SudoSettings.fromProperties(of("rule.ops.users", "alice", "rule.ops.target", "${nothing}"));

        assertTrue("no rule: the target would become root after a restart", settings.getRules().isEmpty());
        assertEquals(List.of("rule.ops.target PLACEHOLDER"), issues(settings));
    }

    @Test
    public void anEntryOfAListThatHoldsAPlaceholderIsIgnored() {
        SudoSettings settings = SudoSettings.fromProperties(of("rule.ops.users", "alice, ${env:OPS}",
                "rule.ops.groups", "${x}", "rule.ops.target", "bob"));

        assertEquals(List.of("alice"), List.copyOf(settings.getRules().get(0).getUsers()));
        assertEquals(List.of("rule.ops.users PLACEHOLDER", "rule.ops.groups PLACEHOLDER"), issues(settings));
    }

    @Test
    public void aProofThatHoldsAPlaceholderIsNamedAsSuch() {
        SudoSettings settings = SudoSettings.fromProperties(of("rule.ops.users", "alice", "rule.ops.proofs", "${p}"));

        assertTrue(settings.getRules().isEmpty());
        assertEquals(List.of("rule.ops.proofs PLACEHOLDER", "rule.ops.proofs NO_PROOF"), issues(settings));
    }

    @Test
    public void eachOtherKeyThatHoldsAPlaceholderIsNamed() {
        for (String key : List.of("enabled", "elevation.durationSeconds", "rootLogin", "rootLogin.allowedIps",
                "rootLogin.clientIpHeader", "rootLogin.clientIpPosition", "rootLogin.trustContainerAddress",
                "notification.configChange")) {
            List<String> found = issues(SudoSettings.fromProperties(of(key, "${x}")));
            assertTrue(key + ": " + found, found.contains(key + " PLACEHOLDER"));
        }
    }

    @Test
    public void anEnabledKeyThatHoldsAPlaceholderDisablesTheModule() {
        assertEquals(false, SudoSettings.fromProperties(of("enabled", "${x}")).isEnabled());
    }

    @Test
    public void aDollarSignAloneIsNotAPlaceholder() {
        SudoSettings settings = SudoSettings.fromProperties(of("rule.ops.users", "a$b", "rule.ops.target", "svc$"));

        assertEquals(1, settings.getRules().size());
        assertTrue(issues(settings).isEmpty());
    }
}
