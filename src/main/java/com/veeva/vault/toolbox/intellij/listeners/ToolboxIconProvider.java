package com.veeva.vault.toolbox.intellij.listeners;

import com.intellij.ide.IconProvider;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.psi.PsiDirectory;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.veeva.vault.toolbox.intellij.language.MdlFile;
import com.veeva.vault.toolbox.intellij.project.ToolboxProject;
import icons.ToolboxIcons;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.*;
import java.io.File;

/**
 * Supplies Toolbox-specific icons for files and directories that belong to a Toolbox-enabled project.
 */
final class ToolboxIconProvider extends IconProvider {

	private static final Logger logger = LoggerFactory.getLogger(ToolboxIconProvider.class);

	private static final String VAULT_PACKAGE_FILE_NAME = "vaultpackage.xml";

	/**
	 * Resolves the icon to display for the supplied PSI element. Returns {@code null} when the element
	 * is not part of a Toolbox-enabled project or does not match a recognized Toolbox file or directory,
	 * allowing other icon providers to take over.
	 *
	 * @param element the PSI element whose icon is being requested.
	 * @param flags   IntelliJ icon flags (currently unused).
	 * @return the icon to use, or {@code null} to defer to other providers.
	 */
	@Override
	public @Nullable Icon getIcon(@NotNull PsiElement element, int flags) {
		try {
			ToolboxProject toolboxProject = ToolboxProject.getInstance(element.getProject());
			if (toolboxProject == null || !toolboxProject.isToolboxEnabled()) {
				return null;
			}

			if (element instanceof MdlFile) {
				return ToolboxIcons.Component;
			}

			if (element instanceof PsiFile psiFile) {
				if (VAULT_PACKAGE_FILE_NAME.equalsIgnoreCase(psiFile.getName())) {
					return ToolboxIcons.Xml;
				}
				return null;
			}

			if (element instanceof PsiDirectory psiDirectory) {
				return resolveDirectoryIcon(psiDirectory, toolboxProject);
			}

			return null;
		}
		catch (Exception exception) {
			logger.error(exception.getMessage(), exception);
			return null;
		}
	}

	/**
	 * Resolves the Toolbox icon associated with one of the well-known Toolbox project directories.
	 *
	 * @param psiDirectory   the directory whose icon is being resolved.
	 * @param toolboxProject the Toolbox project providing the well-known directory paths.
	 * @return the matching Toolbox icon, or {@code null} if the directory is not a recognized Toolbox directory.
	 */
	private @Nullable Icon resolveDirectoryIcon(@NotNull PsiDirectory psiDirectory, @NotNull ToolboxProject toolboxProject) {
		String directoryPath = psiDirectory.getVirtualFile().getPath();

		if (isSameDirectory(directoryPath, toolboxProject.getConfigDirectory())) {
			return ToolboxIcons.ConfigFolder;
		}
		if (isSameDirectory(directoryPath, toolboxProject.getLogsDirectory())) {
			return ToolboxIcons.LogsFolder;
		}
		if (isSameDirectory(directoryPath, toolboxProject.getMdlDirectory())) {
			return ToolboxIcons.ComponentFolder;
		}
		if (isSameDirectory(directoryPath, toolboxProject.getVpkDirectory())) {
			return ToolboxIcons.VpkFolder;
		}
		File toolboxDirectory = toolboxProject.getToolboxDirectory();
		if (toolboxDirectory != null && isSameDirectory(directoryPath, new File(toolboxDirectory, "sdk"))) {
			return ToolboxIcons.CodeFile;
		}
		if (isSameDirectory(directoryPath, toolboxDirectory)) {
			return ToolboxIcons.Configured;
		}
		return null;
	}

	/**
	 * Tells whether a virtual file path names the given directory, ignoring case. Both paths are compared in
	 * system-independent form, because {@link com.intellij.openapi.vfs.VirtualFile#getPath()} always uses
	 * forward slashes while {@link File#getPath()} uses backslashes on Windows.
	 *
	 * @param virtualFilePath the path of a virtual file
	 * @param directory       the directory to compare with, may be {@code null}
	 * @return {@code true} if both paths name the same directory
	 */
	private static boolean isSameDirectory(@NotNull String virtualFilePath, @Nullable File directory) {
		if (directory == null) {
			return false;
		}
		return FileUtil.toSystemIndependentName(virtualFilePath)
				.equalsIgnoreCase(FileUtil.toSystemIndependentName(directory.getPath()));
	}
}
