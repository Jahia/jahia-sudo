package org.jahia.community.sudo.admin;

/**
 * A change that is valid but risky: a save makes it only when the request confirms it. Part of
 * the GraphQL API.
 */
public enum Confirmation {
    /** The save sets rootLogin to deny: root can then be reached through an elevation only. */
    ROOT_LOGIN_DENY,
    /** The save removes the last rule that the module uses: nobody can elevate any more. */
    NO_RULE,
    /**
     * The save changes or removes the header of the address of a client, its position, or the
     * trust in the address that the container gives, while root is denied outside a list of
     * addresses: the list is then compared with another address.
     */
    CLIENT_ADDRESS
}
