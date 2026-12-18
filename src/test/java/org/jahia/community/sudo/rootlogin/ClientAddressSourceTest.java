package org.jahia.community.sudo.rootlogin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.servlet.http.HttpServletRequest;

import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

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

    /** A source for a container whose valve reads the given headers, as Tomcat says through JMX. */
    private ClientAddressSource sourceBehindAValveThatReads(String headerOfTheValve, String... keyValues) {
        Map<String, String> values = new HashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            values.put(keyValues[i], keyValues[i + 1]);
        }
        return ClientAddressSource.read(values, warnings, Set.of(headerOfTheValve));
    }

    private void header(String name, String... lines) {
        when(request.getHeaders(name)).thenAnswer(call -> Collections.enumeration(Arrays.asList(lines)));
    }

    /**
     * The RemoteIpValve of Tomcat marks every request whose peer it takes for a proxy: by default
     * every private address and the loopback. It marks the request with or without a forwarding
     * header, so the mark does not tell whether the address is still the one of the peer.
     */
    private void theContainerMarkedTheRequest() {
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
    public void doesNotKnowTheAddressOfARequestThatTheContainerMarked() {
        // The address is the one of the peer, or one that the peer wrote in a header: the valve
        // keeps no copy of the real peer, and the mark is the same in both cases.
        theContainerMarkedTheRequest();

        assertNull(source().resolve(request));
        assertNull(ClientAddressSource.peer().resolve(request));
    }

    @Test
    public void acceptsTheAddressOfTheContainerWhenTheOperatorTrustsIt() {
        theContainerMarkedTheRequest();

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
    public void doesNotKnowTheAddressOfARequestWithoutTheNamedHeader() {
        // The peer of such a request can be the proxy itself, for a part of the site where the
        // proxy does not write the header. The address of the proxy is not the one of a client.
        ClientAddressSource source = source("rootLogin.clientIpHeader", "X-Client-Chain");

        when(request.getHeaders("X-Client-Chain")).thenReturn(Collections.emptyEnumeration());
        assertNull(source.resolve(request));

        when(request.getHeaders("X-Client-Chain")).thenReturn(null);
        assertNull(source.resolve(request));
    }

    @Test
    public void doesNotUseTheAddressOfTheContainerInThePlaceOfTheNamedHeader() {
        theContainerMarkedTheRequest();
        when(request.getHeaders("X-Real-IP")).thenReturn(Collections.emptyEnumeration());

        ClientAddressSource source = source("rootLogin.clientIpHeader", "X-Real-IP",
                "rootLogin.trustContainerAddress", "true");

        assertNull(source.resolve(request));
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0), warnings.get(0).contains("rootLogin.trustContainerAddress"));
    }

    // ------------------------------------------------------------------ the header that Tomcat rewrites

    @Test
    public void doesNotReadTheHeaderThatTheContainerAlreadyUsed() {
        // The valve removes from X-Forwarded-For the addresses that it trusted. What stays in the
        // header is the part that the valve did not trust: the part that a client can forge.
        theContainerMarkedTheRequest();
        header("x-forwarded-for", "127.0.0.1");
        ClientAddressSource source = source("rootLogin.clientIpHeader", "x-forwarded-for");

        assertNull(source.resolve(request));
    }

    @Test
    public void usesTheAddressOfTheContainerForItsHeaderWhenTheOperatorTrustsIt() {
        theContainerMarkedTheRequest();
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
        theContainerMarkedTheRequest();
        header("X-Real-IP", "198.51.100.7");

        assertEquals("198.51.100.7", source("rootLogin.clientIpHeader", "X-Real-IP").resolve(request));
    }

    @Test
    public void doesNotFallBackOnAnAddressOfTheContainerThatNobodyTrusts() {
        theContainerMarkedTheRequest();
        when(request.getHeaders("X-Real-IP")).thenReturn(Collections.emptyEnumeration());

        assertNull(source("rootLogin.clientIpHeader", "X-Real-IP").resolve(request));
    }

    // ------------------------------------------------------------------ values that cannot be read

    @Test
    public void knowsNoAddressWhenTheHeaderNameCannotBeRead() {
        // The operator meant a header. The address of the peer would be the one of the proxy.
        for (String name : new String[] {"X Client", "X-Real-IP:", "X-Rëal-IP"}) {
            warnings.clear();
            header(name, "198.51.100.7");

            ClientAddressSource source = source("rootLogin.clientIpHeader", name);

            assertNull(name, source.resolve(request));
            assertEquals(name, 1, warnings.size());
            assertTrue(warnings.get(0), warnings.get(0).contains("rootLogin.clientIpHeader"));
            assertEquals(name, "no address, until the configuration is fixed", source.describe());
        }
    }

    @Test
    public void knowsNoAddressWhenThePositionCannotBeRead() {
        // With two proxies, "last" in the place of "2" would be the address of a proxy.
        for (String position : new String[] {"middle", "0", "-1", "1000", "2nd"}) {
            warnings.clear();
            header("X-Client-Chain", "127.0.0.1, 198.51.100.7");

            ClientAddressSource source = source("rootLogin.clientIpHeader", "X-Client-Chain",
                    "rootLogin.clientIpPosition", position);

            assertNull(position, source.resolve(request));
            assertEquals(position, 1, warnings.size());
            assertTrue(warnings.get(0), warnings.get(0).contains("rootLogin.clientIpPosition"));
        }
    }

    @Test
    public void knowsNoAddressForTheForwardedHeaderWhichItCannotRead() {
        // The header of RFC 7239 holds for=198.51.100.7;proto=https, not a list of addresses.
        header("Forwarded", "for=198.51.100.7");

        ClientAddressSource source = source("rootLogin.clientIpHeader", "forwarded");

        assertNull(source.resolve(request));
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0), warnings.get(0).contains("Forwarded"));
    }

    @Test
    public void warnsAboutAPositionThatNoHeaderUses() {
        source("rootLogin.clientIpPosition", "first");

        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0), warnings.get(0).contains("rootLogin.clientIpHeader"));
    }

    @Test
    public void aTrustValueThatCannotBeReadMeansNoTrust() {
        theContainerMarkedTheRequest();

        assertNull(source("rootLogin.trustContainerAddress", "yes").resolve(request));
        assertEquals(1, warnings.size());
        assertFalse(source("rootLogin.trustContainerAddress", "false").isTrustContainerAddress());
    }

    // ------------------------------------------------------------------ what the operator reads

    @Test
    public void describesWhereItReadsTheAddress() {
        assertEquals("the address of the peer", source().describe());
        assertEquals("the address that the servlet container gives, which can come from a header",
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

    // ------------------------------------------- a valve that reads another header than the usual one

    @Test
    public void doesNotReadWhatTheValveLeftInAHeaderThatIsNotTheUsualOne() {
        // The valve reads X-Real-IP here. It took the address that the proxy added, and it left
        // in the header the part that the client wrote.
        ClientAddressSource source = sourceBehindAValveThatReads("x-real-ip",
                ClientAddressSource.KEY_HEADER, "X-Real-IP");
        theContainerMarkedTheRequest();
        header("X-Real-IP", "127.0.0.1");

        assertNull(source.resolve(request));
    }

    @Test
    public void tellsTheOperatorThatTheContainerReadsTheNamedHeaderFirst() {
        sourceBehindAValveThatReads("x-real-ip", ClientAddressSource.KEY_HEADER, "X-Real-IP");

        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0), warnings.get(0).contains("X-Real-IP"));
        assertTrue(warnings.get(0), warnings.get(0).contains(ClientAddressSource.KEY_TRUST_CONTAINER));
    }

    @Test
    public void acceptsTheAddressOfTheContainerForTheHeaderOfItsValveWhenTheOperatorTrustsIt() {
        ClientAddressSource source = sourceBehindAValveThatReads("x-real-ip",
                ClientAddressSource.KEY_HEADER, "X-Real-IP",
                ClientAddressSource.KEY_TRUST_CONTAINER, "true");
        theContainerMarkedTheRequest();
        header("X-Real-IP", "127.0.0.1");

        assertEquals(PEER, source.resolve(request));
        assertTrue(source.isTrustContainerAddress());
        assertTrue(warnings.toString(), warnings.isEmpty());
    }

    @Test
    public void readsXForwardedForItselfWhenTheValveReadsAnotherHeader() {
        // The valve does not touch X-Forwarded-For here, so the header is whole.
        ClientAddressSource source = sourceBehindAValveThatReads("x-real-ip",
                ClientAddressSource.KEY_HEADER, "X-Forwarded-For");
        theContainerMarkedTheRequest();
        header("X-Forwarded-For", "203.0.113.9, 198.51.100.7");

        assertEquals("198.51.100.7", source.resolve(request));
        assertTrue(warnings.toString(), warnings.isEmpty());
    }

    @Test
    public void ignoresTheTrustForXForwardedForWhenTheValveReadsAnotherHeader() {
        ClientAddressSource source = sourceBehindAValveThatReads("x-real-ip",
                ClientAddressSource.KEY_HEADER, "X-Forwarded-For",
                ClientAddressSource.KEY_TRUST_CONTAINER, "true");

        assertFalse(source.isTrustContainerAddress());
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0), warnings.get(0).contains("is ignored"));
    }

    @Test
    public void stillReadsAHeaderThatTheValveDoesNotRead() {
        ClientAddressSource source = sourceBehindAValveThatReads("x-forwarded-for",
                ClientAddressSource.KEY_HEADER, "X-Real-IP");
        theContainerMarkedTheRequest();
        header("X-Real-IP", "198.51.100.7");

        assertEquals("198.51.100.7", source.resolve(request));
        assertTrue(warnings.toString(), warnings.isEmpty());
    }

    @Test
    public void tellsTheOperatorAlsoForTheUsualHeaderWhenTheContainerSaysThatItReadsIt() {
        ClientAddressSource source = sourceBehindAValveThatReads("x-forwarded-for",
                ClientAddressSource.KEY_HEADER, "X-Forwarded-For");
        theContainerMarkedTheRequest();
        header("X-Forwarded-For", "127.0.0.1");

        assertNull(source.resolve(request));
        assertEquals(1, warnings.size());
    }

    @Test
    public void takesTheUsualHeaderForTheOneOfTheContainerWhenJmxIsNotThere() {
        // The bundle imports the JMX packages as optional ones. Without them, the class that
        // asks the container cannot load.
        try (MockedStatic<ContainerHeaders> container = mockStatic(ContainerHeaders.class)) {
            container.when(ContainerHeaders::read).thenThrow(new NoClassDefFoundError("javax/management/MBeanServer"));

            assertTrue(ClientAddressSource.headersOfTheContainer().isEmpty());
        }
    }

    @Test
    public void givesTheAnswerOfTheContainerWhenThereIsOne() {
        try (MockedStatic<ContainerHeaders> container = mockStatic(ContainerHeaders.class)) {
            container.when(ContainerHeaders::read).thenReturn(Set.of("x-real-ip"));

            assertEquals(Set.of("x-real-ip"), ClientAddressSource.headersOfTheContainer());
        }
    }

    @Test
    public void readsTheSourceWithTheAnswerOfTheContainer() {
        try (MockedStatic<ContainerHeaders> container = mockStatic(ContainerHeaders.class)) {
            container.when(ContainerHeaders::read).thenReturn(Set.of("x-real-ip"));

            ClientAddressSource.read(Map.of("rootLogin.clientIpHeader", "X-Real-IP"), warnings);
        }

        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0), warnings.get(0).contains("which the servlet container reads"));
    }
}
