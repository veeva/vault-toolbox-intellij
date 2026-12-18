package com.veeva.vault.toolbox.intellij.language;

import com.intellij.lang.BracePair;
import com.intellij.lang.PairedBraceMatcher;
import com.intellij.psi.PsiFile;
import com.intellij.psi.tree.IElementType;
import com.veeva.vault.toolbox.intellij.language.psi.MdlTypes;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Provides paired-brace matching for MDL so the editor can highlight matching
 * parentheses, braces, quotes, and angle brackets, and auto-insert closing tokens.
 */
public class MdlBraceMatcher implements PairedBraceMatcher {
    /**
     * Returns the MDL brace pairs: parentheses (structural), braces, quotes and angle brackets.
     *
     * @return the paired tokens the editor matches and auto-closes
     */
    @Override
    public BracePair @NotNull [] getPairs() {
        return new BracePair[]{
                new BracePair(MdlTypes.START_PAREN, MdlTypes.END_PAREN, true),
                new BracePair(MdlTypes.START_BRACE, MdlTypes.END_BRACE, false),
                new BracePair(MdlTypes.START_QUOTE, MdlTypes.END_QUOTE, false),
                new BracePair(MdlTypes.OPEN_ANGLE_BRACKET, MdlTypes.CLOSED_ANGLE_BRACKET, false)
        };
    }

    /**
     * Allows a closing brace to be auto-inserted before any token.
     *
     * @param openingBraceType the type of the opening brace just typed
     * @param contextType      the type of the token after the caret, may be {@code null}
     * @return always {@code true}
     */
    @Override
    public boolean isPairedBracesAllowedBeforeType(@NotNull IElementType openingBraceType, @Nullable IElementType contextType) {
        return true;
    }

    /**
     * Treats the opening brace itself as the start of the code construct.
     *
     * @param psiFile            the file containing the brace
     * @param openingBraceOffset the offset of the opening brace
     * @return {@code openingBraceOffset} unchanged
     */
    @Override
    public int getCodeConstructStart(PsiFile psiFile, int openingBraceOffset) {
        return openingBraceOffset;
    }
}
