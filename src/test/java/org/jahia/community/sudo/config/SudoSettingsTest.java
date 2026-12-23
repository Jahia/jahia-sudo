package org.jahia.community.sudo.config;

import org.jahia.community.sudo.policy.PolicyRule;
import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SudoSettingsTest {

    @Test
    public void usesSafeDefaultsWhenNoPropertyIsGiven() {
        SudoSettings settings = SudoSettings.fromProperties(null);

        assertTrue(settings.isEnabled());
        assertEquals(900, settings.getDurationSeconds());
        assertEquals(3, settings.getMaxAttempts());
        assertEquals(600, settings.getAttemptWindowSeconds());
        assertTrue("no rule means nobody can elevate", settings.getRules().isEmpty());
        assertTrue(settings.getWarnings().isEmpty());
    }

    @Test
    public void disabledSettingsAllowNothing() {
        SudoSettings settings = SudoSettings.disabled();

        assertFalse(settings.isEnabled());
        assertTrue(settings.getRules().isEmpty());
    }

    @Test
    public void readsTheGeneralSettings() {
        Map<String, Object> properties = new HashMap<>();
        properties.put("enabled", "false");
        properties.put("elevation.durationSeconds", "300");
        properties.put("elevation.maxAttempts", "5");
        properties.put("elevation.attemptWindowSeconds", "120");

        SudoSettings settings = SudoSettings.fromProperties(properties);

        assertFalse(settings.isEnabled());
        assertEquals(300, settings.getDurationSeconds());
        assertEquals(5, settings.getMaxAttempts());
        assertEquals(120, settings.getAttemptWindowSeconds());
    }

    @Test
    public void takesTheStrictestValueAndWarnsWhenANumberIsOutOfRange() {
        Map<String, Object> properties = new HashMap<>();
        properties.put("elevation.durationSeconds", "999999");
        properties.put("elevation.maxAttempts", "0");
        properties.put("elevation.attemptWindowSeconds", "abc");

        SudoSettings settings = SudoSettings.fromProperties(properties);

        assertEquals(30, settings.getDurationSeconds());
        assertEquals(1, settings.getMaxAttempts());
        assertEquals(86400, settings.getAttemptWindowSeconds());
        assertEquals(3, settings.getWarnings().size());
    }

    @Test
    public void readsARuleWithUsersGroupsTargetAndProofs() {
        Map<String, Object> properties = new HashMap<>();
        properties.put("rule.admins.users", "alice, /sites/acme/users/bob");
        properties.put("rule.admins.groups", "sudoers,site-admins:acme");
        properties.put("rule.admins.target", "root");
        properties.put("rule.admins.proofs", "Password, totp");

        SudoSettings settings = SudoSettings.fromProperties(properties);

        assertEquals(1, settings.getRules().size());
        PolicyRule rule = settings.getRules().get(0);
        assertEquals("admins", rule.getId());
        assertTrue(rule.getUsers().contains("alice"));
        assertTrue(rule.getUsers().contains("/sites/acme/users/bob"));
        assertTrue(rule.getGroups().contains("sudoers"));
        assertTrue(rule.getGroups().contains("site-admins:acme"));
        assertEquals("root", rule.getTarget());
        assertTrue(rule.getProofs().contains("password"));
        assertTrue(rule.getProofs().contains("totp"));
        assertTrue(settings.getWarnings().isEmpty());
    }

    @Test
    public void aRuleDefaultsToTheRootTargetAndThePasswordProof() {
        Map<String, Object> properties = new HashMap<>();
        properties.put("rule.ops.groups", "sudoers");

        PolicyRule rule = SudoSettings.fromProperties(properties).getRules().get(0);

        assertEquals("root", rule.getTarget());
        assertEquals(1, rule.getProofs().size());
        assertTrue(rule.getProofs().contains("password"));
    }

    @Test
    public void skipsARuleThatNamesNoUserAndNoGroup() {
        Map<String, Object> properties = new HashMap<>();
        properties.put("rule.empty.target", "root");

        SudoSettings settings = SudoSettings.fromProperties(properties);

        assertTrue(settings.getRules().isEmpty());
        assertEquals(1, settings.getWarnings().size());
    }

    @Test
    public void ignoresRuleKeysWithAnInvalidIdOrAnUnknownAttribute() {
        Map<String, Object> properties = new HashMap<>();
        properties.put("rule.bad id.users", "alice");
        properties.put("rule.ok.users", "alice");
        properties.put("rule.ok.colour", "blue");
        properties.put("rule.", "x");

        SudoSettings settings = SudoSettings.fromProperties(properties);

        assertEquals(1, settings.getRules().size());
        assertEquals("ok", settings.getRules().get(0).getId());
        assertEquals(3, settings.getWarnings().size());
    }

    @Test
    public void ordersRulesByIdSoThatEvaluationIsDeterministic() {
        Map<String, Object> properties = new HashMap<>();
        properties.put("rule.zeta.users", "alice");
        properties.put("rule.alpha.users", "bob");

        SudoSettings settings = SudoSettings.fromProperties(properties);

        assertEquals("alpha", settings.getRules().get(0).getId());
        assertEquals("zeta", settings.getRules().get(1).getId());
    }

    @Test
    public void aValueOfEnabledThatIsNotABooleanDisablesTheModule() {
        // A typing error must not leave the feature on when the operator meant to switch it off.
        Map<String, Object> properties = new HashMap<>();
        properties.put("enabled", "flase");

        SudoSettings settings = SudoSettings.fromProperties(properties);

        assertFalse(settings.isEnabled());
        assertEquals(1, settings.getWarnings().size());
    }

    @Test
    public void ignoresTheGroupsThatHoldEveryUser() {
        Map<String, Object> properties = new HashMap<>();
        properties.put("rule.open.groups", "users, guest, site-users:acme, sudoers");
        properties.put("rule.wide.groups", "users");

        SudoSettings settings = SudoSettings.fromProperties(properties);

        assertEquals(1, settings.getRules().size());
        assertEquals("open", settings.getRules().get(0).getId());
        assertEquals(1, settings.getRules().get(0).getGroups().size());
        assertTrue(settings.getRules().get(0).getGroups().contains("sudoers"));
        assertEquals("three ignored groups, one ignored group and one skipped rule", 5, settings.getWarnings().size());
    }

    @Test
    public void skipsARuleWhoseTargetOrProofsAreNotValid() {
        Map<String, Object> properties = new HashMap<>();
        properties.put("rule.a.users", "alice");
        properties.put("rule.a.target", "/users/root");
        properties.put("rule.b.users", "alice");
        properties.put("rule.b.proofs", "pass word");
        properties.put("rule.c.users", "alice");
        properties.put("rule.c.groups", ":acme, team:");

        SudoSettings settings = SudoSettings.fromProperties(properties);

        assertEquals("only rule c is left, through its user", 1, settings.getRules().size());
        assertEquals("c", settings.getRules().get(0).getId());
        assertTrue(settings.getRules().get(0).getGroups().isEmpty());
    }

    @Test
    public void dropsAnEntryThatHoldsTheRecordSeparatorOrAControlCharacter() {
        Map<String, Object> properties = new HashMap<>();
        properties.put("rule.a.users", "al|ice, bo\u0007b, carol");

        SudoSettings settings = SudoSettings.fromProperties(properties);

        assertEquals(1, settings.getRules().get(0).getUsers().size());
        assertTrue(settings.getRules().get(0).getUsers().contains("carol"));
        assertEquals(2, settings.getWarnings().size());
    }

    @Test
    public void readsValuesThatAreNotStrings() {
        Map<String, Object> properties = new HashMap<>();
        properties.put("enabled", Boolean.TRUE);
        properties.put("elevation.durationSeconds", 120);
        properties.put("elevation.maxAttempts", null);

        SudoSettings settings = SudoSettings.fromProperties(properties);

        assertTrue(settings.isEnabled());
        assertEquals(120, settings.getDurationSeconds());
        // A key with no value is an empty value: the strictest number, as for any value that cannot be read.
        assertEquals(1, settings.getMaxAttempts());
    }

    // ------------------------------------------------------------ direct root login

    @Test
    public void anAuthenticatorMustBeADayOldByDefault() {
        assertEquals(86400, SudoSettings.fromProperties(null).getFactorMinAgeSeconds());
        assertEquals(86400, SudoSettings.disabled().getFactorMinAgeSeconds());
    }

    @Test
    public void readsTheMinimumAgeOfAnAuthenticator() {
        Map<String, Object> properties = new HashMap<>();
        properties.put("proof.factorMinAgeSeconds", "0");
        assertEquals(0, SudoSettings.fromProperties(properties).getFactorMinAgeSeconds());

        properties.put("proof.factorMinAgeSeconds", "2592000");
        SudoSettings settings = SudoSettings.fromProperties(properties);
        assertEquals(2592000, settings.getFactorMinAgeSeconds());
        assertTrue(settings.getWarnings().isEmpty());
    }

    @Test
    public void takesTheLongestAgeAndWarnsWhenTheMinimumAgeCannotBeRead() {
        for (String wrong : new String[] {"-1", "2592001", "a day"}) {
            Map<String, Object> properties = new HashMap<>();
            properties.put("proof.factorMinAgeSeconds", wrong);

            SudoSettings settings = SudoSettings.fromProperties(properties);

            assertEquals(wrong, 2592000, settings.getFactorMinAgeSeconds());
            assertEquals(wrong, 1, settings.getWarnings().size());
            assertTrue(wrong, settings.getWarnings().get(0).contains("proof.factorMinAgeSeconds"));
        }
    }

    @Test
    public void rootMayLogInDirectlyUnlessTheOperatorDeniesIt() {
        SudoSettings settings = SudoSettings.fromProperties(null);

        assertFalse(settings.getRootLogin().isDenied());
        assertTrue(settings.getRootLogin().getAllowedIps().isEmpty());
        assertEquals("", settings.getRootLogin().getClientAddressSource().getHeader());
        assertFalse(settings.getRootLogin().getClientAddressSource().isTrustContainerAddress());
    }

    @Test
    public void deniesDirectRootLoginWhenARuleStillLeadsToRoot() {
        Map<String, Object> properties = new HashMap<>();
        properties.put("rootLogin", " Deny ");
        properties.put("rootLogin.allowedIps", "127.0.0.1, 10.0.0.0/8");
        properties.put("rootLogin.clientIpHeader", " X-Forwarded-For ");
        properties.put("rootLogin.clientIpPosition", "first");
        properties.put("rootLogin.trustContainerAddress", "true");
        properties.put("rule.admins.groups", "sudoers");

        SudoSettings settings = SudoSettings.fromProperties(properties);

        assertTrue(settings.getRootLogin().isDenied());
        assertEquals(2, settings.getRootLogin().getAllowedIps().getEntries().size());
        assertEquals("X-Forwarded-For", settings.getRootLogin().getClientAddressSource().getHeader());
        assertEquals("the first address of the header X-Forwarded-For",
                settings.getRootLogin().getClientAddressSource().describe());
        assertTrue(settings.getRootLogin().getClientAddressSource().isTrustContainerAddress());
        assertTrue(settings.getWarnings().isEmpty());
    }

    @Test
    public void refusesToCloseTheDoorWhenNoRuleLeadsToRoot() {
        // Otherwise one line of configuration would leave root unreachable over HTTP.
        Map<String, Object> properties = new HashMap<>();
        properties.put("rootLogin", "deny");
        properties.put("rule.deploy.users", "alice");
        properties.put("rule.deploy.target", "deployer");

        SudoSettings settings = SudoSettings.fromProperties(properties);

        assertFalse(settings.getRootLogin().isDenied());
        assertEquals(1, settings.getWarnings().size());
    }

    @Test
    public void refusesToCloseTheDoorWhenTheModuleIsDisabled() {
        Map<String, Object> properties = new HashMap<>();
        properties.put("enabled", "false");
        properties.put("rootLogin", "deny");
        properties.put("rule.admins.groups", "sudoers");

        SudoSettings settings = SudoSettings.fromProperties(properties);

        assertFalse(settings.getRootLogin().isDenied());
        assertEquals(1, settings.getWarnings().size());
    }

    @Test
    public void aValueOfRootLoginThatIsNotKnownLeavesTheDoorOpen() {
        // Root must never be blocked by a typing error.
        Map<String, Object> properties = new HashMap<>();
        properties.put("rootLogin", "dney");
        properties.put("rootLogin.trustContainerAddress", "yes");
        properties.put("rule.admins.groups", "sudoers");

        SudoSettings settings = SudoSettings.fromProperties(properties);

        assertFalse(settings.getRootLogin().isDenied());
        assertFalse(settings.getRootLogin().getClientAddressSource().isTrustContainerAddress());
        assertEquals(2, settings.getWarnings().size());
    }

    @Test
    public void reportsInvalidAllowedAddresses() {
        Map<String, Object> properties = new HashMap<>();
        properties.put("rootLogin", "deny");
        properties.put("rootLogin.allowedIps", "127.0.0.1, localhost");
        properties.put("rule.admins.groups", "sudoers");

        SudoSettings settings = SudoSettings.fromProperties(properties);

        assertEquals(1, settings.getRootLogin().getAllowedIps().getEntries().size());
        assertEquals(1, settings.getWarnings().size());
    }

    @Test(expected = UnsupportedOperationException.class)
    public void theRuleListCannotBeModified() {
        SudoSettings.fromProperties(null).getRules().add(null);
    }
}
