package com.veeva.vault.toolbox.intellij.ui;

import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.options.ShowSettingsUtil;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowFactory;
import com.intellij.ui.content.Content;
import com.intellij.ui.content.ContentFactory;
import com.veeva.vault.toolbox.intellij.project.ToolboxProject;
import com.veeva.vault.toolbox.intellij.settings.AppSettingsConfigurable;
import icons.ToolboxIcons;
import org.jetbrains.annotations.NotNull;

import javax.swing.*;
import java.util.List;

import java.awt.Component;
import java.awt.Dimension;

/**
 * Factory class for creating and managing the Vault Toolbox tool window.
 * This class is "DumbAware", meaning it can be active while the project is being indexed.
 */
final class ToolWindowPanel implements ToolWindowFactory, DumbAware {

	/**
	 * Wrapper to enforce a strict minimum visual layout size while allowing the parent to shrink smaller,
	 * causing the layout to clip rather than squishing child components and triggering layout loop bugs.
	 */
	private static class ClippingWrapper extends JPanel {
		private final Component child;

		/**
		 * Wraps a component in a panel with no layout manager. Absolute positioning stops Swing from
		 * squishing the child when the tool window gets smaller than the child's minimum size.
		 *
		 * @param child the component to wrap
		 */
		public ClippingWrapper(Component child) {
			super(null);
			this.child = child;
			add(child);
		}

		/**
		 * Sizes the child to fill this panel, but never below 400 by 240 pixels, so a smaller panel
		 * clips the child instead of shrinking it.
		 */
		@Override
		public void doLayout() {
			int childWidth = Math.max(getWidth(), 400);
			int childHeight = Math.max(getHeight(), 240);
			child.setBounds(0, 0, childWidth, childHeight);
		}

		/**
		 * Reports a zero minimum size so the parent is free to shrink this panel.
		 *
		 * @return a zero-sized dimension
		 */
		@Override
		public Dimension getMinimumSize() {
			return new Dimension(0, 0);
		}

		/**
		 * Reports the child's preferred size as this panel's preferred size.
		 *
		 * @return the preferred size of the wrapped child
		 */
		@Override
		public Dimension getPreferredSize() {
			return child.getPreferredSize();
		}
	}

	/**
	 * Performs additional initialization when the tool window is created.
	 * Sets the tool window in the {@link ToolboxProject} and updates its icon based on the connection status.
	 *
	 * @param toolWindow The tool window instance being initialized.
	 */
	@Override
	public void init(@NotNull ToolWindow toolWindow) {
		ToolWindowFactory.super.init(toolWindow);
		ToolboxProject toolboxProject = ToolboxProject.getInstance(toolWindow.getProject());
		toolboxProject.setToolWindow(toolWindow);
		toolWindow.setIcon(toolboxProject.isConnected() ? ToolboxIcons.Connected : ToolboxIcons.Disconnected);
	}

	/**
	 * Creates the content for the tool window.
	 * This method initializes the {@link ToolWindowContent} and adds it to the tool window's content manager.
	 *
	 * @param project    The current project.
	 * @param toolWindow The tool window instance.
	 */
	@Override
	public void createToolWindowContent(@NotNull Project project, @NotNull ToolWindow toolWindow) {
		ToolWindowContent toolWindowContent = new ToolWindowContent(toolWindow, project);
		ClippingWrapper wrapper = new ClippingWrapper(toolWindowContent.getContentPanel());
		Content content = ContentFactory.getInstance().createContent(wrapper, "", false);
		toolWindow.getContentManager().addContent(content);

		AnAction settingsAction = new AnAction("Settings", "Open Vault Toolbox Settings", ToolboxIcons.Gear) {
			/**
			 * Opens the Vault Toolbox page of the IDE settings dialog.
			 *
			 * @param event the action event
			 */
			@Override
			public void actionPerformed(@NotNull AnActionEvent event) {
				ShowSettingsUtil.getInstance().showSettingsDialog(project, AppSettingsConfigurable.class);
			}
		};
		toolWindow.setTitleActions(List.of(settingsAction));
		toolWindow.setAdditionalGearActions(new DefaultActionGroup(ApiVersionActions.createGroup(), ApiTokenActions.createGroup()));
	}

	/**
	 * Determines if the tool window should be available based on whether the Toolbox is enabled for the project.
	 *
	 * @param project The current project.
	 * @return true if the tool window should be shown.
	 */
	@Override
	public boolean shouldBeAvailable(@NotNull Project project) {
		ToolboxProject toolboxProject = ToolboxProject.getInstance(project);
		return toolboxProject != null && toolboxProject.isToolboxEnabled();
	}

	/**
	 * Internal class to manage the content components of the Tool Window.
	 */
	private static class ToolWindowContent {
		private final ToolboxProjectPanel contentPanel;
		private final ToolboxProject toolboxProject;
		private final ToolWindow toolWindow;
		private final Project project;

		/**
		 * Initializes the content panel for the tool window.
		 *
		 * @param toolWindow The tool window instance.
		 * @param project    The current project.
		 */
		public ToolWindowContent(ToolWindow toolWindow, Project project) {
			this.toolWindow = toolWindow;
			this.project = project;
			this.toolboxProject = ToolboxProject.getInstance(project);
			this.contentPanel = new ToolboxProjectPanel(project);
		}

		/**
		 * @return The main UI panel for the toolbox.
		 */
		public JPanel getContentPanel() {
			return contentPanel;
		}
	}
}
