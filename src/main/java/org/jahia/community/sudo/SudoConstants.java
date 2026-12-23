package org.jahia.community.sudo;

/**
 * Names shared by the components of the module.
 */
public final class SudoConstants {

    /** PID of the OSGi configuration, and name of its file in {@code karaf/etc}. */
    public static final String CONFIG_PID = "org.jahia.community.sudo";

    /** HTTP session attribute that holds the elevation of the session, as a plain string. */
    public static final String SESSION_ATTR_ELEVATION = "org.jahia.community.sudo.elevation";

    /**
     * Request attribute set by the servlet filter: the user that the core read from the HTTP session.
     * Its presence means that the request carried no credentials of its own.
     */
    public static final String REQUEST_ATTR_SESSION_USER = "org.jahia.community.sudo.sessionUser";

    /** Request attribute: name of the real user of an elevated request. */
    public static final String REQUEST_ATTR_REAL_USER = "org.jahia.community.sudo.realUser";

    /** Request attribute: name of the user that an elevated request runs as. */
    public static final String REQUEST_ATTR_TARGET_USER = "org.jahia.community.sudo.targetUser";

    /** Key of the logging context that marks every log line written by an elevated request. */
    public static final String MDC_KEY = "sudo";

    /** Name of the audit logger. */
    public static final String AUDIT_LOGGER = "org.jahia.community.sudo.audit";

    /** Type of the proof that checks the password of the user. */
    public static final String PROOF_PASSWORD = "password";

    /**
     * The permission that opens the page of the settings of the module, and its API, on the root
     * node. The module declares it outside of every branch that a role of Jahia holds, and attaches
     * it to no role: whoever saves the settings can write a rule for themselves.
     * <p>
     * Root and the members of the server group {@code administrators} have it all the same: Jahia
     * grants them every permission before it looks at the roles, so they are already equal to root.
     * A user with the role {@code server-administrator} who is not in that group does not have it.
     */
    public static final String PERMISSION_SETTINGS = "adminSudo";

    /** How rules and API calls name the root account, whatever its real name is. */
    public static final String ROOT_TARGET = "root";

    private SudoConstants() {
        // constants only
    }
}
