package com.veeva.vault.toolbox.intellij.language.formatter;

import com.intellij.formatting.Alignment;
import com.intellij.formatting.Block;
import com.intellij.formatting.ChildAttributes;
import com.intellij.formatting.Indent;
import com.intellij.formatting.Spacing;
import com.intellij.formatting.SpacingBuilder;
import com.intellij.formatting.Wrap;
import com.intellij.lang.ASTNode;
import com.intellij.psi.formatter.common.AbstractBlock;
import com.intellij.psi.tree.TokenSet;
import com.veeva.vault.toolbox.intellij.language.MdlTokenSets;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Formatting block representing a single MDL AST node. Children that introduce a
 * new indentation level (per {@link MdlTokenSets#INDENT_TOKEN_TYPES}) get a
 * normal indent; everything else is laid out flush.
 */
class MdlBlock extends AbstractBlock {
    private final SpacingBuilder spacingBuilder;
    private final Indent indent;

    /**
     * Creates a formatting block for an MDL AST node.
     *
     * @param node           the AST node this block covers
     * @param wrap           the wrap applied to this block, may be {@code null}
     * @param alignment      the alignment applied to this block, may be {@code null}
     * @param spacingBuilder the spacing rules shared by every block in the file
     * @param indent         the indent of this block relative to its parent
     */
    protected MdlBlock(@NotNull ASTNode node, @Nullable Wrap wrap, @Nullable Alignment alignment,
                       SpacingBuilder spacingBuilder, Indent indent) {
        super(node, wrap, alignment);
        this.spacingBuilder = spacingBuilder;
        this.indent = indent;
    }

    /** Builds one child block per non-whitespace child node, indenting those whose type starts a new indentation level. */
    @Override
    protected List<Block> buildChildren() {
        List<Block> blocks = new ArrayList<>();
        for (ASTNode child : getNode().getChildren(null)) {
            if (TokenSet.WHITE_SPACE.contains(child.getElementType())) {
                continue;
            }
            blocks.add(new MdlBlock(child, getWrap(), getAlignment(), spacingBuilder, buildChildIndent(child)));
        }
        return blocks;
    }

    /**
     * Chooses the indent for a child node.
     *
     * @param child the child AST node
     * @return a normal indent when the child type is in {@link MdlTokenSets#INDENT_TOKEN_TYPES},
     * otherwise no indent
     */
    private Indent buildChildIndent(ASTNode child) {
        return MdlTokenSets.INDENT_TOKEN_TYPES.contains(child.getElementType())
                ? Indent.getNormalIndent()
                : Indent.getNoneIndent();
    }

    /**
     * Returns the indent for a child typed at {@code newChildIndex}: a normal indent when this
     * block's type is in {@link MdlTokenSets#INDENT_TOKEN_TYPES}, otherwise none.
     *
     * @param newChildIndex the index at which the new child is inserted (not used)
     * @return the child attributes with the chosen indent and no alignment
     */
    @Override
    public @NotNull ChildAttributes getChildAttributes(int newChildIndex) {
        Indent childIndent = MdlTokenSets.INDENT_TOKEN_TYPES.contains(getNode().getElementType())
                ? Indent.getNormalIndent()
                : Indent.getNoneIndent();
        return new ChildAttributes(childIndent, null);
    }

    /** Returns {@code true} when the node has no child nodes. */
    @Override
    public boolean isLeaf() {
        return getNode().getFirstChildNode() == null;
    }

    /** Returns the indent given to this block by its parent. */
    @Override
    public Indent getIndent() {
        return indent;
    }

    /**
     * Returns the spacing between two adjacent child blocks from the shared spacing rules.
     *
     * @param child1 the left child block, may be {@code null}
     * @param child2 the right child block
     * @return the spacing to apply, or {@code null} to leave it unchanged
     */
    @Nullable
    @Override
    public Spacing getSpacing(@Nullable Block child1, @NotNull Block child2) {
        return spacingBuilder.getSpacing(this, child1, child2);
    }
}
