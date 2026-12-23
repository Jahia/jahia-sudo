package org.jahia.community.sudo.rootlogin;

import org.junit.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class RootLoginSettingsTest {

    private static RootLoginSettings deniedWith(String allowedIps) {
        Map<String, String> values = new HashMap<>();
        values.put(RootLoginSettings.KEY_MODE, "deny");
        if (allowedIps != null) {
            values.put(RootLoginSettings.KEY_ALLOWED_IPS, allowedIps);
        }
        return RootLoginSettings.read(values, true, new ArrayList<>());
    }

    @Test
    public void denyWithNoAllowedAddressOpensWhileTheNodeIsUnavailable() {
        RootLoginSettings settings = deniedWith(null);

        assertTrue(settings.opensWhileUnavailable());
        assertEquals("open-while-unavailable", settings.whileUnavailable());
    }

    @Test
    public void denyWithAnAllowedAddressIsKeptWhileTheNodeIsUnavailable() {
        RootLoginSettings settings = deniedWith("10.0.0.1");

        assertFalse(settings.opensWhileUnavailable());
        assertEquals("deny-kept", settings.whileUnavailable());
    }

    @Test
    public void anAllowListOfEntriesThatTheModuleRefusesKeepsDenyWhileTheNodeIsUnavailable() {
        // In the normal state such a list allows no address: an unavailable node keeps that.
        for (String refused : new String[] {"10.0.0.300", "10.0.0.300, not-an-address", "", " , ", "${env:IPS}"}) {
            RootLoginSettings settings = deniedWith(refused);

            assertTrue("no usable entry: '" + refused + "'", settings.getAllowedIps().isEmpty());
            assertFalse("deny is kept: '" + refused + "'", settings.opensWhileUnavailable());
            assertEquals("deny-kept", settings.whileUnavailable());
            assertFalse("no address matches: '" + refused + "'", settings.getAllowedIps().matches("10.0.0.1"));
        }
    }

    @Test
    public void allowIsAllowedInEveryState() {
        Map<String, String> values = new HashMap<>();
        values.put(RootLoginSettings.KEY_ALLOWED_IPS, "10.0.0.300");

        assertEquals("allowed", RootLoginSettings.read(values, true, new ArrayList<>()).whileUnavailable());
    }
}
