package com.veeva.vault.toolbox.intellij.ui;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.ValidationInfo;
import com.intellij.ui.AnimatedIcon;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.FormBuilder;
import com.veeva.vault.toolbox.intellij.project.ToolboxProject;
import com.veeva.vault.vapil.api.model.response.QueryResponse;
import com.veeva.vault.vapil.api.request.QueryRequest;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.intellij.openapi.ui.ComboBox;

import javax.swing.*;
import java.awt.*;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Dialog for creating a new SDK Profiler Session in Veeva Vault.
 * Allows users to specify a session label, a targeted user (or all users), and an optional description.
 */
public class CreateProfilerSessionDialog extends DialogWrapper {
    private static final Logger logger = LoggerFactory.getLogger(CreateProfilerSessionDialog.class);
    private static final String ALL_USERS = "All Users";
    private final ToolboxProject toolboxProject;
    private JBTextField labelField;
    private ComboBox<String> userComboBox;
    private JTextArea descriptionArea;
    private JBLabel userLoadStatusLabel;
    private Map<String, String> userMap = new HashMap<>();

    /**
     * The active users read from Vault, and why reading them stopped early, if it did.
     *
     * @param usernamesToIds the active usernames mapped to their user IDs, in query order
     * @param failureReason  why the users couldn't all be read, or null when every page was read
     */
    private record ActiveUsers(Map<String, String> usernamesToIds, @Nullable String failureReason) {
    }

    /**
     * Initializes the dialog with the given project context.
     *
     * @param toolboxProject The toolbox project context.
     */
    public CreateProfilerSessionDialog(ToolboxProject toolboxProject) {
        super(toolboxProject.getProject(), true);
        this.toolboxProject = toolboxProject;
        init();
        setTitle("Create SDK Profiler Session");
        loadUsers();
    }

    /**
     * Builds the form with the session label, user and description.
     *
     * @return the form
     */
    @Nullable
    @Override
    protected JComponent createCenterPanel() {
        labelField = new JBTextField();
        userComboBox = new ComboBox<>();
        descriptionArea = new JTextArea(5, 20);
        userLoadStatusLabel = new JBLabel();

        JPanel panel = FormBuilder.createFormBuilder()
                .addLabeledComponent("Label:", labelField)
                .addLabeledComponent("User:", userComboBox)
                .addComponentToRightColumn(userLoadStatusLabel)
                .addLabeledComponent("Description:", new JBScrollPane(descriptionArea))
                .getPanel();
        panel.setPreferredSize(new Dimension(500, 400));

        return panel;
    }

    /**
     * Loads the active users from Vault on a pooled thread to fill the user dropdown, showing a loading
     * status below it meanwhile and a warning if loading fails. "All Users" is always the first choice
     * and can be picked while users load. The result is posted with {@link ModalityState#any()}: this runs
     * from the constructor, before the dialog has a window, so the dialog's own modality isn't known yet,
     * and a non-modal state would hold the result back until the dialog closed.
     */
    private void loadUsers() {
        userComboBox.addItem(ALL_USERS);
        userMap.put(ALL_USERS, null);
        userLoadStatusLabel.setIcon(new AnimatedIcon.Default());
        userLoadStatusLabel.setText("Loading users");

        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            ActiveUsers activeUsers;
            if (toolboxProject.prepareRequestFromBackground()) {
                try {
                    activeUsers = queryActiveUsers();
                } catch (Exception queryFailure) {
                    logger.warn("Could not load the active users for the profiler session", queryFailure);
                    activeUsers = new ActiveUsers(Map.of(), FailureText.of(queryFailure));
                }
            } else {
                activeUsers = new ActiveUsers(Map.of(), "Not connected to Vault");
            }
            ActiveUsers loadedUsers = activeUsers;
            ApplicationManager.getApplication().invokeLater(() -> {
                if (!isDisposed()) {
                    showLoadedUsers(loadedUsers);
                }
            }, ModalityState.any());
        });
    }

    /**
     * Adds the loaded users to the dropdown, then hides the loading status, or replaces it with a warning
     * when Vault didn't return every user.
     *
     * @param activeUsers the users read from Vault
     */
    private void showLoadedUsers(ActiveUsers activeUsers) {
        for (Map.Entry<String, String> activeUser : activeUsers.usernamesToIds().entrySet()) {
            userComboBox.addItem(activeUser.getKey());
            userMap.put(activeUser.getKey(), activeUser.getValue());
        }
        if (activeUsers.failureReason() == null) {
            userLoadStatusLabel.setIcon(null);
            userLoadStatusLabel.setText("");
            userLoadStatusLabel.setVisible(false);
            return;
        }
        userLoadStatusLabel.setIcon(AllIcons.General.Warning);
        userLoadStatusLabel.setText(activeUsers.usernamesToIds().isEmpty()
                ? "Couldn't load users. You can still profile all users"
                : "Couldn't load all users. Some may be missing");
        userLoadStatusLabel.setToolTipText(activeUsers.failureReason());
    }

    /**
     * Queries every active user in the Vault, following the result pages until the last one.
     * Stops at the first failed page and keeps the users read so far.
     *
     * @return the active usernames mapped to their user IDs, in query order, and why reading stopped early
     */
    private ActiveUsers queryActiveUsers() {
        Map<String, String> activeUsers = new LinkedHashMap<>();
        QueryRequest request = toolboxProject.getVaultClient().newRequest(QueryRequest.class);
        QueryResponse response = request.query("SELECT id, username__sys FROM user__sys WHERE status__v = 'active__v'");
        while (response != null && !response.isFailure()) {
            if (response.getData() != null) {
                for (QueryResponse.QueryResult result : response.getData()) {
                    activeUsers.put(result.getString("username__sys"), result.getString("id"));
                }
            }
            QueryResponse.ResponseDetails details = response.getResponseDetails();
            String nextPage = details != null ? details.getNextPage() : null;
            if (nextPage == null) {
                return new ActiveUsers(activeUsers, null);
            }
            response = request.queryByPage(nextPage);
        }
        String reason = response != null ? response.getResponseMessage() : null;
        return new ActiveUsers(activeUsers, reason != null && !reason.isBlank() ? reason : "Vault returned no details");
    }

    /**
     * Checks that the session has a label.
     *
     * @return the problem to show, or {@code null} when the form is valid
     */
    @Nullable
    @Override
    protected ValidationInfo doValidate() {
        if (labelField.getText().trim().isEmpty()) {
            return new ValidationInfo("Label is required", labelField);
        }
        return null;
    }

    /**
     * @return The session label entered by the user.
     */
    public String getLabel() {
        return labelField.getText().trim();
    }

    /**
     * @return The Vault user ID corresponding to the selected username, or null if "All Users" is selected.
     */
    public String getUserId() {
        String selectedUser = (String) userComboBox.getSelectedItem();
        return userMap.get(selectedUser);
    }

    /**
     * @return The session description entered by the user.
     */
    public String getDescription() {
        return descriptionArea.getText().trim();
    }
}
