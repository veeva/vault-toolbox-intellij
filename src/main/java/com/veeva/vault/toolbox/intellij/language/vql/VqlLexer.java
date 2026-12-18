package com.veeva.vault.toolbox.intellij.language.vql;

import com.intellij.lexer.LexerBase;
import com.intellij.psi.TokenType;
import com.intellij.psi.tree.IElementType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Set;

/**
 * Hand-written lexer for VQL used purely for syntax highlighting and completion in the
 * VQL Console. It recognises keywords, identifiers, string and number literals, and
 * punctuation; it does not build a meaningful PSI tree (see {@link VqlParserDefinition}).
 */
public class VqlLexer extends LexerBase {

    /** A VQL keyword such as {@code SELECT}. */
    public static final IElementType KEYWORD = new IElementType("VQL_KEYWORD", VqlLanguage.INSTANCE);
    /** An object, field, or relationship name. */
    public static final IElementType IDENTIFIER = new IElementType("VQL_IDENTIFIER", VqlLanguage.INSTANCE);
    /** A single-quoted string literal, which may contain backslash-escaped quotes. */
    public static final IElementType STRING = new IElementType("VQL_STRING", VqlLanguage.INSTANCE);
    /** A number literal. */
    public static final IElementType NUMBER = new IElementType("VQL_NUMBER", VqlLanguage.INSTANCE);
    /** A comparison or arithmetic operator character. */
    public static final IElementType OPERATOR = new IElementType("VQL_OPERATOR", VqlLanguage.INSTANCE);
    /** A comma between fields or values. */
    public static final IElementType COMMA = new IElementType("VQL_COMMA", VqlLanguage.INSTANCE);
    /** An opening or closing parenthesis. */
    public static final IElementType PARENS = new IElementType("VQL_PARENS", VqlLanguage.INSTANCE);
    /** The dot in a relationship lookup such as {@code country__cr.name__v}. */
    public static final IElementType DOT = new IElementType("VQL_DOT", VqlLanguage.INSTANCE);

    /** Recognised VQL keywords, options, and function names (compared case-insensitively). */
    static final Set<String> KEYWORDS = Set.of(
            "select", "from", "where", "and", "or", "not", "in", "like", "between",
            "order", "by", "asc", "desc", "nulls", "first", "last",
            "limit", "offset", "skip", "pagesize", "maxrows",
            "group", "having", "as", "contains", "find", "scope", "typeof",
            "when", "then", "else", "end", "null", "true", "false",
            "pageoffset", "show", "targets", "fields", "relationships", "all", "content", "properties",
            "rank", "allversions", "latestversion", "favorites", "recent",
            "caseinsensitive", "longtext", "richtext", "statetype", "todisplayformat", "tolabel", "toname",
            "trim", "filename", "filesize", "mimetype", "md5checksum",
            "deletedstate", "obsoletestate", "steadystate", "supersededstate");

    /** The text being lexed. */
    private CharSequence buffer;
    /** The offset where lexing stops. */
    private int endOffset;
    /** The offset of the next character to read. */
    private int position;
    /** The start offset of the current token. */
    private int tokenStart;
    /** The end offset of the current token. */
    private int tokenEnd;
    /** The type of the current token, or {@code null} at the end. */
    private IElementType tokenType;

    /** Starts lexing a range of the buffer and reads the first token. */
    @Override
    public void start(@NotNull CharSequence buffer, int startOffset, int endOffset, int initialState) {
        this.buffer = buffer;
        this.endOffset = endOffset;
        this.position = startOffset;
        advance();
    }

    /** Returns {@code 0}; the lexer keeps no state between tokens. */
    @Override
    public int getState() {
        return 0;
    }

    /** Returns the type of the current token, or {@code null} at the end. */
    @Nullable
    @Override
    public IElementType getTokenType() {
        return tokenType;
    }

    /** Returns the start offset of the current token. */
    @Override
    public int getTokenStart() {
        return tokenStart;
    }

    /** Returns the end offset of the current token. */
    @Override
    public int getTokenEnd() {
        return tokenEnd;
    }

    /** Reads the next token: whitespace, a string, a number, a word, or one punctuation character. */
    @Override
    public void advance() {
        if (position >= endOffset) {
            tokenType = null;
            return;
        }

        tokenStart = position;
        char c = buffer.charAt(position);

        if (Character.isWhitespace(c)) {
            while (position < endOffset && Character.isWhitespace(buffer.charAt(position))) {
                position++;
            }
            tokenType = TokenType.WHITE_SPACE;
            tokenEnd = position;
            return;
        }

        if (c == '\'') {
            position = VqlText.endOfStringLiteral(buffer, position, endOffset);
            tokenType = STRING;
            tokenEnd = position;
            return;
        }

        if (Character.isDigit(c)) {
            position++;
            while (position < endOffset
                    && (Character.isDigit(buffer.charAt(position)) || buffer.charAt(position) == '.')) {
                position++;
            }
            tokenType = NUMBER;
            tokenEnd = position;
            return;
        }

        if (isWordStart(c)) {
            position++;
            while (position < endOffset && isWordPart(buffer.charAt(position))) {
                position++;
            }
            String word = buffer.subSequence(tokenStart, position).toString();
            tokenType = KEYWORDS.contains(word.toLowerCase()) ? KEYWORD : IDENTIFIER;
            tokenEnd = position;
            return;
        }

        position++;
        switch (c) {
            case ',':
                tokenType = COMMA;
                break;
            case '(':
            case ')':
                tokenType = PARENS;
                break;
            case '.':
                tokenType = DOT;
                break;
            case '=':
            case '<':
            case '>':
            case '!':
            case '+':
            case '-':
            case '*':
                tokenType = OPERATOR;
                break;
            default:
                tokenType = TokenType.BAD_CHARACTER;
                break;
        }
        tokenEnd = position;
    }

    /** Returns the text being lexed. */
    @NotNull
    @Override
    public CharSequence getBufferSequence() {
        return buffer;
    }

    /** Returns the offset where lexing stops. */
    @Override
    public int getBufferEnd() {
        return endOffset;
    }

    /**
     * Tells whether a character can start a word.
     *
     * @param c the character to check
     * @return {@code true} for letters and underscores
     */
    private static boolean isWordStart(char c) {
        return Character.isLetter(c) || c == '_';
    }

    /**
     * Tells whether a character can be part of a word.
     *
     * @param c the character to check
     * @return {@code true} for letters, digits, and underscores
     */
    private static boolean isWordPart(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }
}
