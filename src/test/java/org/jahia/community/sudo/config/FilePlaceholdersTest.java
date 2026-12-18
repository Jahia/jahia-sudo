package org.jahia.community.sudo.config;

import org.jahia.community.sudo.audit.AuditTrail;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Felix FileInstall gives an empty value for ${nothing}. The module reads the line of the file
 * again, so that it sees the placeholder and refuses it, instead of an empty target that means root.
 */
public class FilePlaceholdersTest {

    private static final String FILE_KEY = "felix.fileinstall.filename";

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private Map<String, Object> delivered(File file, String... keysAndValues) {
        Map<String, Object> properties = new HashMap<>();
        properties.put(FILE_KEY, file.toURI().toString());
        for (int i = 0; i < keysAndValues.length; i += 2) {
            properties.put(keysAndValues[i], keysAndValues[i + 1]);
        }
        return properties;
    }

    private File cfg(String content) throws IOException {
        File file = folder.newFile("org.jahia.community.sudo.cfg");
        Files.write(file.toPath(), content.getBytes(StandardCharsets.UTF_8));
        return file;
    }

    @Test
    public void anEmptyValueThatTheFileWritesAsAPlaceholderTakesTheTextOfTheFile() throws IOException {
        File file = cfg("# comment\nrule.ops.users = alice\nrule.ops.target = ${nothing}\n");

        FilePlaceholders found = FilePlaceholders.read(delivered(file, "rule.ops.users", "alice", "rule.ops.target", ""));

        assertEquals("${nothing}", found.values().get("rule.ops.target"));
        assertEquals("alice", found.values().get("rule.ops.users"));
        assertEquals(Set.of("rule.ops.target"), found.keys());
        assertTrue("the module skips the rule", SudoSettings.fromProperties(found.values()).getRules().isEmpty());
    }

    @Test
    public void aResolvedValueStaysAndItsKeyIsNamed() throws IOException {
        File file = cfg("rule.ops.users = ${env:OPS}\nrule.ops.target = svc\n");

        FilePlaceholders found = FilePlaceholders.read(delivered(file, "rule.ops.users", "alice,bob", "rule.ops.target", "svc"));

        assertEquals("alice,bob", found.values().get("rule.ops.users"));
        assertEquals(Set.of("rule.ops.users"), found.keys());
    }

    @Test
    public void anEmptyValueWithoutAPlaceholderStaysEmpty() throws IOException {
        File file = cfg("rule.ops.users = alice\nrule.ops.target =\n");

        FilePlaceholders found = FilePlaceholders.read(delivered(file, "rule.ops.users", "alice", "rule.ops.target", ""));

        assertEquals("", found.values().get("rule.ops.target"));
        assertTrue(found.keys().isEmpty());
        assertTrue("an empty target is never root", SudoSettings.fromProperties(found.values()).getRules().isEmpty());
    }

    @Test
    public void withoutAFileTheValuesStayAsTheyAre() {
        Map<String, Object> properties = new HashMap<>();
        properties.put("rule.ops.target", "");

        FilePlaceholders found = FilePlaceholders.read(properties);

        assertEquals("", found.values().get("rule.ops.target"));
        assertTrue(found.keys().isEmpty());
    }

    @Test
    public void aFileThatCannotBeReadChangesNothing() {
        Map<String, Object> properties = delivered(new File(folder.getRoot(), "missing.cfg"), "rule.ops.target", "");
        Map<String, Object> notAFile = new HashMap<>(properties);
        notAFile.put(FILE_KEY, "http://example.org/x.cfg");

        assertEquals("", FilePlaceholders.read(properties).values().get("rule.ops.target"));
        assertEquals("", FilePlaceholders.read(notAFile).values().get("rule.ops.target"));
        assertEquals("", FilePlaceholders.read(null).values().getOrDefault("rule.ops.target", ""));
    }

    @Test
    public void aFileThatCannotBeReadIsAuditedAndItsEmptyTargetIsNeverRoot() {
        Map<String, Object> properties = delivered(new File(folder.getRoot(), "missing\nforged.cfg"),
                "rule.ops.users", "alice", "rule.ops.target", "");
        Map<String, Object> notAFile = new HashMap<>(properties);
        notAFile.put(FILE_KEY, "http://example.org/x.cfg");
        AuditTrail trail = AuditTrail.open();
        try {
            FilePlaceholders unreadable = FilePlaceholders.read(properties);
            FilePlaceholders elsewhere = FilePlaceholders.read(notAFile);
            FilePlaceholders.read(Map.of("rule.ops.target", ""));

            assertTrue(SudoSettings.fromProperties(unreadable.values()).getRules().isEmpty());
            assertTrue(SudoSettings.fromProperties(elsewhere.values()).getRules().isEmpty());
            List<String> lines = trail.lines();
            assertEquals("one line for each file that cannot be read, none without a file", 2, lines.size());
            assertTrue(lines.get(0), lines.get(0).startsWith("WARN sudo: CONFIG_FILE_UNREADABLE file="));
            assertTrue(lines.get(0), lines.get(0).endsWith(" reason=NoSuchFileException"));
            assertFalse("the name of the file is cleaned", lines.get(0).contains("\n"));
            assertEquals("WARN sudo: CONFIG_FILE_UNREADABLE file=http://example.org/x.cfg reason=NOT_A_FILE",
                    lines.get(1));
        } finally {
            trail.close();
        }
    }

    @Test
    public void aKeyThatTheModuleDoesNotReadIsIgnored() throws IOException {
        File file = cfg("other.key = ${x}\nenabled = true\n");

        FilePlaceholders found = FilePlaceholders.read(delivered(file, "other.key", "", "enabled", "true"));

        assertEquals("", found.values().get("other.key"));
        assertTrue(found.keys().isEmpty());
    }
}
