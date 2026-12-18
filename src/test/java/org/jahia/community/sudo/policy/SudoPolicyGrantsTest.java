package org.jahia.community.sudo.policy;

import org.jahia.services.usermanager.JahiaUser;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * What a user may ask for: the targets and the types of proof of every rule that names the user.
 */
public class SudoPolicyGrantsTest {

    private static final GroupMembership NO_GROUP = (user, group, site) -> false;
    private static final JahiaUser ALICE = user("alice", "/users/ab/alice");

    private static JahiaUser user(String name, String path) {
        JahiaUser user = mock(JahiaUser.class);
        when(user.getUsername()).thenReturn(name);
        when(user.getLocalPath()).thenReturn(path);
        return user;
    }

    private static Set<String> set(String... values) {
        return new LinkedHashSet<>(Arrays.asList(values));
    }

    private static PolicyRule rule(String id, Set<String> users, Set<String> groups, String target, Set<String> proofs) {
        return new PolicyRule(id, users, groups, target, proofs);
    }

    @Test
    public void givesTheTargetAndTheProofsOfARuleThatNamesTheUser() {
        List<PolicyRule> rules = List.of(rule("admins", set("alice"), set(), "root", set("password")));

        Map<String, Set<String>> grants = SudoPolicy.grantsFor(rules, ALICE, NO_GROUP);

        assertEquals(Map.of("root", Set.of("password")), grants);
    }

    @Test
    public void joinsTheProofsOfTwoRulesThatGiveTheSameTarget() {
        List<PolicyRule> rules = List.of(
                rule("a", set("alice"), set(), "root", set("password")),
                rule("b", set("alice"), set(), "root", set("totp", "password")));

        Map<String, Set<String>> grants = SudoPolicy.grantsFor(rules, ALICE, NO_GROUP);

        assertEquals(List.of("password", "totp"), List.copyOf(grants.get("root")));
    }

    @Test
    public void keepsTheOrderOfTheRules() {
        List<PolicyRule> rules = List.of(
                rule("a", set("alice"), set(), "root", set("password")),
                rule("b", set("alice"), set(), "deployer", set("totp")));

        Map<String, Set<String>> grants = SudoPolicy.grantsFor(rules, ALICE, NO_GROUP);

        assertEquals(List.of("root", "deployer"), List.copyOf(grants.keySet()));
    }

    @Test
    public void leavesOutTheRulesThatDoNotNameTheUser() {
        List<PolicyRule> rules = List.of(
                rule("mine", set("alice"), set(), "root", set("password")),
                rule("other", set("bob"), set("deployers"), "deployer", set("totp")));

        Map<String, Set<String>> grants = SudoPolicy.grantsFor(rules, ALICE, NO_GROUP);

        assertEquals(Set.of("root"), grants.keySet());
    }

    @Test
    public void namesTheUserThroughAGroup() {
        GroupMembership sudoers = (user, group, site) -> "sudoers".equals(group) && site == null;
        List<PolicyRule> rules = List.of(rule("g", set(), set("sudoers"), "root", set("password")));

        assertEquals(Set.of("root"), SudoPolicy.grantsFor(rules, ALICE, sudoers).keySet());
    }

    @Test
    public void givesNothingToAUserThatNoRuleNames() {
        List<PolicyRule> rules = List.of(rule("other", set("bob"), set(), "root", set("password")));

        assertTrue(SudoPolicy.grantsFor(rules, ALICE, NO_GROUP).isEmpty());
    }

    @Test
    public void givesNothingWhenAnInputIsMissing() {
        List<PolicyRule> rules = List.of(rule("admins", set("alice"), set(), "root", set("password")));

        assertTrue(SudoPolicy.grantsFor(null, ALICE, NO_GROUP).isEmpty());
        assertTrue(SudoPolicy.grantsFor(rules, null, NO_GROUP).isEmpty());
        assertTrue(SudoPolicy.grantsFor(Collections.emptyList(), ALICE, NO_GROUP).isEmpty());
    }

    @Test(expected = UnsupportedOperationException.class)
    public void theAnswerCannotBeChanged() {
        List<PolicyRule> rules = List.of(rule("admins", set("alice"), set(), "root", set("password")));

        SudoPolicy.grantsFor(rules, ALICE, NO_GROUP).get("root").add("totp");
    }

    @Test
    public void everyPairThatItGivesIsAPairThatTheElevationAccepts() {
        // One source of truth: the dialog offers only what findRule, which elevate uses, accepts.
        List<PolicyRule> rules = List.of(
                rule("a", set("alice"), set(), "root", set("password")),
                rule("b", set("bob"), set(), "root", set("totp")),
                rule("c", set("alice"), set(), "deployer", set("totp", "password")));

        SudoPolicy.grantsFor(rules, ALICE, NO_GROUP).forEach((target, proofs) -> proofs.forEach(proof ->
                assertTrue(target + "/" + proof,
                        SudoPolicy.findRule(rules, ALICE, target, proof, NO_GROUP).isPresent())));
        assertEquals(Set.of("password"), SudoPolicy.grantsFor(rules, ALICE, NO_GROUP).get("root"));
    }
}
