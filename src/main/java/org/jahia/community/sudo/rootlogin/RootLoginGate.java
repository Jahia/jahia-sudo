package org.jahia.community.sudo.rootlogin;

import org.jahia.api.Constants;
import org.jahia.services.usermanager.JahiaUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpSession;
import java.nio.charset.Charset;
import java.util.Base64;
import java.util.Locale;

/**
 * The questions that the block of the direct root login asks about a request. No state.
 */
public final class RootLoginGate {

    /** The request posts the login form with the name of root. */
    public static final String VIA_FORM = "form";
    /** The request carries a Basic header with the name of root. */
    public static final String VIA_BASIC = "basic";

    /**
     * Set by the RemoteIpValve of Tomcat when it replaced the address of the peer with the one of
     * a forwarding header. The valve keeps no copy of the real peer, so from then on the address
     * of the request is worth what the header is worth. Named here, with no dependency on Tomcat.
     */
    static final String ATTR_TOMCAT_FORWARDED = "org.apache.tomcat.request.forwarded";

    private static final Logger LOGGER = LoggerFactory.getLogger(RootLoginGate.class);
    private static final String HEADER_FORWARDED_FOR = "X-Forwarded-For";
    private static final String HEADER_AUTHORIZATION = "Authorization";
    private static final String SCHEME_BASIC = "basic ";
    private static final String PARAM_DO_LOGIN = "doLogin";
    private static final String PARAM_USERNAME = "username";
    private static final String PARAM_PASSWORD = "password";
    private static final String LOGIN_SERVLET_PATH = "/cms";
    private static final String LOGIN_PATH_INFO = "/login";

    private RootLoginGate() {
        // static helpers only
    }

    /**
     * Tells whether root is refused for a request: the operator denied the direct root login and
     * the request does not come from an allowed address. An address that cannot be read is not an
     * allowed address.
     */
    public static boolean isBlocked(RootLoginSettings settings, HttpServletRequest request) {
        if (settings == null || !settings.isDenied()) {
            return false;
        }
        try {
            return !settings.getAllowedIps().matches(clientAddress(request, settings.isTrustForwardedFor()));
        } catch (RuntimeException e) {
            LOGGER.warn("Cannot read the address of the client: root stays refused for this request", e);
            return true;
        }
    }

    /**
     * @return the address of the client, or null when it cannot be trusted. Without
     *         {@code trustForwardedFor} only the address of the peer counts, and it does not count
     *         when the container already took it from a header. With it, the first address of
     *         X-Forwarded-For counts: use it only behind a proxy that sets this header itself.
     */
    public static String clientAddress(HttpServletRequest request, boolean trustForwardedFor) {
        if (trustForwardedFor) {
            String forwarded = request.getHeader(HEADER_FORWARDED_FOR);
            if (forwarded != null && !forwarded.trim().isEmpty()) {
                return forwarded.split(",")[0].trim();
            }
            return request.getRemoteAddr();
        }
        if (Boolean.TRUE.equals(request.getAttribute(ATTR_TOMCAT_FORWARDED))) {
            return null;
        }
        return request.getRemoteAddr();
    }

    /**
     * Tells whether a request brings a name and a password for the root account, in one of the
     * two ways that the core reads: the login form and the Basic header. It is checked before the
     * password is, so that a refused login tells nothing about the password.
     *
     * @param rootName the name of the root account; it can be renamed
     * @return {@link #VIA_FORM}, {@link #VIA_BASIC}, or null
     */
    public static String rootCredentialsIn(HttpServletRequest request, String rootName) {
        if (rootName == null || rootName.isEmpty()) {
            return null;
        }
        if (isLoginRequested(request) && request.getParameter(PARAM_PASSWORD) != null
                && isRoot(request.getParameter(PARAM_USERNAME), rootName)) {
            return VIA_FORM;
        }
        return isRoot(basicUserName(request.getHeader(HEADER_AUTHORIZATION)), rootName) ? VIA_BASIC : null;
    }

    /**
     * Ends the HTTP session of a request if it holds the root account. Never creates a session.
     *
     * @return true if a session was ended
     */
    public static boolean endRootSession(HttpServletRequest request) {
        try {
            HttpSession session = request.getSession(false);
            Object stored = session == null ? null : session.getAttribute(Constants.SESSION_USER);
            if (stored instanceof JahiaUser && ((JahiaUser) stored).isRoot()) {
                session.invalidate();
                return true;
            }
        } catch (IllegalStateException e) {
            LOGGER.debug("The session already ended: nothing to do", e);
        }
        return false;
    }

    /** The same test as the login valve of the core. */
    private static boolean isLoginRequested(HttpServletRequest request) {
        String doLogin = request.getParameter(PARAM_DO_LOGIN);
        if (doLogin != null) {
            return Boolean.parseBoolean(doLogin) || "1".equals(doLogin);
        }
        return LOGIN_SERVLET_PATH.equals(request.getServletPath()) && LOGIN_PATH_INFO.equals(request.getPathInfo());
    }

    /** Wider than the lookup of the core on purpose: a refusal costs a real user nothing here. */
    private static boolean isRoot(String name, String rootName) {
        return name != null && name.trim().equalsIgnoreCase(rootName);
    }

    /**
     * Reads the user name of a Basic header the way the core does, so that both see the same name:
     * characters that are not Base64 are skipped, both alphabets are accepted, and the bytes are
     * read in the default charset.
     */
    private static String basicUserName(String header) {
        if (header == null || !header.toLowerCase(Locale.ROOT).startsWith(SCHEME_BASIC)) {
            return null;
        }
        String encoded = header.substring(SCHEME_BASIC.length()).replace('-', '+').replace('_', '/');
        try {
            String credentials = new String(Base64.getMimeDecoder().decode(encoded), Charset.defaultCharset());
            int colon = credentials.indexOf(':');
            return colon < 0 ? null : credentials.substring(0, colon);
        } catch (IllegalArgumentException e) {
            LOGGER.debug("Basic header that cannot be decoded: left to the core", e);
            return null;
        }
    }
}
