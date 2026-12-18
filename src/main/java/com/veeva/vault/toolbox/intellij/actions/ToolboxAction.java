package com.veeva.vault.toolbox.intellij.actions;

import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.veeva.vault.toolbox.intellij.project.ToolboxProject;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Base class for Vault Toolbox actions.
 * <p>
 * The IntelliJ platform shares one action instance across every open project
 * window and calls {@link #update(AnActionEvent)} on background threads, so this
 * class keeps no per-invocation state. Subclasses resolve the
 * {@link ToolboxProject} for each event with {@link #toolboxProjectOf(AnActionEvent)}
 * and hold it in local variables. Subclasses must invoke {@code super.update}
 * so the default (hidden, disabled) presentation is applied before they apply
 * their own enablement rules.
 */
public abstract class ToolboxAction extends AnAction {
	private static final Logger logger = LoggerFactory.getLogger(ToolboxAction.class);

	/**
	 * Returns the thread on which {@link #update(AnActionEvent)} is invoked. Background
	 * threading is used so project state lookups do not block the EDT.
	 */
	@Override
	public @NotNull ActionUpdateThread getActionUpdateThread() {
		return ActionUpdateThread.BGT;
	}

	/**
	 * Resolves the {@link ToolboxProject} for the project window that raised the event.
	 *
	 * @param anActionEvent the action event provided by the IntelliJ platform
	 * @return the toolbox project of the event's project, or {@code null} when there is
	 *         no project or it cannot be resolved
	 */
	protected @Nullable ToolboxProject toolboxProjectOf(@NotNull AnActionEvent anActionEvent) {
		try {
			return ToolboxProject.getInstance(anActionEvent.getProject());
		}
		catch (Exception exception) {
			logger.error(exception.getMessage(), exception);
			return null;
		}
	}

	/**
	 * Applies the default (hidden, disabled) presentation. Subclasses override this
	 * method to opt in to visibility based on the current selection.
	 *
	 * @param anActionEvent the action event provided by the IntelliJ platform
	 */
	@Override
	public void update(@NotNull AnActionEvent anActionEvent) {
		super.update(anActionEvent);
		anActionEvent.getPresentation().setEnabled(false);
		anActionEvent.getPresentation().setVisible(false);
	}

}
