package org.jahia.community.sudo.rootlogin;

import org.jahia.community.sudo.config.IssueCode;
import org.jahia.community.sudo.config.SettingsIssues;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Whether the root account may sign in directly. Immutable.
 * <p>
 * By default it may. With {@code rootLogin = deny}, root is refused however a request authenticates
 * as it, except from the addresses of the allow-list. Root stays the target of an elevation, so the
 * account is still reachable: this is the equivalent of forbidding the root login on a server and
 * keeping {@code sudo}.
 */
public final class RootLoginSettings {

    public static final String KEY_MODE = "rootLogin";
    public static final String KEY_ALLOWED_IPS = "rootLogin.allowedIps";
    public static final String MODE_ALLOW = "allow";
    public static final String MODE_DENY = "deny";

    private static final RootLoginSettings OPEN =
            new RootLoginSettings(false, IpAllowList.empty(), false, ClientAddressSource.peer());

    private final boolean denied;
    private final IpAllowList allowedIps;
    /** True if the configuration holds the key of the allowed addresses, whatever its value. */
    private final boolean namesAllowedIps;
    private final ClientAddressSource clientAddressSource;

    private RootLoginSettings(boolean denied, IpAllowList allowedIps, boolean namesAllowedIps,
            ClientAddressSource clientAddressSource) {
        this.denied = denied;
        this.allowedIps = allowedIps;
        this.namesAllowedIps = namesAllowedIps;
        this.clientAddressSource = clientAddressSource;
    }

    /**
     * The allow-list is empty only when the configuration does not hold its key. A value that the
     * module refuses, an empty one or one whose entries it all refuses, allows no address, as an
     * empty list does; but it is not an empty list, so it never opens the direct login of root.
     *
     * @param values the properties of the configuration
     * @return true if the configuration holds the key of the allowed addresses
     */
    public static boolean namesAllowedIps(Map<String, String> values) {
        return values.get(KEY_ALLOWED_IPS) != null;
    }

    /** @return settings that let root sign in directly */
    public static RootLoginSettings open() {
        return OPEN;
    }

    /**
     * Reads the settings. A mode that cannot be read never closes the door: root is only refused
     * when the operator wrote {@code deny}, and when an elevation can still lead to root. Once
     * root is refused, a setting of the address that cannot be read opens no exception.
     *
     * @param values        the properties of the configuration, trimmed
     * @param rootReachable true if the module is enabled and at least one rule has root as target
     * @param warnings      receives what the operator should fix
     */
    public static RootLoginSettings read(Map<String, String> values, boolean rootReachable, List<String> warnings) {
        SettingsIssues found = new SettingsIssues();
        RootLoginSettings settings = read(values, rootReachable, found);
        warnings.addAll(found.messages());
        return settings;
    }

    /**
     * Reads the settings, as {@link #read(Map, boolean, List)} does, and names the key and the
     * code of each issue.
     */
    public static RootLoginSettings read(Map<String, String> values, boolean rootReachable, SettingsIssues found) {
        // A key that is there with an empty value is a mode that cannot be read; a missing key is allow.
        String mode = lowerCase(values.get(KEY_MODE));
        boolean denied = MODE_DENY.equals(mode);
        if (!denied && values.get(KEY_MODE) != null && !MODE_ALLOW.equals(mode)) {
            found.add(KEY_MODE, IssueCode.INVALID_MODE,
                    "'" + KEY_MODE + "' must be allow or deny: root may sign in directly until it is fixed");
        }
        ClientAddressSource clientAddressSource = ClientAddressSource.read(values, found);
        IpAllowList allowedIps = IpAllowList.parse(values.get(KEY_ALLOWED_IPS), found);
        if (denied && !rootReachable) {
            found.add(KEY_MODE, IssueCode.DENY_IGNORED, "'" + KEY_MODE + " = deny' is ignored: the module is"
                    + " disabled or no rule has root as its target, so nobody could reach the root account any more");
            denied = false;
        }
        return new RootLoginSettings(denied, allowedIps, namesAllowedIps(values), clientAddressSource);
    }

    private static String lowerCase(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    /** @return true if root is refused outside the allowed addresses */
    public boolean isDenied() {
        return denied;
    }

    /**
     * While a node of a cluster cannot hear the other nodes, it grants no elevation. Deny with no
     * allowed address would then lock root out, so it opens the direct login of root on that node.
     * Deny with allowed addresses still lets root sign in from them: it is kept. An allow-list that
     * the module cannot use allows no address, in every state: it keeps deny too, as a value that
     * the module cannot use never gives more access.
     *
     * @return true if this node lets root sign in from any address while it cannot grant an elevation
     */
    public boolean opensWhileUnavailable() {
        return denied && !namesAllowedIps;
    }

    /**
     * @return the direct login of root while the node cannot grant an elevation, as the audit and
     *         sudo:status name it: allowed, deny-kept or open-while-unavailable
     */
    public String whileUnavailable() {
        if (!denied) {
            return "allowed";
        }
        return opensWhileUnavailable() ? "open-while-unavailable" : "deny-kept";
    }

    /** @return the addresses from which root may still sign in directly */
    public IpAllowList getAllowedIps() {
        return allowedIps;
    }

    /** @return where the address of a client is read, to compare it with the allowed addresses */
    public ClientAddressSource getClientAddressSource() {
        return clientAddressSource;
    }
}
