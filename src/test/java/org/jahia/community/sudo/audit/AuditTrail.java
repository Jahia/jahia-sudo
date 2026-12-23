package org.jahia.community.sudo.audit;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configurator;
import org.apache.logging.log4j.core.config.Property;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Reads what the audit logger writes during a test. A test opens the trail before it acts and
 * closes it afterwards, so that the logging configuration is the same for the next test.
 */
public final class AuditTrail extends AbstractAppender {

    public static final String LOGGER_NAME = "org.jahia.community.sudo.audit";

    private final List<String> lines = new ArrayList<>();
    private final List<String> loggerNames = new ArrayList<>();

    private AuditTrail() {
        super("audit-trail-of-the-test", null, null, true, Property.EMPTY_ARRAY);
    }

    /**
     * Starts to read the audit trail, with the entries of every level.
     *
     * @return the trail, to close at the end of the test
     */
    public static AuditTrail open() {
        AuditTrail trail = new AuditTrail();
        trail.start();
        Configurator.setLevel(LOGGER_NAME, Level.INFO);
        logger().addAppender(trail);
        return trail;
    }

    /** Stops to read. The audit logger takes the level of its parent again. */
    public void close() {
        logger().removeAppender(this);
        stop();
        Configurator.setLevel(LOGGER_NAME, (Level) null);
    }

    /** Lets through the entries of this level and of the levels above it only. */
    public void setLevel(Level level) {
        Configurator.setLevel(LOGGER_NAME, level);
    }

    /** @return each entry as its level, a space and its text */
    public List<String> lines() {
        return Collections.unmodifiableList(lines);
    }

    /** @return the name of the logger of each entry */
    public List<String> loggerNames() {
        return Collections.unmodifiableList(loggerNames);
    }

    @Override
    public void append(LogEvent event) {
        lines.add(event.getLevel() + " " + event.getMessage().getFormattedMessage());
        loggerNames.add(event.getLoggerName());
    }

    /**
     * The keys of the fields of an entry, in order. A value that is quoted counts for one field, with
     * its escapes, so a client value that holds " key=value" shows up as a key only when the line is
     * forged.
     *
     * @param line an entry of {@link #lines()}, such as "INFO sudo: REQUEST user=alice uri=/a"
     */
    public static List<String> fieldKeys(String line) {
        List<String> keys = new ArrayList<>();
        int i = line.indexOf(' ', line.indexOf("sudo: ") + 6);
        while (i >= 0 && i < line.length()) {
            while (i < line.length() && line.charAt(i) == ' ') {
                i++;
            }
            int equals = line.indexOf('=', i);
            if (equals < 0) {
                break;
            }
            keys.add(line.substring(i, equals));
            i = endOfValue(line, equals + 1);
        }
        return keys;
    }

    private static int endOfValue(String line, int start) {
        int i = start;
        if (i < line.length() && line.charAt(i) == '"') {
            i++;
            while (i < line.length() && line.charAt(i) != '"') {
                i += line.charAt(i) == '\\' ? 2 : 1;
            }
            i++;
            // A cut marker "(+N)" follows the closing quote.
            while (i < line.length() && line.charAt(i) != ' ') {
                i++;
            }
            return i;
        }
        int space = line.indexOf(' ', i);
        return space < 0 ? line.length() : space;
    }

    private static Logger logger() {
        return (Logger) LogManager.getLogger(LOGGER_NAME);
    }
}
