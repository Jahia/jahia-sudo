package org.jahia.community.sudo.admin;

/**
 * A change that is valid but risky: a save makes it only when the request confirms it. Part of
 * the GraphQL API.
 */
public enum Confirmation {
    /** The save sets rootLogin to deny: root can then be reached through an elevation only. */
    ROOT_LOGIN_DENY,
    /** The save removes the last rule that the module uses: nobody can elevate any more. */
    NO_RULE
}
