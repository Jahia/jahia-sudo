package org.jahia.community.sudo.audit;

import java.util.Arrays;

/**
 * The field <code>silenced=N</code> that an audit line carries when a budget left out N lines before
 * it. The field is a separate value of the entry, so that {@link SudoAudit} writes it like the others.
 */
public final class Silenced {

    private static final String FIELD = " silenced={}";

    private Silenced() {
        // static helpers only
    }

    /** @return the format, with the field <code>silenced={}</code> at its end when some lines were left out */
    public static String format(String format, long silenced) {
        return silenced > 0 ? format + FIELD : format;
    }

    /** @return the values, with the count at their end when some lines were left out */
    public static Object[] values(long silenced, Object... values) {
        if (silenced <= 0) {
            return values;
        }
        Object[] more = Arrays.copyOf(values, values.length + 1);
        more[values.length] = silenced;
        return more;
    }
}
