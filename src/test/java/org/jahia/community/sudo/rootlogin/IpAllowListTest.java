package org.jahia.community.sudo.rootlogin;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class IpAllowListTest {

    private static IpAllowList list(String raw) {
        return IpAllowList.parse(raw, new ArrayList<>());
    }

    @Test
    public void anEmptyListMatchesNothing() {
        assertTrue(IpAllowList.empty().isEmpty());
        assertTrue(list(null).isEmpty());
        assertTrue(list("  ").isEmpty());
        assertFalse(list("").matches("127.0.0.1"));
    }

    @Test
    public void matchesAnExactIpv4Address() {
        IpAllowList list = list("192.0.2.10, 127.0.0.1");

        assertTrue(list.matches("192.0.2.10"));
        assertTrue(list.matches("127.0.0.1"));
        assertFalse(list.matches("192.0.2.11"));
    }

    @Test
    public void matchesAnIpv4Block() {
        IpAllowList list = list("10.20.0.0/16");

        assertTrue(list.matches("10.20.0.1"));
        assertTrue(list.matches("10.20.255.255"));
        assertFalse(list.matches("10.21.0.1"));
    }

    @Test
    public void matchesABlockWhosePrefixIsNotAMultipleOfEight() {
        IpAllowList list = list("192.0.2.128/25");

        assertTrue(list.matches("192.0.2.129"));
        assertFalse(list.matches("192.0.2.127"));
    }

    @Test
    public void matchesIpv6AddressesAndBlocks() {
        IpAllowList list = list("::1, 2001:db8::/32");

        assertTrue(list.matches("::1"));
        assertTrue(list.matches("0:0:0:0:0:0:0:1"));
        assertTrue(list.matches("2001:db8:1234::5"));
        assertFalse(list.matches("2001:db9::1"));
    }

    @Test
    public void ignoresTheZoneOfAClientAddress() {
        assertTrue(list("::1").matches("0:0:0:0:0:0:0:1%0"));
    }

    @Test
    public void anIpv4AddressWrittenInsideIpv6IsTheSameAddress() {
        assertTrue(list("192.0.2.10").matches("::ffff:192.0.2.10"));
        assertTrue(list("::ffff:192.0.2.10").matches("192.0.2.10"));
    }

    @Test
    public void neverMatchesAcrossAddressFamilies() {
        assertFalse(list("10.0.0.0/8").matches("::1"));
        assertFalse(list("::/0").matches("10.0.0.1"));
    }

    @Test
    public void neverMatchesSomethingThatIsNotAnAddress() {
        IpAllowList list = list("127.0.0.1, ::1");

        assertFalse(list.matches(null));
        assertFalse(list.matches(""));
        assertFalse("a host name must not be resolved", list.matches("localhost"));
        assertFalse(list.matches("127.0.0.1.evil.example"));
        assertFalse(list.matches("999.0.0.1"));
        assertFalse(list.matches("127.1"));
        assertFalse(list.matches("12:34"));
    }

    @Test
    public void dropsInvalidEntriesAndTellsTheOperator() {
        List<String> warnings = new ArrayList<>();

        IpAllowList list = IpAllowList.parse("127.0.0.1, localhost, 10.0.0.0/33, 300.1.1.1, ::1/129, 10.0.0.0/x, /8",
                warnings);

        assertEquals(1, list.getEntries().size());
        assertEquals("127.0.0.1", list.getEntries().get(0));
        assertEquals(6, warnings.size());
    }

    @Test
    public void warnsAboutABlockThatMatchesEveryAddress() {
        List<String> warnings = new ArrayList<>();

        IpAllowList list = IpAllowList.parse("0.0.0.0/0", warnings);

        assertTrue(list.matches("203.0.113.7"));
        assertEquals(1, warnings.size());
    }

    @Test(expected = UnsupportedOperationException.class)
    public void theEntriesCannotBeModified() {
        list("127.0.0.1").getEntries().add("10.0.0.1");
    }
}
