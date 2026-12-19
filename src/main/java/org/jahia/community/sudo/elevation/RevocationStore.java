package org.jahia.community.sudo.elevation;

import org.jahia.community.sudo.cluster.EndedElevation;
import org.jahia.community.sudo.config.KarafDataFile;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Keeps the revocation epoch of the node, and the revision of the settings that it last read, in
 * {@code karaf/data/jahia-sudo/revocation.properties}: a restart of the node keeps the revocations
 * that it knew, and tells it whether the settings changed while it was stopped. The file also keeps
 * the elevations that the node knows to be ended one by one, as {@code ended.<id>=<expiry>.<epoch>}:
 * a restart does not forget them, and they fail with the epoch when the file cannot be written.
 */
class RevocationStore {

    static final String FILE_NAME = "revocation.properties";
    static final String KEY_EPOCH = "epoch";
    static final String KEY_SETTINGS = "settings";
    static final String PREFIX_ENDED = "ended.";
    private static final Pattern EPOCH = Pattern.compile("\\d{1,19}");
    private static final Pattern REVISION = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern ENDED_VALUE = Pattern.compile("(\\d{1,19})\\.(\\d{1,19})");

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
            return Optional.of(new Kept(Long.parseLong(epoch), settings, readEnded(values.get())));
        } catch (IllegalArgumentException e) {
            // covers NumberFormatException: a number beyond the largest long
            throw new IOException("The file " + FILE_NAME + " holds a number that is not valid", e);
        }
    }

    /** @throws IllegalArgumentException when an ended elevation is not valid, or when there are too many */
    private static List<EndedElevation> readEnded(Map<String, String> values) {
        List<EndedElevation> ended = new ArrayList<>();
        values.forEach((key, value) -> {
            if (!key.startsWith(PREFIX_ENDED)) {
                return;
            }
            Matcher matcher = ENDED_VALUE.matcher(value);
            if (!matcher.matches() || ended.size() >= Revocation.MAX_ENDED) {
                throw new IllegalArgumentException("Invalid or too many ended elevations");
            }
            ended.add(new EndedElevation(key.substring(PREFIX_ENDED.length()), Long.parseLong(matcher.group(1)),
                    Long.parseLong(matcher.group(2))));
        });
        return ended;
    }

    void write(long epoch, String settings) throws IOException {
        write(epoch, settings, List.of());
    }

    /** @param ended the elevations that the node knows to be ended one by one */
    void write(long epoch, String settings, List<EndedElevation> ended) throws IOException {
        Map<String, String> values = new TreeMap<>();
        values.put(KEY_EPOCH, Long.toString(epoch));
        values.put(KEY_SETTINGS, settings);
        ended.forEach(elevation -> values.put(PREFIX_ENDED + elevation.getId(),
                elevation.getExpiresAt() + "." + elevation.getEpoch()));
        file.write(values, "The revocations that the sudo module knows. Do not edit.");
    }

    /** @return true when no state is left: the file is removed, or Karaf names no data folder */
    boolean remove() {
        return file.delete();
    }

    /** What the node kept. Immutable. */
    static final class Kept {
        private final long epoch;
        private final String settings;
        private final List<EndedElevation> ended;

        Kept(long epoch, String settings, List<EndedElevation> ended) {
            this.epoch = epoch;
            this.settings = settings;
            this.ended = List.copyOf(ended);
        }

        long getEpoch() {
            return epoch;
        }

        /** @return the revision of the settings that the node last read */
        String getSettings() {
            return settings;
        }

        /** @return the elevations that the node knew to be ended one by one */
        List<EndedElevation> getEnded() {
            return ended;
        }
    }
}
