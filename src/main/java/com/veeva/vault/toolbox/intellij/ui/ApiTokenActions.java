package com.veeva.vault.toolbox.intellij.ui;

import com.intellij.openapi.actionSystem.ActionGroup;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.Project;
import com.veeva.vault.toolbox.intellij.credentials.ApiAccessTokenSession;
import com.veeva.vault.toolbox.intellij.project.ToolboxProject;
import org.jetbrains.annotations.NotNull;

/**
 * The API token actions offered in the Vault Toolbox tool window's options menu and from the status pill in the
 * Vault Info panel: renew or generate a token, set its expiration date, and manage the user's tokens. Actions are
 * disabled until the project is connected to a Vault.
 */
final class ApiTokenActions {

    /**
     * Prevents instantiation of this utility class.
     */
    private ApiTokenActions() {
    }

    /**
     * Creates the group of API token actions under an "API Tokens" heading.
     *
     * @return the action group
     */
    static ActionGroup createGroup() {
        DefaultActionGroup group = new DefaultActionGroup();
        group.addSeparator("API Tokens");
        group.add(new RenewOrGenerateTokenAction());
        group.add(new ChangeExpirationDateAction());
        group.add(new ManageTokensAction());
        return group;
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

    /**
     * Base for the API token actions: updated on the event dispatch thread, because they only read the current
     * connection state.
     */
    private abstract static class ApiTokenAction extends DumbAwareAction {

        /**
         * Creates the action.
         *
         * @param text        the menu text
         * @param description the status bar description
         */
        ApiTokenAction(String text, String description) {
            super(text, description, null);
        }

        /**
         * Updates the action on the event dispatch thread.
         *
         * @return {@link ActionUpdateThread#EDT}
         */
        @Override
        public @NotNull ActionUpdateThread getActionUpdateThread() {
            return ActionUpdateThread.EDT;
        }
    }

    /** Renews the token behind the connection, or generates one when the connection uses a password or session ID. */
    private static final class RenewOrGenerateTokenAction extends ApiTokenAction {

        /**
         * Creates the action.
         */
        RenewOrGenerateTokenAction() {
            super("Renew API Token", "Generate a new API token with a new expiration date and sign in with it");
        }

        /**
         * Shows "Renew API Token" for token connections and "Generate API Token" otherwise, enabled when connected.
         *
         * @param event the action event
         */
        @Override
        public void update(@NotNull AnActionEvent event) {
            ToolboxProject toolboxProject = connectedProject(event);
            boolean tokenConnection = toolboxProject != null && toolboxProject.getApiAccessTokenSession() != null;
            event.getPresentation().setText(tokenConnection || toolboxProject == null ? "Renew API Token" : "Generate API Token");
            event.getPresentation().setEnabled(toolboxProject != null);
        }

        /**
         * Starts the renewal or generation.
         *
         * @param event the action event
         */
        @Override
        public void actionPerformed(@NotNull AnActionEvent event) {
            ToolboxProject toolboxProject = connectedProject(event);
            if (toolboxProject != null) {
                ApiAccessTokenRenewal.startRenewal(toolboxProject);
            }
        }
    }

    /** Lets the user enter or correct the expiration date of the token behind the connection. */
    private static final class ChangeExpirationDateAction extends ApiTokenAction {

        /**
         * Creates the action.
         */
        ChangeExpirationDateAction() {
            super("Set Token Expiration Date", "Enter the expiration date shown on your user profile in Vault");
        }

        /**
         * Shown only for token connections; reads "Change" once a date is known.
         *
         * @param event the action event
         */
        @Override
        public void update(@NotNull AnActionEvent event) {
            ToolboxProject toolboxProject = connectedProject(event);
            ApiAccessTokenSession tokenSession = toolboxProject != null ? toolboxProject.getApiAccessTokenSession() : null;
            event.getPresentation().setVisible(tokenSession != null);
            event.getPresentation().setText(tokenSession != null && tokenSession.getExpirationDate() != null
                    ? "Change Token Expiration Date" : "Set Token Expiration Date");
        }

        /**
         * Opens the expiration date prompt.
         *
         * @param event the action event
         */
        @Override
        public void actionPerformed(@NotNull AnActionEvent event) {
            ToolboxProject toolboxProject = connectedProject(event);
            if (toolboxProject != null) {
                ApiAccessTokenRenewal.changeExpirationDate(toolboxProject, () -> { });
            }
        }
    }

    /** Opens the list of the user's API tokens on the connected Vault. */
    private static final class ManageTokensAction extends ApiTokenAction {

        /**
         * Creates the action.
         */
        ManageTokensAction() {
            super("Manage API Tokens", "List, review, and delete your API tokens on this Vault");
        }

        /**
         * Enabled when connected.
         *
         * @param event the action event
         */
        @Override
        public void update(@NotNull AnActionEvent event) {
            event.getPresentation().setEnabled(connectedProject(event) != null);
        }

        /**
         * Opens the token manager.
         *
         * @param event the action event
         */
        @Override
        public void actionPerformed(@NotNull AnActionEvent event) {
            ToolboxProject toolboxProject = connectedProject(event);
            if (toolboxProject != null) {
                new MyApiAccessTokensDialog(toolboxProject).show();
            }
        }
    }
}
