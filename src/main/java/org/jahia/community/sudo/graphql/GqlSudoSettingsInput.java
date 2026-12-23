package org.jahia.community.sudo.graphql;

import graphql.annotations.annotationTypes.GraphQLDescription;
import graphql.annotations.annotationTypes.GraphQLField;
import graphql.annotations.annotationTypes.GraphQLName;
import graphql.annotations.annotationTypes.GraphQLNonNull;
import org.jahia.community.sudo.admin.InvalidInputException;
import org.jahia.community.sudo.admin.RuleForm;
import org.jahia.community.sudo.admin.SettingsForm;

import java.util.ArrayList;
import java.util.List;

/**
 * The keys of the configuration, for a save. The fields enabled, rootLogin, trustContainerAddress
 * and notifyOnConfigChange are required. Another field that the request omits keeps the value of
 * the configuration; an explicit null or empty value removes it. GraphQL names the input type
 * InputSudoSettingsForm.
 */
@GraphQLName("SudoSettingsForm")
@GraphQLDescription("The keys of the configuration of the module, to save. A field that the request omits keeps the"
        + " value of the configuration")
public class GqlSudoSettingsInput {

    private final Values values;

    @SuppressWarnings("java:S107") // one parameter for each key of the configuration, as GraphQL builds it
    public GqlSudoSettingsInput(@GraphQLName("enabled") Boolean enabled,
            @GraphQLName("durationSeconds") Integer durationSeconds,
            @GraphQLName("maxAttempts") Integer maxAttempts,
            @GraphQLName("attemptWindowSeconds") Integer attemptWindowSeconds,
            @GraphQLName("factorMinAgeSeconds") Integer factorMinAgeSeconds,
            @GraphQLName("rules") List<GqlSudoRuleInput> rules,
            @GraphQLName("rootLogin") String rootLogin,
            @GraphQLName("allowedIps") List<String> allowedIps,
            @GraphQLName("clientIpHeader") String clientIpHeader,
            @GraphQLName("clientIpPosition") String clientIpPosition,
            @GraphQLName("trustContainerAddress") Boolean trustContainerAddress,
            @GraphQLName("notifyOnConfigChange") Boolean notifyOnConfigChange) {
        this.values = new Values(enabled, durationSeconds, maxAttempts, attemptWindowSeconds, factorMinAgeSeconds,
                rules, rootLogin, allowedIps, clientIpHeader, clientIpPosition, trustContainerAddress,
                notifyOnConfigChange);
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLName("enabled")
    @GraphQLDescription("Key enabled")
    public Boolean getEnabled() {
        return values.enabled;
    }

    @GraphQLField
    @GraphQLName("durationSeconds")
    @GraphQLDescription("Key elevation.durationSeconds, in seconds (30 to 3600); omitted: kept; null: refused")
    public Integer getDurationSeconds() {
        return values.durationSeconds;
    }

    @GraphQLField
    @GraphQLName("maxAttempts")
    @GraphQLDescription("Key elevation.maxAttempts (1 to 10); omitted: kept; null: refused")
    public Integer getMaxAttempts() {
        return values.maxAttempts;
    }

    @GraphQLField
    @GraphQLName("attemptWindowSeconds")
    @GraphQLDescription("Key elevation.attemptWindowSeconds, in seconds (60 to 86400); omitted: kept; null: refused")
    public Integer getAttemptWindowSeconds() {
        return values.attemptWindowSeconds;
    }

    @GraphQLField
    @GraphQLName("factorMinAgeSeconds")
    @GraphQLDescription("Key proof.factorMinAgeSeconds, in seconds (0 to 2592000); omitted: kept; null: refused")
    public Integer getFactorMinAgeSeconds() {
        return values.factorMinAgeSeconds;
    }

    @GraphQLField
    @GraphQLName("rules")
    @GraphQLDescription("The rules; omitted: kept; a rule that is not in a given list is removed")
    public List<GqlSudoRuleInput> getRules() {
        return values.rules;
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLName("rootLogin")
    @GraphQLDescription("Key rootLogin: allow or deny")
    public String getRootLogin() {
        return values.rootLogin;
    }

    @GraphQLField
    @GraphQLName("allowedIps")
    @GraphQLDescription("Key rootLogin.allowedIps: addresses and CIDR blocks; omitted: kept; null or empty: removed")
    public List<String> getAllowedIps() {
        return values.allowedIps;
    }

    @GraphQLField
    @GraphQLName("clientIpHeader")
    @GraphQLDescription("Key rootLogin.clientIpHeader; omitted: kept; null or empty: removed, for the address of the peer")
    public String getClientIpHeader() {
        return values.clientIpHeader;
    }

    @GraphQLField
    @GraphQLName("clientIpPosition")
    @GraphQLDescription("Key rootLogin.clientIpPosition: first, last or N; omitted: kept; null or empty: removed, for last")
    public String getClientIpPosition() {
        return values.clientIpPosition;
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLName("trustContainerAddress")
    @GraphQLDescription("Key rootLogin.trustContainerAddress")
    public Boolean getTrustContainerAddress() {
        return values.trustContainerAddress;
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLName("notifyOnConfigChange")
    @GraphQLDescription("Key notification.configChange")
    public Boolean getNotifyOnConfigChange() {
        return values.notifyOnConfigChange;
    }

    /**
     * @return the form that the module checks and saves
     * @throws InvalidInputException for a null item or a list that is
     *         too long: the service reads the form after the check of the permission
     */
    SettingsForm toForm() {
        List<RuleForm> rules = new ArrayList<>();
        if (values.rules != null) {
            SudoMutation.checkSize("rules", values.rules);
            for (int index = 0; index < values.rules.size(); index++) {
                GqlSudoRuleInput rule = values.rules.get(index);
                if (rule == null) {
                    throw new InvalidInputException("rules." + index, "The rule is null");
                }
                rules.add(rule.toForm("rules." + index));
            }
        }
        if (values.allowedIps != null) {
            SudoMutation.checkList("allowedIps", values.allowedIps);
        }
        return SettingsForm.builder()
                .enabled(Boolean.TRUE.equals(values.enabled))
                .durationSeconds(values.durationSeconds)
                .maxAttempts(values.maxAttempts)
                .attemptWindowSeconds(values.attemptWindowSeconds)
                .factorMinAgeSeconds(values.factorMinAgeSeconds)
                .rules(rules)
                .rootLoginMode(values.rootLogin)
                .allowedIps(values.allowedIps)
                .clientIpHeader(values.clientIpHeader)
                .clientIpPosition(values.clientIpPosition)
                .trustContainerAddress(Boolean.TRUE.equals(values.trustContainerAddress))
                .notifyOnConfigChange(!Boolean.FALSE.equals(values.notifyOnConfigChange))
                .build();
    }

    /** The values of the input. Immutable. */
    private static final class Values {
        private final Boolean enabled;
        private final Integer durationSeconds;
        private final Integer maxAttempts;
        private final Integer attemptWindowSeconds;
        private final Integer factorMinAgeSeconds;
        private final List<GqlSudoRuleInput> rules;
        private final String rootLogin;
        private final List<String> allowedIps;
        private final String clientIpHeader;
        private final String clientIpPosition;
        private final Boolean trustContainerAddress;
        private final Boolean notifyOnConfigChange;

        @SuppressWarnings("java:S107")
        private Values(Boolean enabled, Integer durationSeconds, Integer maxAttempts, Integer attemptWindowSeconds,
                Integer factorMinAgeSeconds, List<GqlSudoRuleInput> rules, String rootLogin, List<String> allowedIps,
                String clientIpHeader, String clientIpPosition, Boolean trustContainerAddress,
                Boolean notifyOnConfigChange) {
            this.enabled = enabled;
            // A number that is missing writes an empty value: the check of the module refuses it.
            this.durationSeconds = durationSeconds;
            this.maxAttempts = maxAttempts;
            this.attemptWindowSeconds = attemptWindowSeconds;
            this.factorMinAgeSeconds = factorMinAgeSeconds;
            this.rules = rules;
            this.rootLogin = rootLogin;
            this.allowedIps = allowedIps;
            this.clientIpHeader = clientIpHeader;
            this.clientIpPosition = clientIpPosition;
            this.trustContainerAddress = trustContainerAddress;
            this.notifyOnConfigChange = notifyOnConfigChange;
        }
    }
}
