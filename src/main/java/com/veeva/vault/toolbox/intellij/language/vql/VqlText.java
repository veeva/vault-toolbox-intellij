package com.veeva.vault.toolbox.intellij.language.vql;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the structure of VQL text without a full parser: string literals, parenthesized
 * groups, subqueries, and the object a query reads from. Every scan skips single-quoted
 * string literals, honouring escaped quotes such as {@code 'Tom\'s'} and {@code 'Tom''s'}, so keywords,
 * commas, and parentheses inside values are never mistaken for query syntax. The console,
 * the formatter, completion, and the Query Builder share these rules.
 */
public final class VqlText {

    /**
     * Matches the query target that follows a {@code FROM} keyword, skipping the target
     * options {@code ALLVERSIONS}, {@code LATESTVERSION}, {@code FAVORITES}, and
     * {@code RECENT}, as in {@code FROM ALLVERSIONS documents}.
     */
    private static final Pattern TARGET_AFTER_FROM = Pattern.compile(
            "\\s+(?:(?i:allversions|latestversion|favorites|recent)\\s+)*([A-Za-z_][A-Za-z0-9_]*)");

    /** Matches the {@code SELECT} keyword as a whole word at the start of the text, ignoring case. */
    private static final Pattern LEADING_SELECT = Pattern.compile("(?i)\\s*select(?![A-Za-z0-9_])");

    /**
     * Prevents instantiation of this static utility.
     */
    private VqlText() {
    }

    /**
     * Finds the end of a single-quoted string literal.
     *
     * @param text         the text containing the literal
     * @param openingQuote the index of the literal's opening quote
     * @return the index just past the closing quote, or the text length when the literal is unclosed
     */
    public static int endOfStringLiteral(CharSequence text, int openingQuote) {
        return endOfStringLiteral(text, openingQuote, text.length());
    }

    /**
     * Finds the end of a single-quoted string literal without reading past a limit, for
     * scanning one range of a larger buffer.
     *
     * @param text         the text containing the literal
     * @param openingQuote the index of the literal's opening quote
     * @param limit        the index to stop reading at
     * @return the index just past the closing quote, or {@code limit} when the literal is unclosed before it
     */
    public static int endOfStringLiteral(CharSequence text, int openingQuote, int limit) {
        int closingQuote = closingQuoteIndex(text, openingQuote, limit);
        return closingQuote < 0 ? limit : closingQuote + 1;
    }

    /**
     * Tells whether the whole text is exactly one complete string literal, such as
     * {@code 'Tom\'s'}. Text like {@code 'Tom's'} or a lone {@code '} is not.
     *
     * @param text the text to check
     * @return {@code true} when the text opens and closes one literal and nothing follows it
     */
    public static boolean isStringLiteral(String text) {
        return text.length() >= 2 && text.charAt(0) == '\'' && closingQuoteIndex(text, 0, text.length()) == text.length() - 1;
    }

    /**
     * Finds a keyword at parenthesis depth zero, outside string literals, at or after an index.
     *
     * @param vql  the query to search
     * @param word the lower-case keyword to find as a whole word
     * @param from the index to start searching at
     * @return the index of the keyword, or {@code -1} when it does not occur at the top level
     */
    public static int indexOfTopLevelWord(String vql, String word, int from) {
        String lower = vql.toLowerCase();
        int depth = 0;
        int index = from;
        while (index < vql.length()) {
            char character = vql.charAt(index);
            if (character == '\'') {
                index = endOfStringLiteral(vql, index);
                continue;
            }
            if (character == '(') {
                depth++;
            } else if (character == ')') {
                depth--;
            } else if (depth == 0 && isWordAt(lower, word, index)) {
                return index;
            }
            index++;
        }
        return -1;
    }

    /**
     * Splits text on a delimiter at parenthesis depth zero, ignoring delimiters inside
     * parentheses or string literals.
     *
     * @param input     the text to split
     * @param delimiter the delimiter character, such as a comma
     * @return the parts between top-level delimiters, untrimmed
     */
    public static List<String> splitTopLevel(String input, char delimiter) {
        List<String> parts = new ArrayList<>();
        int depth = 0;
        int last = 0;
        int index = 0;
        while (index < input.length()) {
            char character = input.charAt(index);
            if (character == '\'') {
                index = endOfStringLiteral(input, index);
                continue;
            }
            if (character == '(') {
                depth++;
            } else if (character == ')') {
                depth--;
            } else if (character == delimiter && depth == 0) {
                parts.add(input.substring(last, index));
                last = index + 1;
            }
            index++;
        }
        parts.add(input.substring(last));
        return parts;
    }

    /**
     * Finds the parenthesis that closes the one at the given index, skipping string literals.
     *
     * @param text            the text to search
     * @param openParenthesis the index of an opening parenthesis
     * @return the index of the matching closing parenthesis, or {@code -1} when it is unclosed
     */
    public static int matchingCloseParenthesis(String text, int openParenthesis) {
        int depth = 0;
        int index = openParenthesis;
        while (index < text.length()) {
            char character = text.charAt(index);
            if (character == '\'') {
                index = endOfStringLiteral(text, index);
                continue;
            }
            if (character == '(') {
                depth++;
            } else if (character == ')') {
                depth--;
                if (depth == 0) {
                    return index;
                }
            }
            index++;
        }
        return -1;
    }

    /**
     * Tells whether text, after any leading whitespace, starts with the {@code SELECT}
     * keyword as a whole word, ignoring case.
     *
     * @param text the text to check
     * @return {@code true} when the text is a query or subquery
     */
    public static boolean startsWithSelect(String text) {
        return LEADING_SELECT.matcher(text).lookingAt();
    }

    /**
     * Finds the object a query reads from: the target of the top-level {@code FROM}. The
     * {@code FROM} of a subquery, such as {@code (SELECT id FROM approved_countries__cr)},
     * names a relationship rather than the queried object, so it is skipped; so is any
     * {@code from} inside a string literal. Target options are skipped too, so
     * {@code FROM ALLVERSIONS documents} reads from {@code documents}.
     *
     * @param vql the query to inspect
     * @return the name after the top-level {@code FROM}, or {@code null} when there is none
     */
    public static String objectInFrom(String vql) {
        if (vql == null) {
            return null;
        }
        int from = indexOfTopLevelWord(vql, "from", 0);
        if (from < 0) {
            return null;
        }
        Matcher matcher = TARGET_AFTER_FROM.matcher(vql).region(from + "from".length(), vql.length());
        return matcher.lookingAt() ? matcher.group(1) : null;
    }

    /**
     * Tells whether a query target is a Vault object, whose records have the object record
     * page and can be updated through the object record API. Object names carry a
     * namespace suffix such as {@code __v}, {@code __c}, or {@code __sys}; other targets,
     * such as {@code documents}, {@code users}, or {@code relationships}, do not.
     *
     * @param target the query target, possibly {@code null}
     * @return {@code true} for a Vault object
     */
    public static boolean isVaultObject(String target) {
        return target != null && target.matches("[a-z0-9_]*[a-z0-9]__[a-z0-9]+");
    }

    /**
     * Tells whether a query target is documents or binders, whose rows open on the
     * document's Doc Info page.
     *
     * @param target the query target, possibly {@code null}
     * @return {@code true} for {@code documents}, {@code archived_documents}, or {@code binders}
     */
    public static boolean isDocumentTarget(String target) {
        return "documents".equals(target) || "archived_documents".equals(target) || "binders".equals(target);
    }

    /**
     * Lists the subqueries that enclose an offset, outermost first. Each entry is the text
     * inside the subquery's parentheses; an unclosed subquery runs to the end of the text,
     * so this works while the user is still typing it. Parentheses that group conditions or
     * hold an {@code IN} value list are not subqueries and are left out.
     *
     * @param text   the whole query
     * @param offset the caret offset
     * @return the body of each enclosing subquery, outermost first; empty at the top level
     */
    public static List<String> enclosingSubqueries(String text, int offset) {
        int end = Math.min(offset, text.length());
        Deque<Integer> openParentheses = new ArrayDeque<>();
        int index = 0;
        while (index < end) {
            char character = text.charAt(index);
            if (character == '\'') {
                index = endOfStringLiteral(text, index);
                continue;
            }
            if (character == '(') {
                openParentheses.push(index);
            } else if (character == ')' && !openParentheses.isEmpty()) {
                openParentheses.pop();
            }
            index++;
        }
        List<String> subqueries = new ArrayList<>();
        for (Iterator<Integer> outermostFirst = openParentheses.descendingIterator(); outermostFirst.hasNext(); ) {
            int open = outermostFirst.next();
            int close = matchingCloseParenthesis(text, open);
            String body = text.substring(open + 1, close < 0 ? text.length() : close);
            if (startsWithSelect(body)) {
                subqueries.add(body);
            }
        }
        return subqueries;
    }

    /**
     * Checks whether {@code word} appears at {@code index} in {@code lower} bounded by non-word characters.
     *
     * @param lower the lower-cased text to check
     * @param word  the lower-cased word to look for
     * @param index the index where the word should start
     * @return {@code true} when the word starts at the index and is not part of a longer word
     */
    public static boolean isWordAt(String lower, String word, int index) {
        if (!lower.startsWith(word, index)) {
            return false;
        }
        boolean boundedOnLeft = index == 0 || !isWordChar(lower.charAt(index - 1));
        int after = index + word.length();
        boolean boundedOnRight = after >= lower.length() || !isWordChar(lower.charAt(after));
        return boundedOnLeft && boundedOnRight;
    }

    /**
     * Checks whether a character can be part of a VQL identifier.
     *
     * @param character the character to check
     * @return {@code true} for letters, digits, and underscores
     */
    public static boolean isWordChar(char character) {
        return Character.isLetterOrDigit(character) || character == '_';
    }

    /**
     * Finds the quote that closes a string literal. VQL escapes a quote inside a literal
     * either with a backslash, {@code 'Tom\'s'}, or by doubling it, {@code 'Tom''s'}, so
     * neither closes the literal; a backslash escapes whatever character follows it.
     *
     * @param text         the text containing the literal
     * @param openingQuote the index of the literal's opening quote
     * @param limit        the index to stop reading at
     * @return the index of the closing quote, or {@code -1} when the literal is unclosed before the limit
     */
    private static int closingQuoteIndex(CharSequence text, int openingQuote, int limit) {
        int index = openingQuote + 1;
        while (index < limit) {
            char character = text.charAt(index);
            if (character == '\\') {
                index += 2;
            } else if (character == '\'') {
                if (index + 1 < limit && text.charAt(index + 1) == '\'') {
                    index += 2;
                    continue;
                }
                return index;
            } else {
                index++;
            }
        }
        return -1;
    }
}
