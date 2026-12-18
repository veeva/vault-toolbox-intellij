package com.veeva.vault.toolbox.intellij.language;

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
import com.veeva.vault.toolbox.intellij.language.parser.MdlParser;
import com.veeva.vault.toolbox.intellij.language.psi.MdlTypes;
import org.jetbrains.annotations.NotNull;

/**
 * Wires the lexer, parser, and PSI factories for MDL together so the IntelliJ
 * platform can build a syntax tree from MDL source files.
 */
public class MdlParserDefinition implements ParserDefinition {
    public static final IFileElementType FILE = new IFileElementType(MdlLanguage.INSTANCE);

    /** Returns a new {@link MdlLexerAdapter}; the project is not used. */
    @NotNull
    @Override
    public Lexer createLexer(Project project) {
        return new MdlLexerAdapter();
    }

    /** Returns the MDL comment tokens so the platform treats them as comments. */
    @NotNull
    @Override
    public TokenSet getCommentTokens() {
        return MdlTokenSets.COMMENTS;
    }

    /** Returns an empty set, so the platform treats no MDL token as a string literal. */
    @NotNull
    @Override
    public TokenSet getStringLiteralElements() {
        return TokenSet.EMPTY;
    }

    /** Returns a new generated {@link MdlParser}; the project is not used. */
    @NotNull
    @Override
    public PsiParser createParser(final Project project) {
        return new MdlParser();
    }

    /** Returns {@link #FILE}, the root element type of MDL files. */
    @NotNull
    @Override
    public IFileElementType getFileNodeType() {
        return FILE;
    }

    /**
     * Creates the MDL PSI file for a document.
     *
     * @param viewProvider the view provider supplying the document content
     * @return a new {@link MdlFile}
     */
    @NotNull
    @Override
    public PsiFile createFile(@NotNull FileViewProvider viewProvider) {
        return new MdlFile(viewProvider);
    }

    /**
     * Creates the PSI element for a parsed AST node using the generated element factory.
     *
     * @param node the AST node produced by the parser
     * @return the PSI element that wraps {@code node}
     */
    @NotNull
    @Override
    public PsiElement createElement(ASTNode node) {
        return MdlTypes.Factory.createElement(node);
    }
}
