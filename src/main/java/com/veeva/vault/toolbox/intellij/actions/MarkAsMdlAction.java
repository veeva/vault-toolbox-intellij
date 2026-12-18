package com.veeva.vault.toolbox.intellij.actions;

import com.intellij.openapi.vfs.VirtualFile;
import com.veeva.vault.toolbox.intellij.project.ToolboxProject;

/**
 * Marks the selected directory as the Vault Toolbox MDL directory.
 */
public class MarkAsMdlAction extends MarkAsDirectoryAction {

	/**
	 * Records the selected directory as the project's MDL directory.
	 *
	 * @param toolboxProject the toolbox project resolved from the triggering action event
	 * @param virtualFile    the directory selected by the user
	 */
	@Override
	protected void setDirectory(ToolboxProject toolboxProject, VirtualFile virtualFile) {
		toolboxProject.setMdlDirectory(virtualFile);
	}

}
