package com.veeva.vault.toolbox.intellij.language.psi;

import com.intellij.psi.tree.IElementType;
import com.veeva.vault.toolbox.intellij.language.MdlLanguage;
import org.jetbrains.annotations.NonNls;
import org.jetbrains.annotations.NotNull;

/**
 * Represents a leaf (lexer) token type produced by the MDL lexer. The overridden
 * {@link #toString()} prefixes the debug name so token types are easy to
 * distinguish from element types in IDE debugging tools.
 */
public class MdlTokenType extends IElementType {

    /**
     * Creates an MDL token type.
     *
     * @param debugName the name shown for this token type in PSI viewers and debug output
     */
    public MdlTokenType(@NotNull @NonNls String debugName) {
        super(debugName, MdlLanguage.INSTANCE);
    }

    /** Returns the debug name prefixed with {@code MdlTokenType.}. */
    @Override
    public String toString() {
        return "MdlTokenType." + super.toString();
    }
}
