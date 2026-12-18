package org.jahia.community.sudo.admin;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class SettingsSnapshotTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void noFileMeansNoSnapshot() throws IOException {
        SettingsSnapshot snapshot = new SettingsSnapshot(folder.getRoot().toPath().resolve("sudo/settings.properties"));

        assertEquals(Optional.empty(), snapshot.read());
        assertTrue(snapshot.isEnabled());
    }

    @Test
    public void readsWhatItWroteAndCreatesItsFolder() throws IOException {
        Path file = folder.getRoot().toPath().resolve("sudo/settings.properties");
        SettingsSnapshot snapshot = new SettingsSnapshot(file);
        Map<String, String> known = Map.of("enabled", "false", "rule.a.users", "bob, é\nx=y");

        snapshot.write(known);

        assertEquals(Optional.of(known), snapshot.read());
        try (var files = Files.list(file.getParent())) {
            assertEquals("no temporary file is left", 1, files.count());
        }
    }

    @Test
    public void aFileThatCannotBeReadIsAnError() throws IOException {
        Path file = folder.newFile("broken.properties").toPath();
        Files.write(file, "a=\\uZZZZ".getBytes(StandardCharsets.ISO_8859_1));
        Path folderInstead = folder.newFolder("dir.properties").toPath();

        assertThrows(IOException.class, () -> new SettingsSnapshot(file).read());
        assertThrows(IOException.class, () -> new SettingsSnapshot(folderInstead).read());
    }

    @Test
    public void withoutAPlaceItKeepsNothing() throws IOException {
        SettingsSnapshot snapshot = new SettingsSnapshot(null);

        assertFalse(snapshot.isEnabled());
        assertEquals(Optional.empty(), snapshot.read());
        snapshot.write(Map.of("enabled", "true"));
    }

    @Test
    public void theDefaultPlaceIsUnderTheDataOfKaraf() {
        String before = System.getProperty("karaf.data");
        try {
            System.setProperty("karaf.data", "/data/karaf");
            assertTrue(SettingsSnapshot.inKarafData().isEnabled());
            System.clearProperty("karaf.data");
            assertFalse(SettingsSnapshot.inKarafData().isEnabled());
        } finally {
            if (before != null) {
                System.setProperty("karaf.data", before);
            }
        }
    }
}
