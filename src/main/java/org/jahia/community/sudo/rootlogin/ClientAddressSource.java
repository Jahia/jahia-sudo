package org.jahia.community.sudo.rootlogin;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import javax.servlet.http.HttpServletRequest;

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
 * The RemoteIpValve of Tomcat is a third party in this. It takes the address from
 * {@code X-Forwarded-For} before any module runs, replaces the address of the peer with it, and
 * leaves in the header only the addresses that it did not trust. The module then knows neither
 * the real peer nor the whole header. It refuses to guess: the address is unknown, unless the
 * operator says that the address of the container can be trusted.
 */
public final class ClientAddressSource {

    static final String KEY_HEADER = "rootLogin.clientIpHeader";
    static final String KEY_POSITION = "rootLogin.clientIpPosition";
    static final String KEY_TRUST_CONTAINER = "rootLogin.trustContainerAddress";

    /**
     * Set by the RemoteIpValve of Tomcat when it replaced the address of the peer with the one of
     * a forwarding header. Named here, with no dependency on Tomcat.
     */
    static final String ATTR_TOMCAT_FORWARDED = "org.apache.tomcat.request.forwarded";
    /** The header that the RemoteIpValve of Tomcat reads and rewrites, unless it is configured otherwise. */
    private static final String HEADER_OF_THE_CONTAINER = "X-Forwarded-For";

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
    private static final ClientAddressSource PEER = new ClientAddressSource("", LAST, false);

    private final String header;
    private final int fromTheEnd;
    private final boolean trustContainerAddress;

    private ClientAddressSource(String header, int fromTheEnd, boolean trustContainerAddress) {
        this.header = header;
        this.fromTheEnd = fromTheEnd;
        this.trustContainerAddress = trustContainerAddress;
    }

    /** @return the source that reads the address of the peer and trusts nothing else */
    public static ClientAddressSource peer() {
        return PEER;
    }

    /**
     * Reads the source. A value that cannot be read never widens the trust: no header, the last
     * address, no trust in the container.
     *
     * @param values   the properties of the configuration, trimmed
     * @param warnings receives what the operator should fix
     */
    public static ClientAddressSource read(Map<String, String> values, List<String> warnings) {
        String header = readHeader(values.get(KEY_HEADER), warnings);
        int fromTheEnd = readPosition(values.get(KEY_POSITION), header, warnings);
        String trust = lowerCase(values.get(KEY_TRUST_CONTAINER));
        boolean trustContainerAddress = "true".equals(trust);
        if (!trustContainerAddress && !trust.isEmpty() && !"false".equals(trust)) {
            warnings.add("'" + KEY_TRUST_CONTAINER + "' must be true or false: using false");
        }
        if (header.isEmpty() && !trustContainerAddress) {
            return PEER;
        }
        return new ClientAddressSource(header, fromTheEnd, trustContainerAddress);
    }

    private static String readHeader(String raw, List<String> warnings) {
        String header = raw == null ? "" : raw.trim();
        if (header.isEmpty() || HEADER_NAME.matcher(header).matches()) {
            return header;
        }
        warnings.add("'" + KEY_HEADER + "' is not the name of a header: the address of the peer is used");
        return "";
    }

    private static int readPosition(String raw, String header, List<String> warnings) {
        String position = lowerCase(raw);
        if (position.isEmpty()) {
            return LAST;
        }
        if (header.isEmpty()) {
            warnings.add("'" + KEY_POSITION + "' is ignored: '" + KEY_HEADER + "' names no header");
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
        warnings.add("'" + KEY_POSITION + "' must be first, last, or a number from " + LAST + " to "
                + MAX_FROM_THE_END + " counted from the end: using last");
        return LAST;
    }

    private static String lowerCase(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    /**
     * @return the address of the client, or null when the module cannot know it. An address that
     *         is not known is never an allowed address.
     */
    public String resolve(HttpServletRequest request) {
        boolean replacedByContainer = Boolean.TRUE.equals(request.getAttribute(ATTR_TOMCAT_FORWARDED));
        if (!header.isEmpty() && !(replacedByContainer && HEADER_OF_THE_CONTAINER.equalsIgnoreCase(header))) {
            List<String> addresses = addressesIn(request.getHeaders(header));
            if (!addresses.isEmpty()) {
                return pick(addresses);
            }
        }
        // No header to read: the request did not come through the proxy, or the container
        // already used the header.
        if (replacedByContainer && !trustContainerAddress) {
            return null;
        }
        return request.getRemoteAddr();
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
        if (header.isEmpty()) {
            return trustContainerAddress
                    ? "the address of the peer, or the address that the container read from a header"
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
