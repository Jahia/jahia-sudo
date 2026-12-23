package org.jahia.community.sudo.admin;

/**
 * Whether the mail about a change of the configuration can be sent. Part of the GraphQL API.
 */
public enum NotificationStatus {
    /** The mail settings of Jahia are active, and the last mail, if any, was sent. */
    READY,
    /** The mail settings of Jahia are not active or not valid: no mail can be sent. */
    MAIL_NOT_CONFIGURED,
    /** The last mail could not be sent. The next change tries again. */
    LAST_SEND_FAILED;

    /** @return true if a mail can be sent now, as far as the module knows */
    public boolean canSend() {
        return this == READY;
    }
}
