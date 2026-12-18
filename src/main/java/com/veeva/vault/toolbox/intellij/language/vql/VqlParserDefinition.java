package com.veeva.vault.toolbox.intellij.language.vql;

import com.intellij.lang.ASTNode;
import com.intellij.lang.ParserDefinition;
import com.intellij.lang.PsiParser;
import com.intellij.lexer.Lexer;
import com.intellij.openapi.project.Project;
import com.intellij.psi.FileViewProvider;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.tree.IFileElementType;
import com.intellij.psi.tree.TokenSet;
import org.jetbrains.annotations.NotNull;

/**
 * Minimal parser definition for VQL. It produces a flat tree (all tokens under the file
 * node), which is sufficient to back an editor with syntax highlighting and completion.
 */
public class VqlParserDefinition implements ParserDefinition {

    /** The file element type for VQL. */
    public static final IFileElementType FILE = new IFileElementType(VqlLanguage.INSTANCE);

    private static final TokenSet STRINGS = TokenSet.create(VqlLexer.STRING);

    /** Returns a new {@link VqlLexer}; the project is not used. */
    @NotNull
    @Override
    public Lexer createLexer(Project project) {
        return new VqlLexer();
    }

    /** Returns an empty set because VQL has no comment tokens. */
    @NotNull
    @Override
    public TokenSet getCommentTokens() {
        return TokenSet.EMPTY;
    }

    /** Returns the set holding the VQL string token. */
    @NotNull
    @Override
    public TokenSet getStringLiteralElements() {
        return STRINGS;
    }

    /** Returns a parser that consumes every token under a single root marker, producing a flat tree. */
    @NotNull
    @Override
    public PsiParser createParser(final Project project) {
        return (root, builder) -> {
            var mark = builder.mark();
            while (!builder.eof()) {
                builder.advanceLexer();
            }
            mark.done(root);
            return builder.getTreeBuilt();
        };
    }

    /** Returns {@link #FILE}, the root element type of VQL documents. */
    @NotNull
    @Override
    public IFileElementType getFileNodeType() {
        return FILE;
    }

    /**
     * Creates the VQL PSI file for a document.
     *
     * @param viewProvider the view provider supplying the document content
     * @return a new {@link VqlFile}
     */
    @NotNull
    @Override
    public PsiFile createFile(@NotNull FileViewProvider viewProvider) {
        return new VqlFile(viewProvider);
    }

    /**
     * Always fails because the flat VQL tree has no composite nodes to wrap.
     *
     * @param node the AST node to wrap
     * @return never returns normally
     * @throws UnsupportedOperationException always
     */
    @NotNull
    @Override
    public PsiElement createElement(ASTNode node) {
        throw new UnsupportedOperationException("VQL uses a flat tree for highlighting only");
    }
}
