package org.jahia.community.sudo.audit;

/**
 * The characters that a value may not bring into a line of the audit log or of a mail. The audit
 * and the mail clean their values here, so that both replace the same characters.
 */
public final class SafeText {

    private SafeText() {
        // static helpers only
    }

    /**
     * @param codePoint a character
     * @return true for a control character (C0, C1), a format character (bidi embeddings, overrides
     *         and isolates, zero-width characters, the byte order mark), the two Unicode separators of
     *         lines and paragraphs, and half of a surrogate pair. Each one can start a new line,
     *         reorder the text after it, or hide a part of a word.
     */
    public static boolean isUnsafe(int codePoint) {
        int type = Character.getType(codePoint);
        return type == Character.CONTROL || type == Character.FORMAT || type == Character.LINE_SEPARATOR
                || type == Character.PARAGRAPH_SEPARATOR || type == Character.SURROGATE;
    }

    /**
     * @param text        the text, not null
     * @param replacement what each unsafe character becomes
     * @return the text, with each unsafe character replaced by one replacement
     */
    public static String replaceUnsafe(String text, char replacement) {
        StringBuilder cleaned = new StringBuilder(text.length());
        text.codePoints().forEach(codePoint -> {
            if (isUnsafe(codePoint)) {
                cleaned.append(replacement);
            } else {
                cleaned.appendCodePoint(codePoint);
            }
        });
        return cleaned.toString();
    }
}
