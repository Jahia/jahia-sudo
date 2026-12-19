package org.jahia.community.sudo.graphql;

import graphql.annotations.annotationTypes.GraphQLDescription;
import graphql.annotations.annotationTypes.GraphQLField;
import graphql.annotations.annotationTypes.GraphQLName;
import graphql.annotations.annotationTypes.GraphQLNonNull;
import graphql.schema.DataFetchingEnvironment;
import org.jahia.community.sudo.admin.Confirmation;
import org.jahia.community.sudo.admin.SaveRequest;
import org.jahia.community.sudo.admin.SettingsAccessDeniedException;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Operations that change the elevation of the current session.
 */
@GraphQLName("SudoMutation")
@GraphQLDescription("Temporary privilege elevation: start and end an elevation, save the settings")
public class SudoMutation {

    @GraphQLField
    @GraphQLName("elevate")
    @GraphQLDescription("Proves the identity of the signed-in user again and, if a rule allows it, runs the "
            + "next requests of the session as the target account for a limited time. Send the value as a "
            + "GraphQL variable, never inside the query text.")
    public SudoResult elevate(
            @GraphQLName("value") @GraphQLNonNull @GraphQLDescription("The proof: the user's own password, or a code") String value,
            @GraphQLName("proof") @GraphQLDescription("Type of the proof; 'password' when omitted") String proof,
            @GraphQLName("target") @GraphQLDescription("Account to act as; 'root' when omitted") String target,
            DataFetchingEnvironment environment) {
        return new SudoResult(SudoGraphQL.service().elevate(SudoGraphQL.request(environment), proof, value, target));
    }

    @GraphQLField
    @GraphQLName("drop")
    @GraphQLDescription("Ends the elevation of the current session at once")
    public SudoResult drop(DataFetchingEnvironment environment) {
        return new SudoResult(SudoGraphQL.service().drop(SudoGraphQL.request(environment)));
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLName("saveSettings")
    @GraphQLDescription("Saves every key of the configuration of the module. Needs the permission adminSudo on the root "
            + "node; without it, the answer is an error 'Access denied'. The save ends every elevation, also the one of "
            + "the user who saves")
    public GqlSudoSaveResult saveSettings(
            @GraphQLName("settings") @GraphQLNonNull @GraphQLDescription("Every key of the configuration") GqlSudoSettingsInput settings,
            @GraphQLName("revision") @GraphQLNonNull @GraphQLDescription("The revision that the page read") String revision,
            @GraphQLName("confirmRootLoginDeny") @GraphQLDescription("Confirms that root is then reached through an elevation only") Boolean confirmRootLoginDeny,
            @GraphQLName("confirmNoRule") @GraphQLDescription("Confirms that nobody can elevate any more") Boolean confirmNoRule,
            @GraphQLName("removeKeys") @GraphQLDescription("Keys that the file holds with an empty value, to remove on"
                    + " purpose: the module then uses their default") List<String> removeKeys,
            DataFetchingEnvironment environment) {
        Set<Confirmation> confirmed = EnumSet.noneOf(Confirmation.class);
        if (Boolean.TRUE.equals(confirmRootLoginDeny)) {
            confirmed.add(Confirmation.ROOT_LOGIN_DENY);
        }
        if (Boolean.TRUE.equals(confirmNoRule)) {
            confirmed.add(Confirmation.NO_RULE);
        }
        try {
            return new GqlSudoSaveResult(SudoGraphQL.settingsService().save(SudoGraphQL.request(environment),
                    new SaveRequest(settings.toForm(), revision, confirmed,
                            removeKeys == null ? Set.of() : new HashSet<>(removeKeys))));
        } catch (SettingsAccessDeniedException e) {
            throw SudoGraphQL.accessDenied();
        }
    }
}
