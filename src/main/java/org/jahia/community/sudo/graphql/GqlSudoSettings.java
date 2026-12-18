package org.jahia.community.sudo.graphql;

import graphql.annotations.annotationTypes.GraphQLDescription;
import graphql.annotations.annotationTypes.GraphQLField;
import graphql.annotations.annotationTypes.GraphQLName;
import graphql.annotations.annotationTypes.GraphQLNonNull;
import org.jahia.community.sudo.admin.SettingsForm;
import org.jahia.community.sudo.admin.SettingsView;

import java.util.List;
import java.util.stream.Collectors;

/**
 * GraphQL view of the settings of the module, for the page of the administration.
 */
@GraphQLName("SudoSettings")
@GraphQLDescription("Every key of the configuration of the module, its warnings, and the state of the notifications")
public class GqlSudoSettings {

    private final SettingsView view;
    private final SettingsForm form;

    public GqlSudoSettings(SettingsView view) {
        this.view = view;
        this.form = view.getForm();
    }

    @GraphQLField
    @GraphQLName("enabled")
    @GraphQLDescription("Key enabled: false switches the feature off")
    public boolean isEnabled() {
        return form.isEnabled();
    }

    @GraphQLField
    @GraphQLName("durationSeconds")
    @GraphQLDescription("Key elevation.durationSeconds: how long an elevation lasts, in seconds (30 to 3600)")
    public int getDurationSeconds() {
        return form.getDurationSeconds();
    }

    @GraphQLField
    @GraphQLName("maxAttempts")
    @GraphQLDescription("Key elevation.maxAttempts: failed proofs allowed within the window (1 to 10)")
    public int getMaxAttempts() {
        return form.getMaxAttempts();
    }

    @GraphQLField
    @GraphQLName("attemptWindowSeconds")
    @GraphQLDescription("Key elevation.attemptWindowSeconds: length of the window of the attempts, in seconds (60 to 86400)")
    public int getAttemptWindowSeconds() {
        return form.getAttemptWindowSeconds();
    }

    @GraphQLField
    @GraphQLName("factorMinAgeSeconds")
    @GraphQLDescription("Key proof.factorMinAgeSeconds: minimum age of an enrolled authenticator, in seconds (0 to 2592000)")
    public int getFactorMinAgeSeconds() {
        return form.getFactorMinAgeSeconds();
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLName("rules")
    @GraphQLDescription("Keys rule.<id>.*: the rules, ordered by identifier, also a rule that the module skips")
    public List<GqlSudoRule> getRules() {
        return form.getRules().stream().map(GqlSudoRule::new).collect(Collectors.toList());
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLName("rootLogin")
    @GraphQLDescription("Key rootLogin: allow or deny")
    public String getRootLogin() {
        return form.getRootLoginMode();
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLName("allowedIps")
    @GraphQLDescription("Key rootLogin.allowedIps: addresses and CIDR blocks from which root may sign in under deny")
    public List<String> getAllowedIps() {
        return form.getAllowedIps();
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLName("clientIpHeader")
    @GraphQLDescription("Key rootLogin.clientIpHeader: the header that holds the address of a client; empty for the peer")
    public String getClientIpHeader() {
        return form.getClientIpHeader();
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLName("clientIpPosition")
    @GraphQLDescription("Key rootLogin.clientIpPosition: first, last, or N from the end; empty for last")
    public String getClientIpPosition() {
        return form.getClientIpPosition();
    }

    @GraphQLField
    @GraphQLName("trustContainerAddress")
    @GraphQLDescription("Key rootLogin.trustContainerAddress: accept the address that the RemoteIpValve gives")
    public boolean isTrustContainerAddress() {
        return form.isTrustContainerAddress();
    }

    @GraphQLField
    @GraphQLName("notifyOnConfigChange")
    @GraphQLDescription("Key notification.configChange: a change of the configuration sends a mail to the administrator")
    public boolean isNotifyOnConfigChange() {
        return form.isNotifyOnConfigChange();
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLName("warnings")
    @GraphQLDescription("The warnings that sudo:status shows for this configuration")
    public List<GqlSudoIssue> getWarnings() {
        return view.getWarnings().stream()
                .map(issue -> new GqlSudoIssue(issue.getField(), issue.getCode().name(), issue.getMessage()))
                .collect(Collectors.toList());
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLName("notificationStatus")
    @GraphQLDescription("Whether a mail can be sent: READY, MAIL_NOT_CONFIGURED or LAST_SEND_FAILED")
    public String getNotificationStatus() {
        return view.getNotificationStatus().name();
    }

    @GraphQLField
    @GraphQLName("canSendNotifications")
    @GraphQLDescription("True if the mail about a change can be sent now, as far as the module knows")
    public boolean isCanSendNotifications() {
        return view.getNotificationStatus().canSend();
    }

    @GraphQLField
    @GraphQLName("fileBacked")
    @GraphQLDescription("True if the file karaf/etc/org.jahia.community.sudo.cfg holds the configuration")
    public boolean isFileBacked() {
        return view.isFileBacked();
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLName("revision")
    @GraphQLDescription("The revision of the configuration, to send back with a save")
    public String getRevision() {
        return view.getRevision();
    }
}
