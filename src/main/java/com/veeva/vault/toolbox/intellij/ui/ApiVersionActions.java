package com.veeva.vault.toolbox.intellij.ui;

import com.intellij.openapi.actionSystem.ActionGroup;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.Project;
import com.veeva.vault.toolbox.intellij.project.ToolboxProject;
import org.jetbrains.annotations.NotNull;

/**
 * The Vault API actions offered in the Vault Toolbox tool window's options menu: choosing the API version the
 * connection uses. Disabled until the project is connected to a Vault.
 */
final class ApiVersionActions {

    /**
     * Prevents instantiation of this utility class.
     */
    private ApiVersionActions() {
    }

    /**
     * Creates the group of Vault API actions under a "Vault API" heading.
     *
     * @return the action group
     */
    static ActionGroup createGroup() {
        DefaultActionGroup group = new DefaultActionGroup();
        group.addSeparator("Vault API");
        group.add(new ChangeApiVersionAction());
        return group;
    }

    /** Opens the API version picker for the connected Vault. */
    private static final class ChangeApiVersionAction extends DumbAwareAction {

        /**
         * Creates the action.
         */
        ChangeApiVersionAction() {
            super("Change API Version", "Choose the Vault API version requests to this Vault use", null);
        }

        /**
         * Updates the action on the event dispatch thread, because it only reads the connection state.
         *
         * @return {@link ActionUpdateThread#EDT}
         */
        @Override
        public @NotNull ActionUpdateThread getActionUpdateThread() {
            return ActionUpdateThread.EDT;
        }

        /**
         * Enabled when connected; the text names the version in use.
         *
         * @param event the action event
         */
        @Override
        public void update(@NotNull AnActionEvent event) {
            ToolboxProject toolboxProject = connectedProject(event);
            event.getPresentation().setEnabled(toolboxProject != null);
            event.getPresentation().setText(toolboxProject != null
                    ? "Change API Version (" + toolboxProject.getApiVersion() + ")" : "Change API Version");
        }

        /**
         * Opens the picker centered in the IDE window.
         *
         * @param event the action event
         */
        @Override
        public void actionPerformed(@NotNull AnActionEvent event) {
            ToolboxProject toolboxProject = connectedProject(event);
            if (toolboxProject != null) {
                ApiVersionPicker.show(toolboxProject, null);
            }
        }

        /**
         * Finds the connected Toolbox project behind an action event.
         *
         * @param event the action event
         * @return the project, or {@code null} when there is none or it is not connected to a Vault
         */
        private static ToolboxProject connectedProject(AnActionEvent event) {
            Project project = event.getProject();
            ToolboxProject toolboxProject = project != null ? ToolboxProject.getInstance(project) : null;
            return toolboxProject != null && toolboxProject.isConnected() ? toolboxProject : null;
        }
    }
}
