package com.veeva.vault.toolbox.intellij.language.vql;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Reformats a VQL statement for readability: each top-level clause on its own line,
 * one {@code SELECT} field per indented line, and top-level {@code AND}/{@code OR}
 * conditions in {@code WHERE} broken onto their own lines. Keywords are upper-cased,
 * including those inside subqueries; field and value text keep their original case.
 *
 * <p>The formatter is whitespace-, string-, and parenthesis-aware, so commas, keywords,
 * and connectors inside string literals or sub-queries are left untouched (sub-queries
 * stay inline on a single line). String literals may contain backslash-escaped quotes,
 * such as {@code 'Tom\'s and Jerry'}, and are never changed.</p>
 */
public final class VqlFormatter {

    /**
     * Prevents instantiation of this static utility.
     */
    private VqlFormatter() {
    }

    /** The indentation for fields and continued conditions. */
    private static final String INDENT = "    ";

    /** Single-word clauses that begin a new top-level line. {@code ORDER}/{@code GROUP} are handled as {@code ... BY}. */
    private static final Set<String> CLAUSE_KEYWORDS = Set.of(
            "select", "show", "from", "where", "having", "limit", "offset", "skip", "pagesize", "pageoffset",
            "maxrows", "find");

    /**
     * Keywords upper-cased wherever they appear as whole words outside strings: operators
     * and values, plus the clause keywords, which inside a subquery are not line breaks.
     */
    private static final Set<String> UPPER_CASE_KEYWORDS = Set.of(
            "and", "or", "not", "in", "is", "like", "between", "contains", "as",
            "null", "true", "false", "asc", "desc", "nulls", "first", "last", "by",
            "select", "show", "from", "where", "having", "limit", "offset", "skip", "pagesize", "pageoffset",
            "maxrows", "find", "order", "group",
            "targets", "fields", "relationships", "allversions", "latestversion", "favorites", "recent",
            "scope", "rank",
            "caseinsensitive", "longtext", "richtext", "statetype", "todisplayformat", "tolabel", "toname",
            "trim", "filename", "filesize", "mimetype", "md5checksum",
            "deletedstate", "obsoletestate", "steadystate", "supersededstate");

    /**
     * Formats a VQL statement.
     *
     * @param vql the statement to format, possibly {@code null}
     * @return the formatted query, or the input (whitespace-normalised) unchanged when it
     * does not look like a recognisable statement. Text before the first clause keyword
     * is kept on the first line rather than dropped.
     */
    public static String format(String vql) {
        if (vql == null) {
            return "";
        }
        String statement = normalizeWhitespace(vql).trim();
        if (statement.isEmpty()) {
            return statement;
        }

        List<int[]> bounds = clauseBoundaries(statement);
        if (bounds.isEmpty()) {
            return statement;
        }

        StringBuilder out = new StringBuilder();
        String leading = statement.substring(0, bounds.get(0)[0]).trim();
        if (!leading.isEmpty()) {
            out.append(upperKeywords(leading)).append(' ');
        }
        for (int clauseIndex = 0; clauseIndex < bounds.size(); clauseIndex++) {
            int start = bounds.get(clauseIndex)[0];
            int keywordLength = bounds.get(clauseIndex)[1];
            int end = (clauseIndex + 1 < bounds.size()) ? bounds.get(clauseIndex + 1)[0] : statement.length();

            String keyword = statement.substring(start, start + keywordLength).toUpperCase();
            String body = statement.substring(start + keywordLength, end).trim();

            if (clauseIndex > 0) {
                out.append('\n');
            }
            if (keyword.equals("SELECT")) {
                out.append("SELECT");
                appendFieldList(out, body);
            } else if (keyword.equals("WHERE")) {
                out.append("WHERE");
                appendConditions(out, body);
            } else {
                out.append(keyword);
                if (!body.isEmpty()) {
                    out.append(' ').append(upperKeywords(body));
                }
            }
        }
        return out.toString();
    }

    /**
     * Emits each top-level, comma-separated field on its own indented line.
     *
     * @param out  the formatted output
     * @param body the text between {@code SELECT} and the next clause
     */
    private static void appendFieldList(StringBuilder out, String body) {
        List<String> fields = VqlText.splitTopLevel(body, ',');
        for (int i = 0; i < fields.size(); i++) {
            String field = fields.get(i).trim();
            if (field.isEmpty()) {
                continue;
            }
            out.append('\n').append(INDENT).append(upperKeywords(field));
            if (i < fields.size() - 1) {
                out.append(',');
            }
        }
    }

    /**
     * Emits the first condition after {@code WHERE}, then each top-level AND/OR on its own indented line.
     *
     * @param out  the formatted output
     * @param body the text between {@code WHERE} and the next clause
     */
    private static void appendConditions(StringBuilder out, String body) {
        if (body.isEmpty()) {
            return;
        }
        List<String[]> conditions = splitConditions(body);
        for (int i = 0; i < conditions.size(); i++) {
            String connector = conditions.get(i)[0];
            String condition = conditions.get(i)[1].trim();
            if (i == 0) {
                out.append(' ').append(upperKeywords(condition));
            } else {
                out.append('\n').append(INDENT).append(connector).append(' ').append(upperKeywords(condition));
            }
        }
    }

    /**
     * Locates the start offset and length of each top-level clause keyword, in order.
     *
     * @param statement the whitespace-normalised statement
     * @return one {start, length} pair per clause keyword
     */
    private static List<int[]> clauseBoundaries(String statement) {
        String lower = statement.toLowerCase();
        List<int[]> result = new ArrayList<>();
        int depth = 0;
        int position = 0;
        int length = statement.length();
        while (position < length) {
            char character = statement.charAt(position);
            if (character == '\'') {
                position = VqlText.endOfStringLiteral(statement, position);
            } else if (character == '(') {
                depth++;
                position++;
            } else if (character == ')') {
                depth--;
                position++;
            } else if (depth == 0 && isWordStart(character) && boundaryBefore(statement, position)) {
                int wordEnd = position;
                while (wordEnd < length && isWordChar(statement.charAt(wordEnd))) {
                    wordEnd++;
                }
                String word = lower.substring(position, wordEnd);
                if (word.equals("order") || word.equals("group")) {
                    int nextWordStart = wordEnd;
                    while (nextWordStart < length && statement.charAt(nextWordStart) == ' ') {
                        nextWordStart++;
                    }
                    int nextWordEnd = nextWordStart;
                    while (nextWordEnd < length && isWordChar(statement.charAt(nextWordEnd))) {
                        nextWordEnd++;
                    }
                    if (lower.substring(nextWordStart, nextWordEnd).equals("by")) {
                        result.add(new int[]{position, nextWordEnd - position});
                        position = nextWordEnd;
                        continue;
                    }
                } else if (CLAUSE_KEYWORDS.contains(word)) {
                    result.add(new int[]{position, wordEnd - position});
                }
                position = wordEnd;
            } else {
                position++;
            }
        }
        return result;
    }

    /**
     * Splits on top-level {@code AND}/{@code OR}; each entry is {connector, conditionText} (first connector is empty).
     *
     * @param body the text after {@code WHERE}
     * @return the conditions with the connector before each
     */
    private static List<String[]> splitConditions(String body) {
        String lower = body.toLowerCase();
        List<String[]> parts = new ArrayList<>();
        int depth = 0;
        int last = 0;
        String connector = "";
        int position = 0;
        int length = body.length();
        while (position < length) {
            char character = body.charAt(position);
            if (character == '\'') {
                position = VqlText.endOfStringLiteral(body, position);
            } else if (character == '(') {
                depth++;
                position++;
            } else if (character == ')') {
                depth--;
                position++;
            } else if (depth == 0 && isWordStart(character) && boundaryBefore(body, position)) {
                int wordEnd = position;
                while (wordEnd < length && isWordChar(body.charAt(wordEnd))) {
                    wordEnd++;
                }
                String word = lower.substring(position, wordEnd);
                if (word.equals("and") || word.equals("or")) {
                    parts.add(new String[]{connector, body.substring(last, position)});
                    connector = word.toUpperCase();
                    last = wordEnd;
                }
                position = wordEnd;
            } else {
                position++;
            }
        }
        parts.add(new String[]{connector, body.substring(last)});
        return parts;
    }

    /**
     * Upper-cases {@link #UPPER_CASE_KEYWORDS} appearing as whole words, leaving string
     * literals and identifiers alone.
     *
     * @param text the clause text to change
     * @return the text with its keywords upper-cased
     */
    private static String upperKeywords(String text) {
        StringBuilder builder = new StringBuilder(text.length());
        int position = 0;
        int length = text.length();
        while (position < length) {
            char character = text.charAt(position);
            if (character == '\'') {
                int end = VqlText.endOfStringLiteral(text, position);
                builder.append(text, position, end);
                position = end;
            } else if (isWordStart(character) && boundaryBefore(text, position)) {
                int wordEnd = position;
                while (wordEnd < length && isWordChar(text.charAt(wordEnd))) {
                    wordEnd++;
                }
                String word = text.substring(position, wordEnd);
                builder.append(UPPER_CASE_KEYWORDS.contains(word.toLowerCase()) ? word.toUpperCase() : word);
                position = wordEnd;
            } else {
                builder.append(character);
                position++;
            }
        }
        return builder.toString();
    }

    /**
     * Collapses runs of whitespace to a single space, preserving content inside string literals.
     *
     * @param text the text to normalise
     * @return the text with single spaces between tokens
     */
    private static String normalizeWhitespace(String text) {
        StringBuilder builder = new StringBuilder(text.length());
        boolean previousWasSpace = false;
        int position = 0;
        while (position < text.length()) {
            char character = text.charAt(position);
            if (character == '\'') {
                int end = VqlText.endOfStringLiteral(text, position);
                builder.append(text, position, end);
                position = end;
                previousWasSpace = false;
                continue;
            }
            if (Character.isWhitespace(character)) {
                if (!previousWasSpace) {
                    builder.append(' ');
                    previousWasSpace = true;
                }
            } else {
                builder.append(character);
                previousWasSpace = false;
            }
            position++;
        }
        return builder.toString();
    }

    /**
     * Tells whether the character before an index ends a word, so a word can start there.
     *
     * @param text  the text to check
     * @param index the index of a candidate word start
     * @return {@code true} at the start of the text or after a non-word character
     */
    private static boolean boundaryBefore(String text, int index) {
        return index == 0 || !isWordChar(text.charAt(index - 1));
    }

    /**
     * Tells whether a character can start a VQL word.
     *
     * @param character the character to check
     * @return {@code true} for letters and underscores
     */
    private static boolean isWordStart(char character) {
        return Character.isLetter(character) || character == '_';
    }

    /**
     * Tells whether a character can be part of a VQL word.
     *
     * @param character the character to check
     * @return {@code true} for letters, digits, and underscores
     */
    private static boolean isWordChar(char character) {
        return VqlText.isWordChar(character);
    }
}
