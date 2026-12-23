package org.jahia.community.sudo.policy;

import org.jahia.services.usermanager.JahiaUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Evaluates the rules. Anything that is missing or that fails means "no".
 */
public final class SudoPolicy {

    private static final Logger LOGGER = LoggerFactory.getLogger(SudoPolicy.class);
    private static final String GLOBAL_USERS_ROOT = "/users/";
    private static final char SITE_SEPARATOR = ':';

    private SudoPolicy() {
        // static helpers only
    }

    /**
     * Finds the first rule that lets a user become a target with a given type of proof.
     *
     * @return the rule, or empty if no rule allows it
     */
    public static Optional<PolicyRule> findRule(List<PolicyRule> rules, JahiaUser user, String target, String proof,
            GroupMembership membership) {
        if (rules == null || user == null || target == null || proof == null) {
            return Optional.empty();
        }
        for (PolicyRule rule : rules) {
            if (target.equals(rule.getTarget()) && rule.getProofs().contains(proof)
                    && matchesUser(rule, user, membership)) {
                return Optional.of(rule);
            }
        }
        return Optional.empty();
    }

    /**
     * Gives what a user may ask for: the target and the types of proof of each rule that names
     * the user. Each pair that it gives is a pair that {@link #findRule} accepts for this user.
     *
     * @return the types of proof by target, in the order of the rules; empty if no rule names the
     *         user; cannot be modified
     */
    public static Map<String, Set<String>> grantsFor(List<PolicyRule> rules, JahiaUser user,
            GroupMembership membership) {
        if (rules == null || user == null) {
            return Collections.emptyMap();
        }
        Map<String, Set<String>> grants = new LinkedHashMap<>();
        for (PolicyRule rule : rules) {
            if (rule.getTarget() != null && matchesUser(rule, user, membership)) {
                grants.computeIfAbsent(rule.getTarget(), target -> new LinkedHashSet<>()).addAll(rule.getProofs());
            }
        }
        Map<String, Set<String>> frozen = new LinkedHashMap<>();
        grants.forEach((target, proofs) -> frozen.put(target, Collections.unmodifiableSet(proofs)));
        return Collections.unmodifiableMap(frozen);
    }

    /**
     * Tells whether a rule names a user, directly or through one of its groups.
     */
    public static boolean matchesUser(PolicyRule rule, JahiaUser user, GroupMembership membership) {
        if (rule == null || user == null) {
            return false;
        }
        String path = user.getLocalPath();
        String name = user.getUsername();
        // A bare name only means a global user: a site user that has the same name is another person.
        boolean global = path != null && path.startsWith(GLOBAL_USERS_ROOT);
        for (String entry : rule.getUsers()) {
            boolean matches = entry.startsWith("/") ? entry.equals(path) : global && entry.equals(name);
            if (matches) {
                return true;
            }
        }
        for (String entry : rule.getGroups()) {
            if (isMemberOf(entry, user, membership)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Tells whether at least one rule gives access to a target. Used to refuse a configuration that
     * would leave nobody able to become root.
     */
    public static boolean grantsTarget(List<PolicyRule> rules, String target) {
        if (rules == null || target == null) {
            return false;
        }
        return rules.stream().anyMatch(rule -> target.equals(rule.getTarget()));
    }

    private static boolean isMemberOf(String entry, JahiaUser user, GroupMembership membership) {
        if (membership == null) {
            return false;
        }
        int separator = entry.indexOf(SITE_SEPARATOR);
        String group = separator < 0 ? entry : entry.substring(0, separator);
        String site = separator < 0 ? null : entry.substring(separator + 1);
        try {
            return membership.isMember(user, group, site);
        } catch (RuntimeException e) {
            LOGGER.warn("Cannot tell whether the user is a member of the group {}: treated as not a member", entry, e);
            return false;
        }
    }
}
