package org.jahia.community.sudo.elevation;

import org.jahia.community.sudo.config.KarafDataFile;

import java.io.IOException;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Keeps the revocation epoch of the node, and the revision of the settings that it last read, in
 * {@code karaf/data/jahia-sudo/revocation.properties}: a restart of the node keeps the revocations
 * that it knew, and tells it whether the settings changed while it was stopped.
 */
class RevocationStore {

    static final String FILE_NAME = "revocation.properties";
    static final String KEY_EPOCH = "epoch";
    static final String KEY_SETTINGS = "settings";
    private static final Pattern EPOCH = Pattern.compile("\\d{1,19}");
    private static final Pattern REVISION = Pattern.compile("[0-9a-f]{64}");

    private final KarafDataFile file;

    RevocationStore(KarafDataFile file) {
        this.file = file;
    }

    static RevocationStore inKarafData() {
        return new RevocationStore(KarafDataFile.named(FILE_NAME));
    }

    /** @return false when Karaf names no data folder: nothing survives a restart */
    boolean isEnabled() {
        return file.isEnabled();
    }

    /**
     * @return what the node kept; empty when it kept nothing yet
     * @throws IOException when the file cannot be read or holds a value that is not valid
     */
    Optional<Kept> read() throws IOException {
        Optional<Map<String, String>> values = file.read();
        if (values.isEmpty()) {
            return Optional.empty();
        }
        String epoch = values.get().getOrDefault(KEY_EPOCH, "");
        String settings = values.get().getOrDefault(KEY_SETTINGS, "");
        if (!EPOCH.matcher(epoch).matches() || !REVISION.matcher(settings).matches()) {
            throw new IOException("The file " + FILE_NAME + " holds a value that is not valid");
        }
        try {
            return Optional.of(new Kept(Long.parseLong(epoch), settings));
        } catch (NumberFormatException e) {
            throw new IOException("The file " + FILE_NAME + " holds an epoch that is too large", e);
        }
    }

    void write(long epoch, String settings) throws IOException {
        file.write(Map.of(KEY_EPOCH, Long.toString(epoch), KEY_SETTINGS, settings),
                "The revocations that the sudo module knows. Do not edit.");
    }

    /** @return true when no state is left: the file is removed, or Karaf names no data folder */
    boolean remove() {
        return file.delete();
    }

    /** What the node kept. Immutable. */
    static final class Kept {
        private final long epoch;
        private final String settings;

        Kept(long epoch, String settings) {
            this.epoch = epoch;
            this.settings = settings;
        }

        long getEpoch() {
            return epoch;
        }

        /** @return the revision of the settings that the node last read */
        String getSettings() {
            return settings;
        }
    }
}
