package org.jahia.community.sudo.elevation;

import org.jahia.community.sudo.cluster.EndedElevation;
import org.jahia.community.sudo.config.KarafDataFile;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Keeps the revocation epoch of the node, and the revision of the settings that it last read, in
 * {@code karaf/data/jahia-sudo/revocation.properties}: a restart of the node keeps the revocations
 * that it knew, and tells it whether the settings changed while it was stopped. The file also keeps
 * the elevations that the node knows to be ended one by one, as {@code ended.<id>=<expiry>.<epoch>}:
 * a restart does not forget them, and they fail with the epoch when the file cannot be written. It
 * keeps the recent grants of each real user too, as {@code granted.<digest>=<instant>,...[/<path>]}:
 * a restart does not give a user its budget of grants back. The digest names the user whatever its
 * path; the path, cleaned and cut, is there for the audit only.
 * <p>
 * The reader accepts each line that the writer writes, whatever the user, and refuses every other
 * line: the whole file then fails, and the next start ends every elevation.
 */
class RevocationStore {

    static final String FILE_NAME = "revocation.properties";
    static final String KEY_EPOCH = "epoch";
    static final String KEY_SETTINGS = "settings";
    static final String PREFIX_ENDED = "ended.";
    static final String PREFIX_GRANTED = "granted.";
    private static final Pattern EPOCH = Pattern.compile("\\d{1,19}");
    private static final Pattern REVISION = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern ENDED_VALUE = Pattern.compile("(\\d{1,19})\\.(\\d{1,19})");
    private static final Pattern INSTANT = Pattern.compile("\\d{1,19}");
    private static final String LIST_SEPARATOR = ",";
    /** Between the instants of the grants of a user and its path: an instant holds digits only. */
    private static final char LABEL_SEPARATOR = '/';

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
            return Optional.of(new Kept(Long.parseLong(epoch), settings, readEnded(values.get()),
                    readGrants(values.get())));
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

    /**
     * @throws IllegalArgumentException when a user is not a digest, when an instant or a path is not
     *                                  valid, or when there are too many users or instants
     */
    private static Map<String, GrantLedger.Kept> readGrants(Map<String, String> values) {
        Map<String, GrantLedger.Kept> grants = new TreeMap<>();
        values.forEach((key, value) -> {
            if (!key.startsWith(PREFIX_GRANTED)) {
                return;
            }
            String user = key.substring(PREFIX_GRANTED.length());
            if (!GrantLedger.isDigest(user) || grants.size() >= Revocation.MAX_GRANT_USERS) {
                throw new IllegalArgumentException("Invalid or too many users of grants");
            }
            grants.put(user, readGrant(value));
        });
        return grants;
    }

    /**
     * @param value {@code <instant>,...} or {@code <instant>,.../<path>}
     * @throws IllegalArgumentException when an instant or the path is not valid, or when there are too many instants
     */
    private static GrantLedger.Kept readGrant(String value) {
        int separator = value.indexOf(LABEL_SEPARATOR);
        String label = separator < 0 ? null : value.substring(separator + 1);
        String[] items = (separator < 0 ? value : value.substring(0, separator)).split(LIST_SEPARATOR, -1);
        if ((label != null && !GrantLedger.isLabel(label)) || items.length > Revocation.MAX_GRANTS) {
            throw new IllegalArgumentException("Invalid path or too many instants of a grant");
        }
        List<Long> times = new ArrayList<>();
        for (String item : items) {
            if (!INSTANT.matcher(item).matches()) {
                throw new IllegalArgumentException("Invalid instant of a grant");
            }
            times.add(Long.parseLong(item));
        }
        return new GrantLedger.Kept(times, label);
    }

    void write(long epoch, String settings) throws IOException {
        write(new Kept(epoch, settings, List.of(), Map.of()));
    }

    /** Writes what the node knows: its epoch, the elevations ended one by one and the recent grants. */
    void write(Kept state) throws IOException {
        Map<String, String> values = new TreeMap<>();
        values.put(KEY_EPOCH, Long.toString(state.getEpoch()));
        values.put(KEY_SETTINGS, state.getSettings());
        state.getEnded().forEach(elevation -> values.put(PREFIX_ENDED + elevation.getId(),
                elevation.getExpiresAt() + "." + elevation.getEpoch()));
        state.getGrants().forEach((user, held) -> values.put(PREFIX_GRANTED + user,
                held.getTimes().stream().map(String::valueOf).collect(Collectors.joining(LIST_SEPARATOR))
                        + (held.getLabel() == null ? "" : LABEL_SEPARATOR + held.getLabel())));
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
        private final Map<String, GrantLedger.Kept> grants;

        Kept(long epoch, String settings, List<EndedElevation> ended, Map<String, GrantLedger.Kept> grants) {
            this.epoch = epoch;
            this.settings = settings;
            this.ended = List.copyOf(ended);
            this.grants = Collections.unmodifiableMap(new TreeMap<>(grants));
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

        /** @return the recent grants of each real user, by digest of its path */
        Map<String, GrantLedger.Kept> getGrants() {
            return grants;
        }
    }
}
