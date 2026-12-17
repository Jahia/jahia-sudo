package org.jahia.community.sudo.audit;

import org.jahia.community.sudo.SudoConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The audit trail of the module: one logger with a fixed name, so that an operator can send it to
 * a file of its own.
 */
public final class SudoAudit {

    /** Logger of the audit trail. */
    public static final Logger LOG = LoggerFactory.getLogger(SudoConstants.AUDIT_LOGGER);

    private static final int MAX_LENGTH = 200;

    private SudoAudit() {
        // static helpers only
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
            cleaned.append(Character.isISOControl(c) ? '_' : c);
        }
        return cleaned.toString();
    }
}
