package com.veeva.vault.toolbox.intellij.ui;

import javax.swing.*;
import javax.swing.tree.DefaultTreeCellRenderer;
import java.awt.*;

/**
 * Custom renderer for {@link ToolboxTreeNode} objects.
 * Sets the display text and icon based on the node's properties.
 */
public class ToolboxTreeNodeRenderer extends DefaultTreeCellRenderer {

	/**
	 * Renders a tree row, taking the text and icon from the node when it is a {@link ToolboxTreeNode}
	 * and clearing the non-selection background so the row blends with the tree.
	 *
	 * @param tree the tree being painted
	 * @param value the node for the row
	 * @param isSelected whether the row is selected
	 * @param expanded whether the node is expanded
	 * @param leaf whether the node is a leaf
	 * @param row the row index
	 * @param hasFocus whether the row has focus
	 * @return this renderer, configured for the row
	 */
	@Override
	public Component getTreeCellRendererComponent(JTree tree, Object value,
												  boolean isSelected, boolean expanded, boolean leaf, int row,
												  boolean hasFocus) {
		super.getTreeCellRendererComponent(tree, value, isSelected, expanded, leaf, row, hasFocus);

		if (value instanceof ToolboxTreeNode iconNode) {
			setText(iconNode.getText());
			setIcon(iconNode.getIcon());
		}
		
		setBackgroundNonSelectionColor(null);
		setBackground(null);
		return this;
	}
}
