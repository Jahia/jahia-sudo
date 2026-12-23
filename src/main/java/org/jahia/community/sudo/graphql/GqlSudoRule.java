package org.jahia.community.sudo.graphql;

import graphql.annotations.annotationTypes.GraphQLDescription;
import graphql.annotations.annotationTypes.GraphQLField;
import graphql.annotations.annotationTypes.GraphQLName;
import graphql.annotations.annotationTypes.GraphQLNonNull;
import org.jahia.community.sudo.admin.RuleForm;

import java.util.List;

/**
 * GraphQL view of a rule, as the file writes it.
 */
@GraphQLName("SudoRule")
@GraphQLDescription("A rule of the configuration: who may act as which account, with which proofs")
public class GqlSudoRule {

    private final RuleForm rule;

    public GqlSudoRule(RuleForm rule) {
        this.rule = rule;
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLName("id")
    @GraphQLDescription("Identifier of the rule: the <id> of its keys rule.<id>.*")
    public String getId() {
        return rule.getId();
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLName("users")
    @GraphQLDescription("Names of global users, or JCR paths of any user")
    public List<String> getUsers() {
        return rule.getUsers();
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLName("groups")
    @GraphQLDescription("Groups: name for a global group, name:siteKey for a site group")
    public List<String> getGroups() {
        return rule.getGroups();
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLName("target")
    @GraphQLDescription("Account to act as: root when the file has no key; empty when the file holds an empty value,"
            + " which the module refuses")
    public String getTarget() {
        return rule.getTarget();
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLName("proofs")
    @GraphQLDescription("Accepted proofs: the password when the file has no key; empty when the file holds no proof,"
            + " which the module refuses")
    public List<String> getProofs() {
        return rule.getProofs();
    }
}
