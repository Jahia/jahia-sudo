package org.jahia.community.sudo.admin;

import org.junit.Test;

import java.util.Hashtable;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

public class ConfigPropertiesTest {

    private static final String FILE_KEY = "felix.fileinstall.filename";
    private static final String FILE = "file:/var/jahia/karaf/etc/org.jahia.community.sudo.cfg";

    private static Map<String, String> of(String... keysAndValues) {
        Map<String, String> map = new TreeMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put(keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    @Test
    public void keepsOnlyTheKeysThatTheModuleReadsAlsoAnEmptyOne() {
        Map<String, String> known = ConfigProperties.known(of("enabled", " true ", "e2e.update", "1",
                FILE_KEY, FILE, "rule.a.users", "bob", "rootLogin.allowedIps", " "));

        assertEquals(of("enabled", "true", "rule.a.users", "bob", "rootLogin.allowedIps", ""), known);
    }

    @Test
    public void theRevisionFollowsTheKeysThatTheModuleReadsOnly() {
        String revision = ConfigProperties.revision(of("enabled", "true", "elevation.durationSeconds", "900"));

        assertEquals(revision, ConfigProperties.revision(of("enabled", " true", "elevation.durationSeconds", "900",
                "e2e.update", "42", FILE_KEY, FILE, "service.pid", "x")));
        assertNotEquals(revision, ConfigProperties.revision(of("enabled", "true", "elevation.durationSeconds", "600")));
        assertEquals("a SHA-256 in hexadecimal", 64, revision.length());
    }

    @Test
    public void anEmptyKeyDoesNotHaveTheRevisionOfAMissingKey() {
        // The module refuses an empty value and uses the default of a missing key: they differ.
        assertNotEquals(ConfigProperties.revision(of("enabled", "true")),
                ConfigProperties.revision(of("enabled", "true", "rootLogin.clientIpHeader", "")));
    }

    @Test
    public void readsTheDictionaryOfAConfiguration() {
        Hashtable<String, Object> dictionary = new Hashtable<>();
        dictionary.put("elevation.maxAttempts", 3);
        dictionary.put("enabled", "true");

        assertEquals(of("elevation.maxAttempts", "3", "enabled", "true"), ConfigProperties.fromDictionary(dictionary));
        assertTrue(ConfigProperties.fromDictionary(null).isEmpty());
    }

    @Test
    public void aSaveKeepsTheFileOfTheConfigurationAndTheKeysThatTheModuleDoesNotKnow() {
        Map<String, String> merged = ConfigProperties.merge(
                of(FILE_KEY, FILE, "service.pid", "org.jahia.community.sudo", "custom.key", "kept", "enabled", "true"),
                of("enabled", "false"));

        assertEquals(of(FILE_KEY, FILE, "custom.key", "kept", "enabled", "false"), merged);
    }

    @Test
    public void aSaveRemovesTheKeysOfARuleThatTheFormRemoved() {
        Map<String, String> merged = ConfigProperties.merge(
                of("rule.old.users", "bob", "rule.old.target", "root", "rule.kept.users", "ann"),
                of("rule.kept.users", "ann, eve"));

        assertEquals(of("rule.kept.users", "ann, eve"), merged);
    }

    @Test
    public void aSaveDoesNotAddAKeyWithItsDefaultValue() {
        Map<String, String> merged = ConfigProperties.merge(of("enabled", "true"),
                of("enabled", "true", "rootLogin.clientIpHeader", "", "rootLogin.trustContainerAddress", "false",
                        "notification.configChange", "true", "elevation.durationSeconds", "600"));

        assertEquals(of("enabled", "true", "elevation.durationSeconds", "600"), merged);
    }

    @Test
    public void aSaveRemovesAKeyThatTheFormLeavesEmptySoThatTheModuleUsesItsDefault() {
        Map<String, String> merged = ConfigProperties.merge(
                of("rootLogin.allowedIps", "10.0.0.1", "rootLogin.clientIpHeader", "", "custom.key", ""),
                of("enabled", "false"));

        assertEquals(of("enabled", "false", "custom.key", ""), merged);
        assertFalse(ConfigProperties.known(merged).containsKey("rootLogin.allowedIps"));
    }

    @Test
    public void aSaveKeepsTheTextOfAValueThatTheFormDidNotChange() {
        Map<String, String> merged = ConfigProperties.merge(
                of("rule.ops.users", "alice,bob", "rootLogin.allowedIps", "10.0.0.1 ,10.0.0.2", "enabled", "TRUE",
                        "rule.ops.target", " svc "),
                of("rule.ops.users", "alice, bob", "rootLogin.allowedIps", "10.0.0.1, 10.0.0.2", "enabled", "true",
                        "rule.ops.target", "svc"));

        assertEquals(of("rule.ops.users", "alice,bob", "rootLogin.allowedIps", "10.0.0.1 ,10.0.0.2", "enabled", "TRUE",
                "rule.ops.target", " svc "), merged);
    }

    @Test
    public void aSaveWritesTheValueOfTheFormWhenItChanged() {
        Map<String, String> merged = ConfigProperties.merge(of("rule.ops.users", "alice,bob"),
                of("rule.ops.users", "alice"));

        assertEquals(of("rule.ops.users", "alice"), merged);
    }
}
