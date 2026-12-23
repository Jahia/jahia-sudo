package org.jahia.community.sudo.config;

import org.junit.After;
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

public class KarafDataFileTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private final String karafData = System.getProperty("karaf.data");

    @After
    public void tearDown() {
        if (karafData == null) {
            System.clearProperty("karaf.data");
        } else {
            System.setProperty("karaf.data", karafData);
        }
    }

    @Test
    public void livesInTheFolderOfTheModuleUnderTheDataOfKaraf() throws IOException {
        System.setProperty("karaf.data", folder.getRoot().toString());

        KarafDataFile.named("state.properties").write(Map.of("a", "1"), "comment");

        assertTrue(Files.exists(folder.getRoot().toPath().resolve("jahia-sudo").resolve("state.properties")));
    }

    @Test
    public void keepsNothingWhenKarafNamesNoDataFolder() throws IOException {
        System.clearProperty("karaf.data");
        KarafDataFile file = KarafDataFile.named("state.properties");

        file.write(Map.of("a", "1"), "comment");

        assertFalse(file.isEnabled());
        assertEquals(Optional.empty(), file.read());
    }

    @Test
    public void readsWhatItWroteAndLeavesNoTemporaryFile() throws IOException {
        Path path = folder.getRoot().toPath().resolve("sub").resolve("state.properties");
        KarafDataFile file = new KarafDataFile(path);

        file.write(Map.of("a", "1", "b", "two words"), "comment");

        assertEquals(Optional.of(Map.of("a", "1", "b", "two words")), file.read());
        try (var listing = Files.list(path.getParent())) {
            assertEquals(1L, listing.count());
        }
    }

    @Test
    public void aFileThatDoesNotExistYetIsEmpty() throws IOException {
        assertEquals(Optional.empty(), new KarafDataFile(folder.getRoot().toPath().resolve("none")).read());
    }

    @Test
    public void aFileThatIsNotAFileOfPropertiesIsAnError() throws IOException {
        Path path = folder.newFile("broken.properties").toPath();
        Files.write(path, "a=\\u00zz\n".getBytes(StandardCharsets.ISO_8859_1));

        assertThrows(IOException.class, () -> new KarafDataFile(path).read());
    }
}
