package org.jahia.community.sudo.admin;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * A rule as the page of the administration edits it: the values as they are written, before the
 * module reads them. Immutable.
 */
public final class RuleForm {

    private final String id;
    private final List<String> users;
    private final List<String> groups;
    private final String target;
    private final List<String> proofs;

    public RuleForm(String id, List<String> users, List<String> groups, String target, List<String> proofs) {
        this.id = id == null ? "" : id.trim();
        this.users = cleanList(users);
        this.groups = cleanList(groups);
        this.target = target == null ? "" : target.trim();
        this.proofs = cleanList(proofs);
    }

    /** @return the entries, trimmed, without the empty ones; cannot be modified */
    static List<String> cleanList(List<String> values) {
        List<String> cleaned = new ArrayList<>();
        if (values != null) {
            values.stream().filter(Objects::nonNull).map(String::trim).filter(value -> !value.isEmpty())
                    .forEach(cleaned::add);
        }
        return Collections.unmodifiableList(cleaned);
    }

    public String getId() {
        return id;
    }

    public List<String> getUsers() {
        return users;
    }

    public List<String> getGroups() {
        return groups;
    }

    /** @return the account to act as, as it is written; a rule needs one, root included */
    public String getTarget() {
        return target;
    }

    /** @return the accepted proofs, as they are written; a rule needs at least one */
    public List<String> getProofs() {
        return proofs;
    }
}
