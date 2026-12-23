package org.jahia.community.sudo.rootlogin;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import javax.servlet.http.HttpServletRequest;

import org.jahia.community.sudo.config.IssueCode;
import org.jahia.community.sudo.config.SettingsIssues;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Where the module reads the address of a client, for the allow-list of the root login. Immutable.
 * <p>
 * By default the address is the one of the peer of the connection. Behind a proxy, the operator
 * names the header in which the proxy writes the address of the client, and the place of this
 * address in the header. A client can write any header itself, so a place is safe only when a
 * proxy that the operator controls wrote it:
 * <ul>
 *   <li>the last address, when one proxy adds the address that it saw,</li>
 *   <li>the address N from the end, when N proxies each add an address,</li>
 *   <li>the first address, only when the proxy replaces what the client sent.</li>
 * </ul>
 * Once the operator named a header, the header is the only source. A request without it has no
 * known address: its peer can be the proxy itself, and the address of the proxy is not the one
 * of a client.
 * <p>
 * The RemoteIpValve of Tomcat is a third party in this. It runs before any module, for each
 * request whose peer it takes for a proxy: by default every private address and the loopback. If
 * such a request has an {@code X-Forwarded-For} header, the valve replaces the address of the
 * peer with one from the header, and leaves in the header only what it did not trust. The valve
 * marks the request in both cases, with or without the header, and keeps no copy of the real
 * peer. So the module cannot tell whether the address of a marked request is the one of the peer.
 * It refuses to guess: the address is unknown, unless the operator says that the address of the
 * container can be trusted.
 * <p>
 * The valve can read another header than {@code X-Forwarded-For}. The module asks the container
 * which one, and it applies the same rule to the header that the container names.
 * <p>
 * A setting that cannot be read makes every address unknown. A guess could be the address of a
 * proxy, which the allow-list may hold.
 */
public final class ClientAddressSource {

    private static final Logger LOGGER = LoggerFactory.getLogger(ClientAddressSource.class);

    public static final String KEY_HEADER = "rootLogin.clientIpHeader";
    public static final String KEY_POSITION = "rootLogin.clientIpPosition";
    public static final String KEY_TRUST_CONTAINER = "rootLogin.trustContainerAddress";

    /** Start of each warning about the header that the configuration names. */
    private static final String HEADER_NAMED = "'" + KEY_HEADER + "' names the header ";

    /**
     * Set by the RemoteIpValve of Tomcat on each request whose peer it takes for a proxy, whether
     * it replaced the address of the peer or not. Named here, with no dependency on Tomcat.
     */
    static final String ATTR_TOMCAT_FORWARDED = "org.apache.tomcat.request.forwarded";
    /**
     * The header that the RemoteIpValve of Tomcat reads and rewrites, unless it is configured
     * otherwise. The module takes it for the header of the container when the container does not
     * say which header it reads.
     */
    private static final String USUAL_HEADER_OF_THE_CONTAINER = "x-forwarded-for";

    private static final String POSITION_FIRST = "first";
    private static final String POSITION_LAST = "last";
    /** The first address of the header, as opposed to a place counted from the end. */
    private static final int FROM_THE_START = 0;
    private static final int LAST = 1;
    private static final int MAX_FROM_THE_END = 20;
    /** A header name is a token of RFC 7230. */
    private static final Pattern HEADER_NAME = Pattern.compile("[!#$%&'*+.^_`|~0-9A-Za-z-]{1,64}");
    private static final Pattern NUMBER = Pattern.compile("\\d{1,2}");
    private static final String SEPARATOR = ",";
    /** The header of RFC 7239. Its content is not a list of addresses, and the module does not read it. */
    private static final String HEADER_FORWARDED = "Forwarded";
    /** Marks a position that the module could not read. */
    private static final int UNREADABLE = -1;
    private static final ClientAddressSource PEER = new ClientAddressSource("", LAST, false, true, false);
    private static final ClientAddressSource NOWHERE = new ClientAddressSource("", LAST, false, false, false);

    private final String header;
    private final int fromTheEnd;
    private final boolean trustContainerAddress;
    private final boolean readable;
    /** True if the container reads and rewrites the named header before the module sees it. */
    private final boolean headerOfTheContainer;

    private ClientAddressSource(String header, int fromTheEnd, boolean trustContainerAddress, boolean readable,
            boolean headerOfTheContainer) {
        this.header = header;
        this.fromTheEnd = fromTheEnd;
        this.trustContainerAddress = trustContainerAddress;
        this.readable = readable;
        this.headerOfTheContainer = headerOfTheContainer;
    }

    /** @return the source that reads the address of the peer and trusts nothing else */
    public static ClientAddressSource peer() {
        return PEER;
    }

    /**
     * Reads the source. A value that cannot be read never widens the trust: a header name or a
     * position that cannot be read gives a source that knows no address, and a trust that cannot
     * be read is no trust.
     *
     * @param values   the properties of the configuration, trimmed
     * @param warnings receives what the operator should fix
     */
    public static ClientAddressSource read(Map<String, String> values, List<String> warnings) {
        return read(values, warnings, headersOfTheContainer());
    }

    /** Reads the source, as {@link #read(Map, List)} does, and names the key and the code of each issue. */
    public static ClientAddressSource read(Map<String, String> values, SettingsIssues found) {
        return read(values, found, headersOfTheContainer());
    }

    /**
     * The bundle imports the JMX packages as optional ones. Without them, the container gives no
     * answer, and the module keeps the usual header for the one of the container. The class that
     * asks the container is named here only, so that it loads inside the block that handles a
     * failure to load it.
     */
    static Set<String> headersOfTheContainer() {
        try {
            return ContainerHeaders.read();
        } catch (LinkageError e) {
            LOGGER.warn("Cannot ask the servlet container which header holds the address of a client,"
                    + " because JMX is not available: {}", e.toString());
            return Collections.emptySet();
        }
    }

    /**
     * @param headersOfTheContainer the names, in lower case, of the headers in which the container
     *                              says that it reads the address of a client. Empty when the
     *                              container does not say.
     */
    static ClientAddressSource read(Map<String, String> values, List<String> warnings,
            Set<String> headersOfTheContainer) {
        SettingsIssues found = new SettingsIssues();
        ClientAddressSource source = read(values, found, headersOfTheContainer);
        warnings.addAll(found.messages());
        return source;
    }

    static ClientAddressSource read(Map<String, String> values, SettingsIssues found,
            Set<String> headersOfTheContainer) {
        boolean trustContainerAddress = readTrust(values.get(KEY_TRUST_CONTAINER), found);
        String header = values.get(KEY_HEADER) == null ? "" : values.get(KEY_HEADER).trim();
        if (!isReadableHeader(values.get(KEY_HEADER), header, found)) {
            return NOWHERE;
        }
        int fromTheEnd = readPosition(values.get(KEY_POSITION), header, found);
        if (fromTheEnd == UNREADABLE) {
            return NOWHERE;
        }
        if (header.isEmpty()) {
            return trustContainerAddress ? new ClientAddressSource("", LAST, true, true, false) : PEER;
        }
        boolean isNamedByTheContainer = headersOfTheContainer.contains(lowerCase(header));
        boolean isHeaderOfTheContainer = headersOfTheContainer.isEmpty()
                ? USUAL_HEADER_OF_THE_CONTAINER.equals(lowerCase(header))
                : isNamedByTheContainer;
        if (trustContainerAddress && !isHeaderOfTheContainer) {
            found.add(KEY_TRUST_CONTAINER, IssueCode.TRUST_IGNORED, "'" + KEY_TRUST_CONTAINER + "' is ignored: "
                    + HEADER_NAMED + header
                    + ", which is then the only source of the address");
        }
        if (isNamedByTheContainer && !trustContainerAddress) {
            found.add(KEY_HEADER, IssueCode.HEADER_READ_BY_CONTAINER, HEADER_NAMED + header
                    + ", which the servlet container reads"
                    + " before the module and leaves with the part that it did not trust: the module knows no"
                    + " address for a request that the container marked. Name a header that the container does"
                    + " not read, or see '" + KEY_TRUST_CONTAINER + "'");
        }
        return new ClientAddressSource(header, fromTheEnd, trustContainerAddress && isHeaderOfTheContainer, true,
                isHeaderOfTheContainer);
    }

    /** A value that cannot be read, an empty one too, is false; only a missing key is false without a warning. */
    private static boolean readTrust(String raw, SettingsIssues found) {
        String trust = lowerCase(raw);
        boolean trusted = "true".equals(trust);
        if (!trusted && raw != null && !"false".equals(trust)) {
            found.add(KEY_TRUST_CONTAINER, IssueCode.INVALID_BOOLEAN,
                    "'" + KEY_TRUST_CONTAINER + "' must be true or false: using false");
        }
        return trusted;
    }

    private static boolean isReadableHeader(String raw, String header, SettingsIssues found) {
        if (raw != null && header.isEmpty()) {
            // A key that is there with an empty value: no header is named, and the address of the peer is not meant.
            found.add(KEY_HEADER, IssueCode.INVALID_HEADER, "'" + KEY_HEADER + "' is empty: no address is known, so no"
                    + " address is allowed, until it is fixed. Leave the key out to read the address of the peer");
            return false;
        }
        if (header.isEmpty()) {
            return true;
        }
        if (!HEADER_NAME.matcher(header).matches()) {
            found.add(KEY_HEADER, IssueCode.INVALID_HEADER,
                    "'" + KEY_HEADER + "' is not the name of a header: no address is known, so no address"
                    + " is allowed, until it is fixed");
            return false;
        }
        if (HEADER_FORWARDED.equalsIgnoreCase(header)) {
            found.add(KEY_HEADER, IssueCode.UNREADABLE_HEADER, HEADER_NAMED + HEADER_FORWARDED + ", which the module cannot"
                    + " read: no address is known, so no address is allowed. Name a header that holds addresses only");
            return false;
        }
        return true;
    }

    private static int readPosition(String raw, String header, SettingsIssues found) {
        if (raw == null) {
            return LAST;
        }
        // An empty value is a position that cannot be read: only a missing key means last.
        String position = lowerCase(raw);
        if (header.isEmpty()) {
            found.add(KEY_POSITION, IssueCode.POSITION_IGNORED,
                    "'" + KEY_POSITION + "' is ignored: '" + KEY_HEADER + "' names no header");
            return LAST;
        }
        if (POSITION_FIRST.equals(position)) {
            return FROM_THE_START;
        }
        if (POSITION_LAST.equals(position)) {
            return LAST;
        }
        if (NUMBER.matcher(position).matches()) {
            int fromTheEnd = Integer.parseInt(position);
            if (fromTheEnd >= LAST && fromTheEnd <= MAX_FROM_THE_END) {
                return fromTheEnd;
            }
        }
        found.add(KEY_POSITION, IssueCode.INVALID_POSITION, "'" + KEY_POSITION + "' must be first, last, or a number from " + LAST + " to "
                + MAX_FROM_THE_END + " counted from the end: no address is known, so no address is allowed,"
                + " until it is fixed");
        return UNREADABLE;
    }

    private static String lowerCase(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    /**
     * @return the address of the client, or null when the module cannot know it. An address that
     *         is not known is never an allowed address.
     */
    public String resolve(HttpServletRequest request) {
        if (!readable) {
            return null;
        }
        boolean markedByContainer = Boolean.TRUE.equals(request.getAttribute(ATTR_TOMCAT_FORWARDED));
        boolean isLeftOverOfTheContainer = markedByContainer && headerOfTheContainer;
        if (header.isEmpty() || isLeftOverOfTheContainer) {
            // The address of a marked request is the one of the peer, or one that the peer wrote
            // in a header: nothing tells which. What the container left in its header is the part
            // that it did not trust.
            return markedByContainer && !trustContainerAddress ? null : request.getRemoteAddr();
        }
        List<String> addresses = addressesIn(request.getHeaders(header));
        return addresses.isEmpty() ? null : pick(addresses);
    }

    /**
     * A proxy can add its address to the line that the client sent, or add a line of its own.
     * Every line counts, in the order of the request.
     */
    private static List<String> addressesIn(Enumeration<String> lines) {
        if (lines == null || !lines.hasMoreElements()) {
            return Collections.emptyList();
        }
        List<String> addresses = new ArrayList<>();
        while (lines.hasMoreElements()) {
            String line = lines.nextElement();
            for (String address : (line == null ? "" : line).split(SEPARATOR, -1)) {
                addresses.add(address.trim());
            }
        }
        return addresses;
    }

    private String pick(List<String> addresses) {
        int index = fromTheEnd == FROM_THE_START ? 0 : addresses.size() - fromTheEnd;
        return index < 0 ? null : withoutPort(addresses.get(index));
    }

    /** Some proxies write {@code 198.51.100.7:51234} or {@code [2001:db8::7]:51234}. */
    private static String withoutPort(String address) {
        if (address.isEmpty()) {
            return null;
        }
        if (address.charAt(0) == '[') {
            int end = address.indexOf(']');
            return end > 1 ? address.substring(1, end) : null;
        }
        int colon = address.indexOf(':');
        boolean isIpv4WithPort = colon > 0 && colon == address.lastIndexOf(':') && address.indexOf('.') >= 0;
        return isIpv4WithPort ? address.substring(0, colon) : address;
    }

    /**
     * @param other another source
     * @return true if both read the same address of each request: both know no address, or both
     *         read the same header, at the same place, with the same trust in the container
     */
    public boolean readsTheSameAddressAs(ClientAddressSource other) {
        if (!readable || !other.readable) {
            return readable == other.readable;
        }
        return lowerCase(header).equals(lowerCase(other.header)) && fromTheEnd == other.fromTheEnd
                && trustContainerAddress == other.trustContainerAddress
                && headerOfTheContainer == other.headerOfTheContainer;
    }

    /** @return the name of the header that holds the address of the client, or an empty string */
    public String getHeader() {
        return header;
    }

    /** @return true if an address that the container read from a header is accepted */
    public boolean isTrustContainerAddress() {
        return trustContainerAddress;
    }

    /** @return where the address is read, in words for the operator */
    public String describe() {
        if (!readable) {
            return "no address, until the configuration is fixed";
        }
        if (header.isEmpty()) {
            return trustContainerAddress
                    ? "the address that the servlet container gives, which can come from a header"
                    : "the address of the peer";
        }
        String place = "the address " + fromTheEnd + " from the end";
        if (fromTheEnd == FROM_THE_START) {
            place = "the first address";
        } else if (fromTheEnd == LAST) {
            place = "the last address";
        }
        return place + " of the header " + header;
    }
}
