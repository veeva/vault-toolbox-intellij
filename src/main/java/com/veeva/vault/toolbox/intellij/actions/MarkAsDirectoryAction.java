package com.veeva.vault.toolbox.intellij.actions;

import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.veeva.vault.toolbox.intellij.project.ToolboxProject;
import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;

/**
 * Shared logic for actions that designate a project directory as one of the
 * Vault Toolbox roles (config, logs, MDL, or VPK). Subclasses implement
 * {@link #setDirectory(ToolboxProject, VirtualFile)} to assign the directory on the active
 * {@link ToolboxProject}; this class handles enablement and persistence.
 */
abstract class MarkAsDirectoryAction extends ToolboxAction {
	private static final Logger logger = LoggerFactory.getLogger(MarkAsDirectoryAction.class);

	/**
	 * Assigns the selected directory to the appropriate role on the given
	 * {@link ToolboxProject}.
	 *
	 * @param toolboxProject the toolbox project resolved from the triggering action event
	 * @param virtualFile    the directory selected by the user
	 */
	protected abstract void setDirectory(ToolboxProject toolboxProject, VirtualFile virtualFile);

	/**
	 * Records the selected directory against the active project and persists the change.
	 *
	 * @param anActionEvent the action event provided by the IntelliJ platform
	 */
	@Override
	public void actionPerformed(AnActionEvent anActionEvent) {
		try {
			ToolboxProject toolboxProject = toolboxProjectOf(anActionEvent);
			VirtualFile virtualFile = anActionEvent.getData(CommonDataKeys.VIRTUAL_FILE);
			if (virtualFile != null && virtualFile.isDirectory()
					&& toolboxProject != null && toolboxProject.isToolboxEnabled()) {
				setDirectory(toolboxProject, virtualFile);
				toolboxProject.saveAsync();
			}
		}
		catch (Exception exception) {
			logger.error(exception.getMessage(), exception);
		}
	}

	/**
	 * Enables and shows the action when the selection is a directory inside a linked
	 * project that has not already been assigned to one of the toolbox roles.
	 *
	 * @param anActionEvent the action event provided by the IntelliJ platform
	 */
	@Override
	public void update(@NotNull AnActionEvent anActionEvent) {
		super.update(anActionEvent);
		try {
			boolean isAvailable = false;
			ToolboxProject toolboxProject = toolboxProjectOf(anActionEvent);
			if (toolboxProject != null && toolboxProject.isToolboxEnabled()) {
				VirtualFile virtualFile = anActionEvent.getData(CommonDataKeys.VIRTUAL_FILE);
				if (virtualFile != null
						&& virtualFile.isDirectory()
						&& !ToolboxProject.isProjectFile(virtualFile, anActionEvent.getProject())
						&& !isAssignedToolboxDirectory(toolboxProject, virtualFile)) {
					isAvailable = true;
				}
			}
			anActionEvent.getPresentation().setEnabled(isAvailable);
			anActionEvent.getPresentation().setVisible(isAvailable);
		}
		catch (Exception exception) {
			logger.error(exception.getMessage(), exception);
		}
	}

	/**
	 * Reports whether the directory is already assigned to one of the toolbox roles
	 * (config, logs, MDL, or VPK) of the given project.
	 *
	 * @param toolboxProject the toolbox project resolved from the triggering action event
	 * @param virtualFile    the directory selected by the user
	 * @return {@code true} when the directory matches one of the assigned role directories
	 */
	private boolean isAssignedToolboxDirectory(ToolboxProject toolboxProject, VirtualFile virtualFile) {
		String path = virtualFile.getPath();
		return isSameDirectory(toolboxProject.getConfigDirectory(), path)
				|| isSameDirectory(toolboxProject.getLogsDirectory(), path)
				|| isSameDirectory(toolboxProject.getMdlDirectory(), path)
				|| isSameDirectory(toolboxProject.getVpkDirectory(), path);
	}

	/**
	 * Compares a role directory with a virtual file path. Virtual file paths always use
	 * {@code /}, while {@link File#getPath()} uses the platform separator (a backslash on
	 * Windows), so the role directory is converted to the system-independent form first.
	 *
	 * @param directory       the role directory, or {@code null} when it is not configured
	 * @param virtualFilePath the system-independent path of the selected virtual file
	 * @return {@code true} when both refer to the same path
	 */
	private static boolean isSameDirectory(File directory, String virtualFilePath) {
		return directory != null
				&& FileUtil.toSystemIndependentName(directory.getPath()).equals(virtualFilePath);
	}

}
