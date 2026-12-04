package org.aristonis.diwan.database.internal;

/**
 * Decides whether a statement only reads, so it may run again after a lost connection. Text that
 * cannot be read as a plain select, or that holds a second statement, counts as not a read.
 */
final class SqlLead {

    private static final String SELECT = "select";

    private SqlLead() {
    }

    /**
     * Tells whether the statement starts with {@code select}, after whitespace, comments and opening
     * parentheses, and holds nothing but blanks and comments after a semicolon.
     *
     * @param sql the statement text
     * @return {@code true} for a single statement that starts with the select keyword, {@code false}
     *     otherwise
     */
    static boolean startsWithSelect(String sql) {
        int length = sql.length();
        int i = skipBlank(sql, 0);
        while (i >= 0 && i < length && sql.charAt(i) == '(') {
            i = skipBlank(sql, i + 1);
        }
        if (i < 0) {
            return false;
        }
        // The keyword must end there: "selection" and "select_1" are names, not a read.
        int keywordEnd = i + SELECT.length();
        if (!sql.regionMatches(true, i, SELECT, 0, SELECT.length())
            || (keywordEnd < length && Character.isJavaIdentifierPart(sql.charAt(keywordEnd)))) {
            return false;
        }
        // A semicolon inside a string literal also counts here, which errs on the safe side.
        int semicolon = sql.indexOf(';', keywordEnd);
        if (semicolon < 0) {
            return true;
        }
        return skipBlank(sql, semicolon + 1) == length;
    }

    /**
     * Skips whitespace, line comments and block comments.
     *
     * @param sql the statement text
     * @param from the index to start at
     * @return the index of the next character that is not blank, the text length when the rest is
     *     blank, or {@code -1} when a block comment is not terminated
     */
    private static int skipBlank(String sql, int from) {
        int length = sql.length();
        int i = from;
        while (i < length) {
            if (Character.isWhitespace(sql.charAt(i))) {
                i++;
            } else if (sql.startsWith("--", i)) {
                // A line comment may run to the end of the text, which leaves nothing to read.
                int end = sql.indexOf('\n', i);
                i = end < 0 ? length : end + 1;
            } else if (sql.startsWith("/*", i)) {
                int end = sql.indexOf("*/", i + 2);
                if (end < 0) {
                    return -1;
                }
                i = end + 2;
            } else {
                break;
            }
        }
        return i;
    }
}
