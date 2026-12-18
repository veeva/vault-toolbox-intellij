package com.veeva.vault.toolbox.intellij.actions;

import com.intellij.openapi.actionSystem.AnActionEvent;
import com.veeva.vault.toolbox.intellij.project.ToolboxProject;
import com.veeva.vault.toolbox.intellij.tasks.LinkProjectTask;
import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Links the active IntelliJ project to a Vault Toolbox configuration so that
 * Vault SDK and configuration tooling becomes available in the project.
 */
public class LinkProjectAction extends ToolboxAction {
	private static final Logger logger = LoggerFactory.getLogger(LinkProjectAction.class);

	/**
	 * Queues a {@link LinkProjectTask} when the project has not yet been linked.
	 *
	 * @param anActionEvent the action event provided by the IntelliJ platform
	 */
	@Override
	public void actionPerformed(AnActionEvent anActionEvent) {
		try {
			ToolboxProject toolboxProject = toolboxProjectOf(anActionEvent);
			if (toolboxProject != null && !toolboxProject.isToolboxEnabled()) {
				new LinkProjectTask(toolboxProject.getProject()).queue();
			}
		}
		catch (Exception exception) {
			logger.error(exception.getMessage(), exception);
		}
	}

	/**
	 * Shows the action only when the active project has not yet been linked.
	 *
	 * @param anActionEvent the action event provided by the IntelliJ platform
	 */
	@Override
	public void update(@NotNull AnActionEvent anActionEvent) {
		super.update(anActionEvent);
		try {
			boolean isAvailable = false;
			ToolboxProject toolboxProject = toolboxProjectOf(anActionEvent);
			if (toolboxProject != null && !toolboxProject.isToolboxEnabled()) {
				isAvailable = true;
			}
			anActionEvent.getPresentation().setEnabled(isAvailable);
			anActionEvent.getPresentation().setVisible(isAvailable);
		}
		catch (Exception exception) {
			logger.error(exception.getMessage(), exception);
		}
	}

}
