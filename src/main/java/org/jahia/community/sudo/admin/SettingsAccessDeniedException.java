package org.jahia.community.sudo.admin;

/**
 * The user of the request does not hold the permission of the settings. The message reveals
 * nothing about the settings.
 */
public final class SettingsAccessDeniedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public SettingsAccessDeniedException() {
        super("Access denied");
    }
}
