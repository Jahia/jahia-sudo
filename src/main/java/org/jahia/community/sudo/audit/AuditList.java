package org.jahia.community.sudo.audit;

/**
 * A list that {@link SudoAudit#list} already wrote for an audit entry. The entry writer passes it
 * through as it is, so the list is not quoted a second time.
 */
public final class AuditList {

    private final String text;

    AuditList(String text) {
        this.text = text;
    }

    @Override
    public String toString() {
        return text;
    }
}
