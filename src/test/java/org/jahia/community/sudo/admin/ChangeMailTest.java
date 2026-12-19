package org.jahia.community.sudo.admin;

import org.junit.Test;

import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ChangeMailTest {

    private static final long TIME = 1_800_000_000_000L;
    private static final ServerIdentity SERVER = new ServerIdentity("jahia-01.example", null);

    private static ConfigChange change(Map<String, String> before, Map<String, String> after,
            ConfigChange.Origin origin, String user) {
        return ConfigChange.of(before, after, origin, user, TIME);
    }

    @Test
    public void namesTheServerTheTimeTheOriginAndEachChangedKey() {
        String body = ChangeMail.body(change(Map.of("elevation.durationSeconds", "900"),
                Map.of("elevation.durationSeconds", "600", "rule.a.users", "bob"), ConfigChange.Origin.PAGE, "alice"),
                SERVER);

        assertTrue(body, body.contains("Server: jahia-01.example\n"));
        assertFalse("no cluster on this server", body.contains("Cluster node"));
        assertTrue(body, body.contains("Time: 2027-01-15T08:00:00Z (UTC)\n"));
        assertTrue(body, body.contains("Origin: page of the administration, saved by alice\n"));
        assertTrue(body, body.contains("- elevation.durationSeconds: 900 -> 600\n"));
        assertTrue(body, body.contains("- rule.a.users: (not set: the module uses its default, no user) -> bob\n"));
        assertTrue(body, body.contains("This change ended every elevation."));
    }

    @Test
    public void namesTheNodeOfTheCluster() {
        String body = ChangeMail.body(change(Map.of(), Map.of("enabled", "false"), ConfigChange.Origin.FILE, null),
                new ServerIdentity("host", "node-2"));

        assertTrue(body, body.contains("Cluster node: node-2\n"));
    }

    @Test
    public void aChangeOfTheFileHasNoKnownAuthor() {
        String body = ChangeMail.body(change(Map.of("enabled", "true"), Map.of("enabled", "false"),
                ConfigChange.Origin.FILE, "ignored"), SERVER);

        assertTrue(body, body.contains("Origin: file, author unknown\n"));
        assertFalse(body, body.contains("ignored"));
        assertTrue(body, body.contains("- enabled: true -> false\n"));
    }

    @Test
    public void aValueCannotAddALineToTheMail() {
        String body = ChangeMail.body(change(Map.of(), Map.of("rule.a.users", "bob\r\nOrigin: forged\u2028x"),
                ConfigChange.Origin.PAGE, "eve\nTime: never"), SERVER);

        assertFalse(body, body.contains("\nOrigin: forged"));
        assertFalse(body, body.contains("\nTime: never"));
        assertFalse(body, body.contains("\r"));
        assertTrue(body, body.contains("- rule.a.users: (not set: the module uses its default, no user) -> bob  Origin: forged x\n"));
        assertTrue(body, body.contains("saved by eve Time: never\n"));
    }

    @Test
    public void theSubjectIsFixed() {
        assertEquals("Jahia: the configuration of the Sudo module changed", ChangeMail.SUBJECT);
    }

    @Test
    public void saysWhenTheMailIsTheLastOne() {
        String body = ChangeMail.body(change(Map.of(), Map.of("notification.configChange", "false"),
                ConfigChange.Origin.PAGE, "alice"), SERVER);

        assertTrue(body, body.contains("this is the last mail about a change"));
        assertTrue(body, body.contains("- notification.configChange: (not set: the module uses its default, true) -> false\n"));
    }

    @Test
    public void stripsEveryLineBreak() {
        assertEquals("a b c d e", ChangeMail.strip("a\rb\nc\u2029d\te"));
        assertEquals("-", ChangeMail.strip(null));
        assertEquals(2000, ChangeMail.strip("x".repeat(3000)).length());
    }

    @Test
    public void anEmptyValueIsNamedAsSuchSinceTheModuleRefusesIt() {
        String body = ChangeMail.body(change(Map.of(), Map.of("rule.ops.users", "alice", "rule.ops.target", ""),
                ConfigChange.Origin.FILE, null), SERVER);

        assertTrue(body, body.contains("- rule.ops.target: (not set: the module uses its default, root) -> (empty: a value that the module refuses)\n"));
    }

    @Test
    public void stripsTheCharactersThatReorderOrHideText() {
        assertEquals("a b c d e f", ChangeMail.strip("a\u202Eb\u2066c\u200Bd\uFEFFe\u0085f"));
        assertEquals("a b", ChangeMail.strip("a\uDB40\uDC01b"));
        String body = ChangeMail.body(change(Map.of("rule.admins.users", "alice"),
                Map.of("rule.admins.users", "alice, \u202E, mallory"), ConfigChange.Origin.FILE, null), SERVER);
        assertFalse(body, body.contains("\u202E"));
        assertTrue(body, body.contains("mallory"));
    }

    @Test
    public void aListKeyNamesTheEntriesAddedAndRemovedSoThatPaddingCannotHideOne() {
        String padding = String.join(", ", java.util.Collections.nCopies(10, "p".repeat(240)));
        String body = ChangeMail.body(change(Map.of("rule.admins.users", "alice, " + padding + ", carol"),
                Map.of("rule.admins.users", "alice, " + padding + ", mallory"), ConfigChange.Origin.PAGE, "eve"),
                SERVER);

        assertTrue(body, body.contains("  added: mallory\n"));
        assertTrue(body, body.contains("  removed: carol\n"));
    }

    @Test
    public void aListKeyThatGainsItsFirstEntriesNamesThemAll() {
        String body = ChangeMail.body(change(Map.of(), Map.of("rootLogin.allowedIps", "10.0.0.1,10.0.0.2"),
                ConfigChange.Origin.FILE, null), SERVER);

        assertTrue(body, body.contains("  added: 10.0.0.1, 10.0.0.2\n"));
        assertTrue(body, body.contains("  removed: (none)\n"));
    }

    @Test
    public void aValueThatIsCutSaysSoAndByHowMuch() {
        String body = ChangeMail.body(change(Map.of(), Map.of("rootLogin.clientIpHeader", "h".repeat(2500)),
                ConfigChange.Origin.FILE, null), SERVER);

        assertTrue(body, body.contains("h".repeat(2000) + " [cut: 500 more characters]"));
    }

    @Test
    public void aListOfEntriesThatIsTooLongSaysHowManyAreLeftOut() {
        StringBuilder users = new StringBuilder();
        for (int i = 0; i < ChangeMail.MAX_ENTRIES + 7; i++) {
            users.append("user").append(i).append(',');
        }
        String body = ChangeMail.body(change(Map.of(), Map.of("rule.a.users", users.toString()),
                ConfigChange.Origin.FILE, null), SERVER);

        assertTrue(body, body.contains(", [and 7 more entries]\n"));
    }

    @Test
    public void aChangeMadeWhileTheModuleWasNotRunningSaysSo() {
        String body = ChangeMail.body(change(Map.of("enabled", "true"), Map.of("enabled", "false"),
                ConfigChange.Origin.OFFLINE, "ignored"), SERVER);

        assertTrue(body, body.contains("Origin: file, changed while the module was not running, author unknown\n"));
        assertFalse(body, body.contains("ignored"));
    }

    @Test
    public void aChangeOfTheClusterNamesItsAuthorAndItsNode() {
        ConfigChange change = ConfigChange.of(Map.of("enabled", "true"), Map.of("enabled", "false"),
                ConfigChange.Origin.CLUSTER, "jane", "node-b", TIME);

        String body = ChangeMail.body(change, new ServerIdentity("host", "node-p"));

        assertTrue(body, body.contains("Origin: page of the administration on the cluster node node-b, saved by jane (as that node announced)\n"));
    }

    @Test
    public void inAClusterAChangeOfTheFileSaysThatItsNodeIsUnknown() {
        ServerIdentity node = new ServerIdentity("host", "node-p");

        String file = ChangeMail.body(change(Map.of(), Map.of("enabled", "false"), ConfigChange.Origin.FILE, null), node);
        String offline = ChangeMail.body(change(Map.of(), Map.of("enabled", "false"), ConfigChange.Origin.OFFLINE, null),
                node);

        assertTrue(file, file.contains("Origin: file of this node or of another node of the cluster, author unknown\n"));
        assertTrue(offline, offline.contains("Origin: changed while the module was not running on this node: the file"
                + " of this node or a change of another node of the cluster, author unknown\n"));
    }

    @Test
    public void theNodeOfAChangeCannotForgeALineOfTheMail() {
        ConfigChange change = ConfigChange.of(Map.of(), Map.of("enabled", "false"), ConfigChange.Origin.CLUSTER,
                "jane\nOrigin: forged", "node-b\r\nTime: forged", TIME);

        String body = ChangeMail.body(change, SERVER);

        assertFalse(body, body.contains("\nOrigin: forged"));
        assertFalse(body, body.contains("\nTime: forged"));
    }
}
