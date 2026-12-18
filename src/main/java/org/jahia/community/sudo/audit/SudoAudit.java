package org.jahia.community.sudo.audit;

import org.jahia.community.sudo.SudoConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * The audit trail of the module: one logger with a fixed name, so that an operator can send it to
 * a file of its own. Every value of an entry is cleaned before it is written, so a caller cannot
 * forget to do it.
 *
 * <p>The values are cleaned before the logger is asked anything, and the logger is asked once for
 * each entry. A question about its level first would run the filters of the logging configuration
 * twice, and some filters would then drop an entry of the audit trail.
 */
public final class SudoAudit {

    private static final Logger LOG = LoggerFactory.getLogger(SudoConstants.AUDIT_LOGGER);

    private static final int MAX_LENGTH = 200;

    private SudoAudit() {
        // static helpers only
    }

    /**
     * Writes an entry about something that is expected, such as an elevation that is granted.
     *
     * @param format the entry, with one <code>{}</code> for each value
     * @param values the values; each one is cleaned first
     */
    public static void info(String format, Object... values) {
        Object[] cleaned = cleaned(values);
        LOG.info(format, cleaned);
    }

    /**
     * Writes an entry about something that an operator should look at, such as a refusal.
     *
     * @param format the entry, with one <code>{}</code> for each value
     * @param values the values; each one is cleaned first
     */
    public static void warn(String format, Object... values) {
        Object[] cleaned = cleaned(values);
        LOG.warn(format, cleaned);
    }

    /**
     * Writes an entry about something that must not happen, such as a session that the module ends.
     *
     * @param format the entry, with one <code>{}</code> for each value
     * @param values the values; each one is cleaned first
     */
    public static void error(String format, Object... values) {
        Object[] cleaned = cleaned(values);
        LOG.error(format, cleaned);
    }

    /**
     * Makes a value safe to write in a log line: a value that a client controls must not be able to
     * start a new line or to forge another entry.
     *
     * @param value the value, possibly null
     * @return the value without control characters, cut to a reasonable length
     */
    public static String clean(String value) {
        if (value == null) {
            return "-";
        }
        String cut = value.length() > MAX_LENGTH ? value.substring(0, MAX_LENGTH) : value;
        StringBuilder cleaned = new StringBuilder(cut.length());
        for (int i = 0; i < cut.length(); i++) {
            char c = cut.charAt(i);
            cleaned.append(breaksALogLine(c) ? '_' : c);
        }
        return cleaned.toString();
    }

    /**
     * Writes a list of items, such as the names of keys, so that it fits in one value of an entry.
     * A list that does not fit says how many items it leaves out: an entry is never cut silently.
     *
     * @param items the items, in the order to write them
     * @return "[a, b]", or "[a, b, (+3 more)]" when the items do not all fit
     */
    public static String list(Collection<?> items) {
        List<String> texts = new ArrayList<>(items.size());
        items.forEach(item -> texts.add(clean(item == null ? null : item.toString())));
        String whole = "[" + String.join(", ", texts) + "]";
        if (whole.length() <= MAX_LENGTH) {
            return whole;
        }
        StringBuilder shown = new StringBuilder("[");
        int count = 0;
        for (String text : texts) {
            String tail = ", (+" + (texts.size() - count - 1) + " more)]";
            if (shown.length() + text.length() + tail.length() > MAX_LENGTH) {
                break;
            }
            shown.append(text).append(", ");
            count++;
        }
        return shown.append("(+").append(texts.size() - count).append(" more)]").toString();
    }

    /** The text of each value, cleaned: a number or a constant is written as its text. */
    private static Object[] cleaned(Object[] values) {
        Object[] cleaned = new Object[values.length];
        for (int i = 0; i < values.length; i++) {
            cleaned[i] = clean(values[i] == null ? null : values[i].toString());
        }
        return cleaned;
    }

    /** Control characters, and the two Unicode separators that some log viewers start a new line on. */
    private static boolean breaksALogLine(char c) {
        int type = Character.getType(c);
        return Character.isISOControl(c) || type == Character.LINE_SEPARATOR || type == Character.PARAGRAPH_SEPARATOR;
    }
}
