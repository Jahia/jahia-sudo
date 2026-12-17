package org.jahia.community.sudo.policy;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * One line of the policy: who may become which account, and with which proofs.
 */
public final class PolicyRule {

    private final String id;
    private final Set<String> users;
    private final Set<String> groups;
    private final String target;
    private final Set<String> proofs;

    /**
     * @param id     identifier of the rule in the configuration
     * @param users  names of global users, or paths of any user
     * @param groups group names, {@code name} for a global group and {@code name:siteKey} for a site group
     * @param target name of the account that the rule lets its users become
     * @param proofs types of proof that the rule accepts
     */
    public PolicyRule(String id, Set<String> users, Set<String> groups, String target, Set<String> proofs) {
        this.id = id;
        this.users = copy(users);
        this.groups = copy(groups);
        this.target = target;
        this.proofs = copy(proofs);
    }

    private static Set<String> copy(Set<String> values) {
        return values == null ? Collections.emptySet() : Collections.unmodifiableSet(new LinkedHashSet<>(values));
    }

    public String getId() {
        return id;
    }

    public Set<String> getUsers() {
        return users;
    }

    public Set<String> getGroups() {
        return groups;
    }

    public String getTarget() {
        return target;
    }

    public Set<String> getProofs() {
        return proofs;
    }

    @Override
    public String toString() {
        return "rule " + id + ": users=" + users + " groups=" + groups + " target=" + target + " proofs=" + proofs;
    }
}
