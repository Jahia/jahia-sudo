package org.jahia.community.sudo.cluster;

/**
 * A message of the cluster that the module ignores. The reason is a fixed code: it never holds a
 * part of the message, so that it can go to the audit as it is.
 */
public final class MalformedMessageException extends Exception {

    private static final long serialVersionUID = 1L;

    private final String reason;

    MalformedMessageException(String reason) {
        super(reason);
        this.reason = reason;
    }

    /** @return the code of the reason, such as NOT_TEXT or BAD_FIELD */
    public String getReason() {
        return reason;
    }
}
