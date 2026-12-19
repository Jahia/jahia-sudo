package org.jahia.community.sudo.policy;

import org.jahia.services.usermanager.JahiaUser;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class SudoPolicyTest {

    private static final GroupMembership NO_GROUP = (user, group, site) -> false;

    private static JahiaUser user(String name, String realm, String path) {
        JahiaUser user = mock(JahiaUser.class);
        when(user.getUsername()).thenReturn(name);
        when(user.getRealm()).thenReturn(realm);
        when(user.getLocalPath()).thenReturn(path);
        return user;
    }

    private static Set<String> set(String... values) {
        return new HashSet<>(Arrays.asList(values));
    }

    private static PolicyRule rule(String id, Set<String> users, Set<String> groups, String target, Set<String> proofs) {
        return new PolicyRule(id, users, groups, target, proofs);
    }

    @Test
    public void matchesAGlobalUserByName() {
        List<PolicyRule> rules = Collections.singletonList(
                rule("r1", set("alice"), set(), "root", set("password")));

        Optional<PolicyRule> found = SudoPolicy.findRule(rules,
                user("alice", null, "/users/ab/cd/alice"), "root", "password", NO_GROUP);

        assertTrue(found.isPresent());
        assertEquals("r1", found.get().getId());
    }

    @Test
    public void doesNotMatchASiteUserThatSharesTheNameOfAGlobalUser() {
        List<PolicyRule> rules = Collections.singletonList(
                rule("r1", set("alice"), set(), "root", set("password")));

        Optional<PolicyRule> found = SudoPolicy.findRule(rules,
                user("alice", "acme", "/sites/acme/users/alice"), "root", "password", NO_GROUP);

        assertFalse(found.isPresent());
    }

    @Test
    public void matchesAnyUserByExactPath() {
        List<PolicyRule> rules = Collections.singletonList(
                rule("r1", set("/sites/acme/users/alice"), set(), "root", set("password")));

        assertTrue(SudoPolicy.findRule(rules, user("alice", "acme", "/sites/acme/users/alice"),
                "root", "password", NO_GROUP).isPresent());
        assertFalse(SudoPolicy.findRule(rules, user("alice", null, "/users/alice"),
                "root", "password", NO_GROUP).isPresent());
    }

    @Test
    public void matchesAMemberOfAGlobalGroup() {
        List<PolicyRule> rules = Collections.singletonList(
                rule("r1", set(), set("sudoers"), "root", set("password")));
        GroupMembership membership = (user, group, site) -> "sudoers".equals(group) && site == null;

        assertTrue(SudoPolicy.findRule(rules, user("bob", null, "/users/bob"),
                "root", "password", membership).isPresent());
    }

    @Test
    public void matchesAMemberOfASiteGroupWrittenAsGroupColonSite() {
        List<PolicyRule> rules = Collections.singletonList(
                rule("r1", set(), set("site-admins:acme"), "root", set("password")));
        GroupMembership membership = (user, group, site) -> "site-admins".equals(group) && "acme".equals(site);

        assertTrue(SudoPolicy.findRule(rules, user("bob", null, "/users/bob"),
                "root", "password", membership).isPresent());
    }

    @Test
    public void refusesWhenTheRequestedTargetIsNotTheTargetOfTheRule() {
        List<PolicyRule> rules = Collections.singletonList(
                rule("r1", set("alice"), set(), "deployer", set("password")));

        assertFalse(SudoPolicy.findRule(rules, user("alice", null, "/users/alice"),
                "root", "password", NO_GROUP).isPresent());
        assertTrue(SudoPolicy.findRule(rules, user("alice", null, "/users/alice"),
                "deployer", "password", NO_GROUP).isPresent());
    }

    @Test
    public void refusesWhenTheRuleDoesNotAcceptTheProof() {
        List<PolicyRule> rules = Collections.singletonList(
                rule("r1", set("alice"), set(), "root", set("totp")));

        assertFalse(SudoPolicy.findRule(rules, user("alice", null, "/users/alice"),
                "root", "password", NO_GROUP).isPresent());
    }

    @Test
    public void returnsTheFirstRuleThatMatches() {
        List<PolicyRule> rules = Arrays.asList(
                rule("a", set("carol"), set(), "root", set("password")),
                rule("b", set("alice"), set(), "root", set("password")),
                rule("c", set("alice"), set(), "root", set("password")));

        assertEquals("b", SudoPolicy.findRule(rules, user("alice", null, "/users/alice"),
                "root", "password", NO_GROUP).get().getId());
    }

    @Test
    public void refusesEverythingWhenArgumentsAreMissing() {
        List<PolicyRule> rules = Collections.singletonList(
                rule("r1", set("alice"), set(), "root", set("password")));
        JahiaUser alice = user("alice", null, "/users/alice");

        assertFalse(SudoPolicy.findRule(rules, null, "root", "password", NO_GROUP).isPresent());
        assertFalse(SudoPolicy.findRule(rules, alice, null, "password", NO_GROUP).isPresent());
        assertFalse(SudoPolicy.findRule(rules, alice, "root", null, NO_GROUP).isPresent());
        assertFalse(SudoPolicy.findRule(null, alice, "root", "password", NO_GROUP).isPresent());
    }

    @Test
    public void aMembershipLookupThatFailsCountsAsNotAMember() {
        List<PolicyRule> rules = Collections.singletonList(
                rule("r1", set(), set("sudoers"), "root", set("password")));
        GroupMembership failing = (user, group, site) -> {
            throw new IllegalStateException("group service down");
        };

        assertFalse(SudoPolicy.findRule(rules, user("bob", null, "/users/bob"),
                "root", "password", failing).isPresent());
    }

    @Test
    public void tellsWhetherAnyRuleGrantsATarget() {
        List<PolicyRule> rules = Collections.singletonList(
                rule("r1", set("alice"), set(), "root", set("password")));

        assertTrue(SudoPolicy.grantsTarget(rules, "root"));
        assertFalse(SudoPolicy.grantsTarget(rules, "deployer"));
        assertFalse(SudoPolicy.grantsTarget(null, "root"));
    }

    @Test
    public void aUserWithNoPathMatchesNoBareNameAndNoPathEntry() {
        List<PolicyRule> rules = List.of(rule("r1", set("alice", "/users/alice"), set(), "root", set("password")));
        JahiaUser noPath = user("alice", null, null);

        assertFalse(SudoPolicy.findRule(rules, noPath, "root", "password", NO_GROUP).isPresent());
        assertFalse(SudoPolicy.matchesUser(rules.get(0), noPath, NO_GROUP));
        assertTrue(SudoPolicy.grantsFor(rules, noPath, NO_GROUP).isEmpty());
    }

    @Test
    public void aUserWithNoPathCanStillMatchThroughAGroup() {
        List<PolicyRule> rules = List.of(rule("r1", set(), set("sudoers"), "root", set("password")));
        GroupMembership membership = (user, group, site) -> "sudoers".equals(group);

        assertTrue(SudoPolicy.findRule(rules, user("alice", null, null), "root", "password", membership).isPresent());
    }
}
