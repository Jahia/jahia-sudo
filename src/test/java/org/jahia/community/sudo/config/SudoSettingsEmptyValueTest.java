package org.jahia.community.sudo.config;

import org.jahia.community.sudo.SudoConstants;
import org.jahia.community.sudo.policy.PolicyRule;
import org.junit.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * A key that is in the configuration with an empty value is a value that the module cannot use:
 * Felix FileInstall writes an empty value for a placeholder whose variable is not set. Only a key
 * that is not there takes its default. An empty value never gives more access.
 */
public class SudoSettingsEmptyValueTest {

    private static final String NO_ADDRESS = "no address, until the configuration is fixed";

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
    public void anEmptyTargetSkipsTheRuleInsteadOfMeaningRoot() {
        SudoSettings settings = SudoSettings.fromProperties(of("rule.ops.users", "alice", "rule.ops.target", ""));

        assertTrue("no rule leads to root", settings.getRules().isEmpty());
        assertEquals(List.of("rule.ops.target INVALID_TARGET"), issues(settings));
    }

    @Test
    public void aBlankTargetIsAnEmptyTarget() {
        SudoSettings settings = SudoSettings.fromProperties(of("rule.ops.users", "alice", "rule.ops.target", "   "));

        assertTrue(settings.getRules().isEmpty());
        assertEquals(List.of("rule.ops.target INVALID_TARGET"), issues(settings));
    }

    @Test
    public void aMissingTargetIsStillRoot() {
        List<PolicyRule> rules = SudoSettings.fromProperties(of("rule.ops.users", "alice")).getRules();

        assertEquals(1, rules.size());
        assertEquals(SudoConstants.ROOT_TARGET, rules.get(0).getTarget());
    }

    @Test
    public void emptyProofsSkipTheRuleInsteadOfMeaningThePassword() {
        SudoSettings settings = SudoSettings.fromProperties(
                of("rule.ops.users", "alice", "rule.ops.target", "svc", "rule.ops.proofs", ""));

        assertTrue(settings.getRules().isEmpty());
        assertEquals(List.of("rule.ops.proofs INVALID_PROOF", "rule.ops.proofs NO_PROOF"), issues(settings));
    }

    @Test
    public void anEmptyListOfUsersOrGroupsAddsNobodyAndSaysSo() {
        SudoSettings settings = SudoSettings.fromProperties(
                of("rule.ops.users", "", "rule.ops.groups", "sudoers", "rule.ops.target", "svc"));

        assertEquals(1, settings.getRules().size());
        assertTrue(settings.getRules().get(0).getUsers().isEmpty());
        assertEquals(List.of("rule.ops.users INVALID_USER"), issues(settings));
        assertEquals(List.of("rule.ops.users INVALID_USER", "rule.ops.groups INVALID_GROUP", "rule.ops.users NO_PRINCIPAL"),
                issues(SudoSettings.fromProperties(of("rule.ops.users", "", "rule.ops.groups", " "))));
    }

    @Test
    public void anEmptyModeOfTheRootLoginIsAModeThatCannotBeRead() {
        SudoSettings settings = SudoSettings.fromProperties(of("rule.ops.users", "alice", "rootLogin", ""));

        assertFalse("a mode that cannot be read never locks root out", settings.getRootLogin().isDenied());
        assertEquals(List.of("rootLogin INVALID_MODE"), issues(settings));
    }

    @Test
    public void anEmptyListOfAllowedAddressesAllowsNoAddressAndSaysSo() {
        SudoSettings settings = SudoSettings.fromProperties(
                of("rule.ops.users", "alice", "rootLogin", "deny", "rootLogin.allowedIps", ""));

        assertTrue(settings.getRootLogin().isDenied());
        assertTrue(settings.getRootLogin().getAllowedIps().isEmpty());
        assertEquals(List.of("rootLogin.allowedIps INVALID_ADDRESS"), issues(settings));
    }

    @Test
    public void anEmptyHeaderOfTheAddressMakesNoAddressKnown() {
        SudoSettings settings = SudoSettings.fromProperties(of("rule.ops.users", "alice", "rootLogin", "deny",
                "rootLogin.allowedIps", "10.0.0.1", "rootLogin.clientIpHeader", ""));

        assertEquals("no address is known, so no address is allowed", NO_ADDRESS,
                settings.getRootLogin().getClientAddressSource().describe());
        assertEquals(List.of("rootLogin.clientIpHeader INVALID_HEADER"), issues(settings));
    }

    @Test
    public void anEmptyPositionInTheHeaderMakesNoAddressKnown() {
        SudoSettings settings = SudoSettings.fromProperties(of("rootLogin.clientIpHeader", "X-Real-IP",
                "rootLogin.clientIpPosition", ""));

        assertEquals(NO_ADDRESS, settings.getRootLogin().getClientAddressSource().describe());
        assertEquals(List.of("rootLogin.clientIpPosition INVALID_POSITION"), issues(settings));
        assertEquals(List.of("rootLogin.clientIpPosition POSITION_IGNORED"),
                issues(SudoSettings.fromProperties(of("rootLogin.clientIpPosition", ""))));
    }

    @Test
    public void anEmptyBooleanIsABooleanThatCannotBeRead() {
        SudoSettings disabled = SudoSettings.fromProperties(of("enabled", ""));
        assertFalse("the module is disabled until it is fixed", disabled.isEnabled());
        assertEquals(List.of("enabled INVALID_BOOLEAN"), issues(disabled));

        SudoSettings notify = SudoSettings.fromProperties(of("notification.configChange", ""));
        assertTrue("one mail too many is the safe side", notify.isNotifyOnConfigChange());
        assertEquals(List.of("notification.configChange INVALID_BOOLEAN"), issues(notify));

        assertEquals(List.of("rootLogin.trustContainerAddress INVALID_BOOLEAN"),
                issues(SudoSettings.fromProperties(of("rootLogin.trustContainerAddress", ""))));
    }

    @Test
    public void anEmptyNumberIsANumberThatCannotBeRead() {
        SudoSettings settings = SudoSettings.fromProperties(of("elevation.durationSeconds", ""));

        assertEquals(SudoSettings.DEFAULT_DURATION_SECONDS, settings.getDurationSeconds());
        assertEquals(List.of("elevation.durationSeconds OUT_OF_RANGE"), issues(settings));
    }

    @Test
    public void aKeyThatIsNotThereTakesItsDefaultWithoutAWarning() {
        assertTrue(SudoSettings.fromProperties(of("rule.ops.users", "alice")).getIssues().isEmpty());
    }
}
