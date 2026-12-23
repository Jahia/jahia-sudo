package org.jahia.community.sudo.graphql;

import graphql.annotations.annotationTypes.GraphQLDescription;
import graphql.annotations.annotationTypes.GraphQLField;
import graphql.annotations.annotationTypes.GraphQLName;
import graphql.annotations.annotationTypes.GraphQLNonNull;
import org.jahia.community.sudo.admin.RuleForm;

import java.util.List;

/**
 * A rule of a save. GraphQL names the input type InputSudoRuleForm.
 */
@GraphQLName("SudoRuleForm")
@GraphQLDescription("A rule to save: who may act as which account, with which proofs")
public class GqlSudoRuleInput {

    private final String id;
    private final List<String> users;
    private final List<String> groups;
    private final String target;
    private final List<String> proofs;

    public GqlSudoRuleInput(@GraphQLName("id") String id,
            @GraphQLName("users") List<String> users,
            @GraphQLName("groups") List<String> groups,
            @GraphQLName("target") String target,
            @GraphQLName("proofs") List<String> proofs) {
        this.id = id;
        this.users = users;
        this.groups = groups;
        this.target = target;
        this.proofs = proofs;
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLName("id")
    @GraphQLDescription("Identifier of the rule: 1 to 64 letters, digits, '-' and '_'")
    public String getId() {
        return id;
    }

    @GraphQLField
    @GraphQLName("users")
    @GraphQLDescription("Names of global users, or JCR paths of any user")
    public List<String> getUsers() {
        return users;
    }

    @GraphQLField
    @GraphQLName("groups")
    @GraphQLDescription("Groups: name for a global group, name:siteKey for a site group")
    public List<String> getGroups() {
        return groups;
    }

    @GraphQLField
    @GraphQLName("target")
    @GraphQLDescription("Account to act as: root or a user name; required, a save without it is refused")
    public String getTarget() {
        return target;
    }

    @GraphQLField
    @GraphQLName("proofs")
    @GraphQLDescription("Accepted proofs, for example password; required, a save without one is refused")
    public List<String> getProofs() {
        return proofs;
    }

    /**
     * @param field the field of this rule in the input, such as rules.0
     * @throws org.jahia.community.sudo.admin.InvalidInputException for a null item or a list that is too long
     */
    RuleForm toForm(String field) {
        checkList(field + ".users", users);
        checkList(field + ".groups", groups);
        checkList(field + ".proofs", proofs);
        return new RuleForm(id, users, groups, target, proofs);
    }

    private static void checkList(String field, List<String> values) {
        if (values != null) {
            SudoMutation.checkList(field, values);
        }
    }
}
