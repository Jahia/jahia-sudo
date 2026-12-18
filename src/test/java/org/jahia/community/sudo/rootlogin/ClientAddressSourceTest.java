package org.jahia.community.sudo.rootlogin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.servlet.http.HttpServletRequest;

import org.junit.Before;
import org.junit.Test;

public class ClientAddressSourceTest {

    private static final String PEER = "10.0.0.5";
    private static final String TOMCAT_FORWARDED = "org.apache.tomcat.request.forwarded";

    private HttpServletRequest request;
    private List<String> warnings;

    @Before
    public void setUp() {
        request = mock(HttpServletRequest.class);
        when(request.getRemoteAddr()).thenReturn(PEER);
        warnings = new ArrayList<>();
    }

    private ClientAddressSource source(String... keyValues) {
        Map<String, String> values = new HashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            values.put(keyValues[i], keyValues[i + 1]);
        }
        return ClientAddressSource.read(values, warnings);
    }

    private void header(String name, String... lines) {
        when(request.getHeaders(name)).thenAnswer(call -> Collections.enumeration(Arrays.asList(lines)));
    }

    private void theContainerReplacedTheAddress() {
        when(request.getAttribute(TOMCAT_FORWARDED)).thenReturn(Boolean.TRUE);
    }

    // ------------------------------------------------------------------ no header: the peer

    @Test
    public void readsTheAddressOfThePeerByDefault() {
        header("X-Forwarded-For", "127.0.0.1");

        assertEquals(PEER, source().resolve(request));
        assertEquals(PEER, ClientAddressSource.peer().resolve(request));
        assertTrue(warnings.isEmpty());
    }

    @Test
    public void doesNotKnowTheAddressWhenTheContainerTookItFromAHeader() {
        // The RemoteIpValve of Tomcat keeps no copy of the real peer.
        theContainerReplacedTheAddress();

        assertNull(source().resolve(request));
    }

    @Test
    public void acceptsTheAddressOfTheContainerWhenTheOperatorTrustsIt() {
        theContainerReplacedTheAddress();

        assertEquals(PEER, source("rootLogin.trustContainerAddress", "true").resolve(request));
    }

    // ------------------------------------------------------------------ a header, and where to look

    @Test
    public void readsTheLastAddressOfTheHeaderByDefault() {
        // The last address is the one that the nearest proxy wrote: a client cannot forge it.
        header("X-Client-Chain", "127.0.0.1, 198.51.100.7");

        assertEquals("198.51.100.7", source("rootLogin.clientIpHeader", "X-Client-Chain").resolve(request));
    }

    @Test
    public void readsTheFirstAddressWhenTheOperatorAsksForIt() {
        header("X-Client-Chain", "198.51.100.7, 10.0.0.1");

        assertEquals("198.51.100.7", source("rootLogin.clientIpHeader", "X-Client-Chain",
                "rootLogin.clientIpPosition", " First ").resolve(request));
    }

    @Test
    public void countsFromTheEndWhenSeveralProxiesEachAddAnAddress() {
        header("X-Client-Chain", "127.0.0.1, 198.51.100.7, 203.0.113.9");
        ClientAddressSource second = source("rootLogin.clientIpHeader", "X-Client-Chain",
                "rootLogin.clientIpPosition", "2");

        assertEquals("198.51.100.7", second.resolve(request));
        assertEquals("203.0.113.9", source("rootLogin.clientIpHeader", "X-Client-Chain",
                "rootLogin.clientIpPosition", "1").resolve(request));
    }

    @Test
    public void doesNotKnowTheAddressWhenTheHeaderHasFewerAddressesThanThePosition() {
        header("X-Client-Chain", "198.51.100.7");

        assertNull(source("rootLogin.clientIpHeader", "X-Client-Chain", "rootLogin.clientIpPosition", "2")
                .resolve(request));
    }

    @Test
    public void readsEveryLineOfTheHeaderBecauseAProxyCanAddALine() {
        // HAProxy adds its own line after the one of the client. Reading only the first line
        // would read what the client sent.
        header("X-Client-Chain", "127.0.0.1", "198.51.100.7");

        assertEquals("198.51.100.7", source("rootLogin.clientIpHeader", "X-Client-Chain").resolve(request));
    }

    @Test
    public void removesThePortThatSomeProxiesAdd() {
        ClientAddressSource source = source("rootLogin.clientIpHeader", "X-Client-Chain");

        header("X-Client-Chain", "198.51.100.7:51234");
        assertEquals("198.51.100.7", source.resolve(request));

        header("X-Client-Chain", "[2001:db8::7]:51234");
        assertEquals("2001:db8::7", source.resolve(request));

        header("X-Client-Chain", "2001:db8::7");
        assertEquals("2001:db8::7", source.resolve(request));
    }

    @Test
    public void doesNotKnowTheAddressWhenTheChosenPlaceIsEmptyOrBroken() {
        ClientAddressSource source = source("rootLogin.clientIpHeader", "X-Client-Chain");

        header("X-Client-Chain", "198.51.100.7, ");
        assertNull(source.resolve(request));

        header("X-Client-Chain", "");
        assertNull(source.resolve(request));

        header("X-Client-Chain", "[2001:db8::7");
        assertNull(source.resolve(request));
    }

    @Test
    public void usesTheAddressOfThePeerForARequestWithoutTheHeader() {
        // A script on the server that calls Jahia directly, not through the proxy.
        ClientAddressSource source = source("rootLogin.clientIpHeader", "X-Client-Chain");

        when(request.getHeaders("X-Client-Chain")).thenReturn(Collections.emptyEnumeration());
        assertEquals(PEER, source.resolve(request));

        when(request.getHeaders("X-Client-Chain")).thenReturn(null);
        assertEquals(PEER, source.resolve(request));
    }

    // ------------------------------------------------------------------ the header that Tomcat rewrites

    @Test
    public void doesNotReadTheHeaderThatTheContainerAlreadyUsed() {
        // The valve removes from X-Forwarded-For the addresses that it trusted. What stays in the
        // header is the part that the valve did not trust: the part that a client can forge.
        theContainerReplacedTheAddress();
        header("x-forwarded-for", "127.0.0.1");
        ClientAddressSource source = source("rootLogin.clientIpHeader", "x-forwarded-for");

        assertNull(source.resolve(request));
    }

    @Test
    public void usesTheAddressOfTheContainerForItsHeaderWhenTheOperatorTrustsIt() {
        theContainerReplacedTheAddress();
        header("X-Forwarded-For", "127.0.0.1");
        ClientAddressSource source = source("rootLogin.clientIpHeader", "X-Forwarded-For",
                "rootLogin.trustContainerAddress", "true");

        assertEquals(PEER, source.resolve(request));
    }

    @Test
    public void readsTheHeaderOfTheContainerWhenTheContainerDidNotUseIt() {
        // No valve, or a peer that the valve does not trust: the header is whole.
        header("X-Forwarded-For", "127.0.0.1, 198.51.100.7");

        assertEquals("198.51.100.7", source("rootLogin.clientIpHeader", "X-Forwarded-For").resolve(request));
    }

    @Test
    public void stillReadsAnotherHeaderWhenTheContainerReplacedTheAddress() {
        // The valve does not touch a header of the proxy such as X-Real-IP.
        theContainerReplacedTheAddress();
        header("X-Real-IP", "198.51.100.7");

        assertEquals("198.51.100.7", source("rootLogin.clientIpHeader", "X-Real-IP").resolve(request));
    }

    @Test
    public void doesNotFallBackOnAnAddressOfTheContainerThatNobodyTrusts() {
        theContainerReplacedTheAddress();
        when(request.getHeaders("X-Real-IP")).thenReturn(Collections.emptyEnumeration());

        assertNull(source("rootLogin.clientIpHeader", "X-Real-IP").resolve(request));
    }

    // ------------------------------------------------------------------ values that cannot be read

    @Test
    public void ignoresAHeaderNameThatIsNotOne() {
        header("X Client", "198.51.100.7");

        ClientAddressSource source = source("rootLogin.clientIpHeader", "X Client");

        assertEquals(PEER, source.resolve(request));
        assertEquals("", source.getHeader());
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0), warnings.get(0).contains("rootLogin.clientIpHeader"));
    }

    @Test
    public void fallsBackOnTheLastAddressWhenThePositionCannotBeRead() {
        // The last address is the one that is the hardest to forge.
        for (String position : new String[] {"middle", "0", "-1", "1000", "2nd"}) {
            warnings.clear();
            header("X-Client-Chain", "127.0.0.1, 198.51.100.7");

            ClientAddressSource source = source("rootLogin.clientIpHeader", "X-Client-Chain",
                    "rootLogin.clientIpPosition", position);

            assertEquals(position, "198.51.100.7", source.resolve(request));
            assertEquals(position, 1, warnings.size());
            assertTrue(warnings.get(0), warnings.get(0).contains("rootLogin.clientIpPosition"));
        }
    }

    @Test
    public void warnsAboutAPositionThatNoHeaderUses() {
        source("rootLogin.clientIpPosition", "first");

        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0), warnings.get(0).contains("rootLogin.clientIpHeader"));
    }

    @Test
    public void aTrustValueThatCannotBeReadMeansNoTrust() {
        theContainerReplacedTheAddress();

        assertNull(source("rootLogin.trustContainerAddress", "yes").resolve(request));
        assertEquals(1, warnings.size());
        assertFalse(source("rootLogin.trustContainerAddress", "false").isTrustContainerAddress());
    }

    // ------------------------------------------------------------------ what the operator reads

    @Test
    public void describesWhereItReadsTheAddress() {
        assertEquals("the address of the peer", source().describe());
        assertEquals("the address of the peer, or the address that the container read from a header",
                source("rootLogin.trustContainerAddress", "true").describe());
        assertEquals("the last address of the header X-Client-Chain",
                source("rootLogin.clientIpHeader", "X-Client-Chain").describe());
        assertEquals("the last address of the header X-Client-Chain",
                source("rootLogin.clientIpHeader", "X-Client-Chain", "rootLogin.clientIpPosition", "1").describe());
        assertEquals("the first address of the header X-Client-Chain",
                source("rootLogin.clientIpHeader", "X-Client-Chain", "rootLogin.clientIpPosition", "first")
                        .describe());
        assertEquals("the address 3 from the end of the header X-Client-Chain",
                source("rootLogin.clientIpHeader", "X-Client-Chain", "rootLogin.clientIpPosition", "3").describe());
    }
}
