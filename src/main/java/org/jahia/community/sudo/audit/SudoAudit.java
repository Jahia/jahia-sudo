package org.jahia.community.sudo.audit;

import org.jahia.community.sudo.SudoConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * The audit trail of the module: one logger with a fixed name, so that an operator can send it to
 * a file of its own. Every value of an entry is cleaned, cut with a marker and quoted when needed
 * before it is written, so a caller cannot forget to do it. A client value cannot add a field to a line.
 *
 * <p>The values are cleaned before the logger is asked anything, and the logger is asked once for
 * each entry. A question about its level first would run the filters of the logging configuration
 * twice, and some filters would then drop an entry of the audit trail.
 */
public final class SudoAudit {

    private static final Logger LOG = LoggerFactory.getLogger(SudoConstants.AUDIT_LOGGER);

    private static final int MAX_LENGTH = 200;
    private static final String NULL_TEXT = "-";
    private static final int FIRST_BARE = 0x21;
    private static final int LAST_BARE = 0x7E;
    /** A printable ASCII character that a bare value may not hold, as it would end or fake a field or a marker. */
    private static final String BARE_SPECIALS = "=\"\\()";
    /** A list item that holds one of these is quoted too, as the list uses them. */
    private static final String LIST_SPECIALS = ",[]";

    private SudoAudit() {
        // static helpers only
    }

    /**
     * Writes an entry about something that is expected, such as an elevation that is granted.
     *
     * @param format the entry, with one <code>{}</code> for each value
     * @param values the values; each one is encoded first
     */
    public static void info(String format, Object... values) {
        Object[] encoded = encoded(values);
        LOG.info(format, encoded);
    }

    /**
     * Writes an entry about something that an operator should look at, such as a refusal.
     *
     * @param format the entry, with one <code>{}</code> for each value
     * @param values the values; each one is encoded first
     */
    public static void warn(String format, Object... values) {
        Object[] encoded = encoded(values);
        LOG.warn(format, encoded);
    }

    /**
     * Writes an entry about something that must not happen, such as a session that the module ends.
     *
     * @param format the entry, with one <code>{}</code> for each value
     * @param values the values; each one is encoded first
     */
    public static void error(String format, Object... values) {
        Object[] encoded = encoded(values);
        LOG.error(format, encoded);
    }

    /**
     * Makes a value safe for a text that is not an audit line, such as a message to an operator, a
     * name in a request attribute or a field of a cluster message: unsafe characters are replaced and
     * the value is cut at the limit, with the marker <code>(+N)</code> for the N characters that it
     * leaves out. The value is not quoted: {@link #info} and its siblings quote a value when they write it.
     *
     * @param value the value, possibly null
     * @return the cleaned text, or "-" for null
     */
    public static String cleanText(String value) {
        if (value == null) {
            return NULL_TEXT;
        }
        return body(value) + cutMarker(value);
    }

    /**
     * Writes a list of items, such as the names of keys, so that it fits in one value of an entry.
     * An item is written like a value, and it is also quoted when it holds a comma or a bracket. A
     * list that does not fit says how many items it leaves out: an entry is never cut silently.
     *
     * @param items the items, in the order to write them
     * @return "[a, b]", or "[a, b, (+3 more)]" when the items do not all fit. An entry writes it as it is.
     */
    public static AuditList list(Collection<?> items) {
        List<String> texts = new ArrayList<>(items.size());
        items.forEach(item -> texts.add(encode(item == null ? null : item.toString(), LIST_SPECIALS)));
        String whole = "[" + String.join(", ", texts) + "]";
        if (whole.length() <= MAX_LENGTH) {
            return new AuditList(whole);
        }
        // The room for "(+N more)" is the one of the worst case, N being every item.
        int tailLength = (", (+" + texts.size() + " more)]").length();
        StringBuilder shown = new StringBuilder("[");
        int count = 0;
        for (String text : texts) {
            // An item that does not fit whole is left out and counted: it never hides the shorter ones after it.
            if (shown.length() + text.length() + tailLength <= MAX_LENGTH) {
                shown.append(text).append(", ");
                count++;
            }
        }
        return new AuditList(shown.append("(+").append(texts.size() - count).append(" more)]").toString());
    }

    /**
     * The value as an audit line writes it: cleaned, cut with a marker, and quoted unless it is bare.
     * A value is bare when it is not empty, it is not the text "-" of a missing value, and each character
     * is printable ASCII, other than '=', '"', '\', '(' and ')'. Any other value is quoted: it
     * escapes '\' and '"' with a backslash. The empty text is written as two quotes. A letter that
     * renders blank, or a lookalike of '=', is not ASCII, so it is always quoted.
     */
    private static String encode(String value, String extraSpecials) {
        if (value == null) {
            return NULL_TEXT;
        }
        String body = body(value);
        return (needsQuotes(body, extraSpecials) ? quote(body) : body) + cutMarker(value);
    }

    /** The value cut at the limit, with each unsafe character replaced. */
    private static String body(String value) {
        String cut = value.length() > MAX_LENGTH ? value.substring(0, MAX_LENGTH) : value;
        return SafeText.replaceUnsafe(cut, '_');
    }

    /** "(+N)" for the N characters that {@link #body} leaves out, else nothing. */
    private static String cutMarker(String value) {
        return value.length() > MAX_LENGTH ? "(+" + (value.length() - MAX_LENGTH) + ")" : "";
    }

    private static boolean needsQuotes(String text, String extraSpecials) {
        return text.isEmpty() || NULL_TEXT.equals(text) || text.codePoints().anyMatch(c -> c < FIRST_BARE
                || c > LAST_BARE || BARE_SPECIALS.indexOf(c) >= 0 || extraSpecials.indexOf(c) >= 0);
    }

    private static String quote(String text) {
        StringBuilder quoted = new StringBuilder(text.length() + 2).append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"' || c == '\\') {
                quoted.append('\\');
            }
            quoted.append(c);
        }
        return quoted.append('"').toString();
    }

    /**
     * The text of each value, encoded: a number or a constant is written as its text. A list that
     * {@link #list} wrote passes through as it is.
     */
    private static Object[] encoded(Object[] values) {
        Object[] encoded = new Object[values.length];
        for (int i = 0; i < values.length; i++) {
            Object value = values[i];
            encoded[i] = value instanceof AuditList ? value : encode(Objects.toString(value, null), "");
        }
        return encoded;
    }
}
