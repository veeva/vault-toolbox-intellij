package com.veeva.vault.toolbox.intellij.language;

import com.intellij.lexer.FlexAdapter;

/**
 * Adapts the JFlex-generated MDL lexer to the IntelliJ {@link com.intellij.lexer.Lexer}
 * interface.
 */
public class MdlLexerAdapter extends FlexAdapter {
    /** Wraps a new generated {@code MdlLexer} that reads no initial input. */
    public MdlLexerAdapter() {
        super(new MdlLexer(null));
    }
}
