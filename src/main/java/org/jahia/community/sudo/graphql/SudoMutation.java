package org.jahia.community.sudo.graphql;

import graphql.annotations.annotationTypes.GraphQLDescription;
import graphql.annotations.annotationTypes.GraphQLField;
import graphql.annotations.annotationTypes.GraphQLName;
import graphql.annotations.annotationTypes.GraphQLNonNull;
import graphql.schema.DataFetchingEnvironment;
import org.jahia.community.sudo.admin.Confirmation;
import org.jahia.community.sudo.admin.FormField;
import org.jahia.community.sudo.admin.InvalidInputException;
import org.jahia.community.sudo.admin.SaveInput;
import org.jahia.community.sudo.admin.SaveRequest;
import org.jahia.community.sudo.admin.SettingsAccessDeniedException;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Operations that change the elevation of the current session.
 */
@GraphQLName("SudoMutation")
@GraphQLDescription("Temporary privilege elevation: start and end an elevation, save the settings")
public class SudoMutation {

    /** The items of a list of the input, at most: a longer list is refused before it is read. */
    static final int MAX_LIST_ITEMS = 1000;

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
    @GraphQLDescription("Saves the configuration of the module. Needs the permission adminSudo on the root node; "
            + "without it, the answer is an error 'Access denied'. A field that the request omits keeps the value of "
            + "the configuration; an explicit null or empty value removes it. The save ends every elevation, also the "
            + "one of the user who saves")
    public GqlSudoSaveResult saveSettings(
            @GraphQLName("settings") @GraphQLNonNull @GraphQLDescription("The keys of the configuration to save") GqlSudoSettingsInput settings,
            @GraphQLName("revision") @GraphQLNonNull @GraphQLDescription("The revision that the page read") String revision,
            @GraphQLName("confirmRootLoginDeny") @GraphQLDescription("Confirms that root is then reached through an elevation only") Boolean confirmRootLoginDeny,
            @GraphQLName("confirmNoRule") @GraphQLDescription("Confirms that nobody can elevate any more") Boolean confirmNoRule,
            @GraphQLName("confirmClientAddress") @GraphQLDescription("Confirms that the allowed addresses of root are"
                    + " compared with another address") Boolean confirmClientAddress,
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
        if (Boolean.TRUE.equals(confirmClientAddress)) {
            confirmed.add(Confirmation.CLIENT_ADDRESS);
        }
        Set<FormField> omitted = omittedFields(environment);
        // The service reads the input only after the check of the permission.
        SaveInput input = () -> new SaveRequest(settings.toForm(), revision, confirmed, keysToRemove(removeKeys),
                omitted);
        try {
            return new GqlSudoSaveResult(SudoGraphQL.settingsService().save(SudoGraphQL.request(environment), input));
        } catch (SettingsAccessDeniedException e) {
            throw SudoGraphQL.accessDenied();
        }
    }

    /** @throws InvalidInputException for a null item or a list that is too long */
    private static Set<String> keysToRemove(List<String> removeKeys) {
        if (removeKeys == null) {
            return Set.of();
        }
        checkList("removeKeys", removeKeys);
        return new HashSet<>(removeKeys);
    }

    /**
     * Checks a list of the input before the module reads it.
     *
     * @throws InvalidInputException for a null item or a list that is too long
     */
    static void checkList(String field, List<?> values) {
        checkSize(field, values);
        if (values.stream().anyMatch(Objects::isNull)) {
            throw new InvalidInputException(field, "An item of the list is null");
        }
    }

    /** @throws InvalidInputException for a list that is too long */
    static void checkSize(String field, List<?> values) {
        if (values.size() > MAX_LIST_ITEMS) {
            throw new InvalidInputException(field, "The list holds more than " + MAX_LIST_ITEMS + " items");
        }
    }

    /**
     * GraphQL gives the fields of an input object that the request wrote, with an explicit null
     * among them. A field that it does not give is omitted. Without this map, every field counts as given.
     */
    private static Set<FormField> omittedFields(DataFetchingEnvironment environment) {
        Object given = environment.getArgument("settings");
        if (!(given instanceof Map)) {
            return Set.of();
        }
        Set<FormField> omitted = EnumSet.allOf(FormField.class);
        ((Map<?, ?>) given).keySet().forEach(name -> FormField.fromInputName(String.valueOf(name))
                .ifPresent(omitted::remove));
        return omitted;
    }
}
