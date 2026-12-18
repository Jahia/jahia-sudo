package org.jahia.community.sudo.graphql;

import graphql.annotations.annotationTypes.GraphQLDescription;
import graphql.annotations.annotationTypes.GraphQLField;
import graphql.annotations.annotationTypes.GraphQLName;
import graphql.annotations.annotationTypes.GraphQLNonNull;
import org.jahia.community.sudo.admin.RuleForm;
import org.jahia.community.sudo.admin.SettingsForm;

import java.util.ArrayList;
import java.util.List;

/**
 * Every key of the configuration, for a save. A save replaces the whole configuration that the
 * module reads, so every field is given. GraphQL names the input type InputSudoSettingsForm.
 */
@GraphQLName("SudoSettingsForm")
@GraphQLDescription("Every key of the configuration of the module, to save")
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
    @GraphQLNonNull
    @GraphQLName("durationSeconds")
    @GraphQLDescription("Key elevation.durationSeconds, in seconds (30 to 3600)")
    public Integer getDurationSeconds() {
        return values.durationSeconds;
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLName("maxAttempts")
    @GraphQLDescription("Key elevation.maxAttempts (1 to 10)")
    public Integer getMaxAttempts() {
        return values.maxAttempts;
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLName("attemptWindowSeconds")
    @GraphQLDescription("Key elevation.attemptWindowSeconds, in seconds (60 to 86400)")
    public Integer getAttemptWindowSeconds() {
        return values.attemptWindowSeconds;
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLName("factorMinAgeSeconds")
    @GraphQLDescription("Key proof.factorMinAgeSeconds, in seconds (0 to 2592000)")
    public Integer getFactorMinAgeSeconds() {
        return values.factorMinAgeSeconds;
    }

    @GraphQLField
    @GraphQLName("rules")
    @GraphQLDescription("The rules; a rule that is not in the list is removed")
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
    @GraphQLDescription("Key rootLogin.allowedIps: addresses and CIDR blocks")
    public List<String> getAllowedIps() {
        return values.allowedIps;
    }

    @GraphQLField
    @GraphQLName("clientIpHeader")
    @GraphQLDescription("Key rootLogin.clientIpHeader; empty or omitted for the address of the peer")
    public String getClientIpHeader() {
        return values.clientIpHeader;
    }

    @GraphQLField
    @GraphQLName("clientIpPosition")
    @GraphQLDescription("Key rootLogin.clientIpPosition: first, last or N; empty or omitted for last")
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

    /** @return the form that the module checks and saves */
    SettingsForm toForm() {
        List<RuleForm> rules = new ArrayList<>();
        if (values.rules != null) {
            values.rules.forEach(rule -> rules.add(rule.toForm()));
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
        private final int durationSeconds;
        private final int maxAttempts;
        private final int attemptWindowSeconds;
        private final int factorMinAgeSeconds;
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
            // A number that is missing is out of every range: the check of the module refuses it.
            this.durationSeconds = durationSeconds == null ? Integer.MIN_VALUE : durationSeconds;
            this.maxAttempts = maxAttempts == null ? Integer.MIN_VALUE : maxAttempts;
            this.attemptWindowSeconds = attemptWindowSeconds == null ? Integer.MIN_VALUE : attemptWindowSeconds;
            this.factorMinAgeSeconds = factorMinAgeSeconds == null ? Integer.MIN_VALUE : factorMinAgeSeconds;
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
