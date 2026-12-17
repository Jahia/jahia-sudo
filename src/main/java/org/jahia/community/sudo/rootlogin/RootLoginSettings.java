package org.jahia.community.sudo.rootlogin;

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

    static final String KEY_MODE = "rootLogin";
    static final String KEY_ALLOWED_IPS = "rootLogin.allowedIps";
    static final String KEY_TRUST_FORWARDED_FOR = "rootLogin.trustForwardedFor";

    private static final String MODE_ALLOW = "allow";
    private static final String MODE_DENY = "deny";
    private static final RootLoginSettings OPEN = new RootLoginSettings(false, IpAllowList.empty(), false);

    private final boolean denied;
    private final IpAllowList allowedIps;
    private final boolean trustForwardedFor;

    private RootLoginSettings(boolean denied, IpAllowList allowedIps, boolean trustForwardedFor) {
        this.denied = denied;
        this.allowedIps = allowedIps;
        this.trustForwardedFor = trustForwardedFor;
    }

    /** @return settings that let root sign in directly */
    public static RootLoginSettings open() {
        return OPEN;
    }

    /**
     * Reads the settings. A value that cannot be read never closes the door: root is only refused
     * when the operator wrote {@code deny}, and when an elevation can still lead to root.
     *
     * @param values        the properties of the configuration, trimmed
     * @param rootReachable true if the module is enabled and at least one rule has root as target
     * @param warnings      receives what the operator should fix
     */
    public static RootLoginSettings read(Map<String, String> values, boolean rootReachable, List<String> warnings) {
        String mode = lowerCase(values.get(KEY_MODE));
        boolean denied = MODE_DENY.equals(mode);
        if (!denied && !mode.isEmpty() && !MODE_ALLOW.equals(mode)) {
            warnings.add("'" + KEY_MODE + "' must be allow or deny: root may sign in directly until it is fixed");
        }
        String trust = lowerCase(values.get(KEY_TRUST_FORWARDED_FOR));
        boolean trustForwardedFor = "true".equals(trust);
        if (!trustForwardedFor && !trust.isEmpty() && !"false".equals(trust)) {
            warnings.add("'" + KEY_TRUST_FORWARDED_FOR + "' must be true or false: using false");
        }
        IpAllowList allowedIps = IpAllowList.parse(values.get(KEY_ALLOWED_IPS), warnings);
        if (denied && !rootReachable) {
            warnings.add("'" + KEY_MODE + " = deny' is ignored: the module is disabled or no rule has root as its"
                    + " target, so nobody could reach the root account any more");
            denied = false;
        }
        return new RootLoginSettings(denied, allowedIps, trustForwardedFor);
    }

    private static String lowerCase(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    /** @return true if root is refused outside the allowed addresses */
    public boolean isDenied() {
        return denied;
    }

    /** @return the addresses from which root may still sign in directly */
    public IpAllowList getAllowedIps() {
        return allowedIps;
    }

    /** @return true if the address of the client is read from the X-Forwarded-For header */
    public boolean isTrustForwardedFor() {
        return trustForwardedFor;
    }
}
