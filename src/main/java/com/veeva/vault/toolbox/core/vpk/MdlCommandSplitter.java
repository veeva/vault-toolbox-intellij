package com.veeva.vault.toolbox.core.vpk;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Splits raw MDL text into individual commands and parses each command's header
 * ({@code <VERB> <Type> <name>}).
 *
 * <p>Splitting happens at top-level {@code ;} characters only: a {@code ;} inside a single-quoted
 * string ({@code '...'}) is not a split point. Within a quoted string a backslash escapes the next
 * character, and a doubled quote ({@code ''}) is an escaped quote that does not end the string.
 */
public final class MdlCommandSplitter {

    /** The command verbs a header may start with; any other verb makes the header unparseable. */
    private static final Set<String> VALID_VERBS = Set.of("CREATE", "RECREATE", "ALTER", "DROP", "RENAME");

    /**
     * {@code <verb> <Type> [IF [NOT] EXISTS] <name>}: verb and type are letters, the optional MDL
     * operator is skipped, and the name allows letters, digits, underscores, and dots.
     */
    private static final Pattern HEADER_PATTERN = Pattern.compile(
            "^\\s*([A-Za-z]+)\\s+([A-Za-z]+)\\s+(?:IF\\s+(?:NOT\\s+)?EXISTS\\s+)?([A-Za-z0-9_.]+)",
            Pattern.CASE_INSENSITIVE);

    /** The Unicode byte order mark that some editors write at the start of a UTF-8 file. */
    private static final char BYTE_ORDER_MARK = '\uFEFF';

    /**
     * Prevents instantiation; this class only has static helpers.
     */
    private MdlCommandSplitter() {
    }

    /**
     * Splits {@code mdl} into individual commands at top-level {@code ;} characters and parses each
     * command's header.
     *
     * A leading byte order mark is ignored, so it is neither part of a command nor of its checksum.
     *
     * @param mdl the raw MDL text of a {@code .mdl} file
     * @return the parsed commands, in source order; empty fragments are dropped
     */
    public static List<MdlCommand> split(String mdl) {
        List<MdlCommand> commands = new ArrayList<>();
        String text = mdl != null && !mdl.isEmpty() && mdl.charAt(0) == BYTE_ORDER_MARK ? mdl.substring(1) : mdl;
        for (String fragment : splitFragments(text)) {
            commands.add(parseCommand(fragment));
        }
        return commands;
    }

    /**
     * Splits the raw text into trimmed, non-empty fragments at top-level {@code ;} characters.
     * Each fragment keeps its terminating {@code ;}.
     *
     * @param mdl the raw MDL text, may be {@code null}
     * @return the fragments in source order; empty if {@code mdl} is {@code null}
     */
    private static List<String> splitFragments(String mdl) {
        List<String> fragments = new ArrayList<>();
        if (mdl == null) {
            return fragments;
        }

        StringBuilder current = new StringBuilder();
        boolean inQuote = false;
        int length = mdl.length();

        for (int i = 0; i < length; i++) {
            char character = mdl.charAt(i);

            if (inQuote) {
                if (character == '\\' && i + 1 < length) {
                    current.append(character).append(mdl.charAt(i + 1));
                    i++;
                    continue;
                }
                if (character == '\'') {
                    if (i + 1 < length && mdl.charAt(i + 1) == '\'') {
                        current.append(character).append(mdl.charAt(i + 1));
                        i++;
                        continue;
                    }
                    inQuote = false;
                    current.append(character);
                    continue;
                }
                current.append(character);
                continue;
            }

            if (character == '\'') {
                inQuote = true;
                current.append(character);
                continue;
            }
            if (character == ';') {
                current.append(character);
                addFragment(fragments, current.toString());
                current.setLength(0);
                continue;
            }
            current.append(character);
        }
        addFragment(fragments, current.toString());

        return fragments;
    }

    /**
     * Adds a fragment to the list after trimming it, skipping it if nothing is left.
     *
     * @param fragments the list to add to
     * @param fragment the untrimmed fragment
     */
    private static void addFragment(List<String> fragments, String fragment) {
        String trimmed = fragment.trim();
        if (!trimmed.isEmpty()) {
            fragments.add(trimmed);
        }
    }

    /**
     * Parses a single command's header. Returns a command with {@code null} verb/type/name when the
     * header cannot be parsed or its verb is not one of {@link #VALID_VERBS}, keeping {@code text}
     * so callers can still identify the fragment.
     *
     * @param fragment one trimmed command fragment
     * @return the parsed command
     */
    private static MdlCommand parseCommand(String fragment) {
        Matcher matcher = HEADER_PATTERN.matcher(fragment);
        if (!matcher.find()) {
            return new MdlCommand(null, null, null, fragment);
        }

        String verb = matcher.group(1).toUpperCase(Locale.ROOT);
        if (!VALID_VERBS.contains(verb)) {
            return new MdlCommand(null, null, null, fragment);
        }

        String type = canonicalTypeName(matcher.group(2));
        String name = matcher.group(3);
        return new MdlCommand(verb, type, name, fragment);
    }

    /**
     * Returns an MDL component type name in its documented form: an uppercase first letter followed
     * by lowercase letters, for example {@code Picklist} or {@code Docfield}. This keeps the
     * {@code components/<Type>/} folder and duplicate detection independent of how the type was typed.
     *
     * @param typeName the type name as written in the MDL command
     * @return the canonical type name
     */
    private static String canonicalTypeName(String typeName) {
        String lowerCase = typeName.toLowerCase(Locale.ROOT);
        return Character.toUpperCase(lowerCase.charAt(0)) + lowerCase.substring(1);
    }
}
