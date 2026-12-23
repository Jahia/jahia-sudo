package org.jahia.community.sudo.admin;

/**
 * Whether the user of the current request may read and save the settings of the module.
 */
public interface AccessCheck {

    /** @return true if the user of the request holds the permission of the settings on the root node */
    boolean isAllowed();

    /** @return the name of the user that the request runs as; null when unknown */
    String currentUserName();
}
