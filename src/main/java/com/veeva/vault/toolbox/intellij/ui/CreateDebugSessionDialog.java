package com.veeva.vault.toolbox.intellij.ui;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.ui.ValidationInfo;
import com.veeva.vault.toolbox.intellij.project.ToolboxProject;
import com.veeva.vault.vapil.api.model.response.QueryResponse;
import com.veeva.vault.vapil.api.model.response.SdkDebugSessionCreateResponse;
import com.veeva.vault.vapil.api.request.LogRequest;
import com.veeva.vault.vapil.api.request.QueryRequest;
import org.jetbrains.annotations.Nullable;
import com.intellij.openapi.ui.ComboBox;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Dialog for creating a new SDK Debug Log Session in Veeva Vault.
 * Allows users to specify the session name, targeted user, log level, and class filters.
 */
public class CreateDebugSessionDialog extends DialogWrapper {
    private static final Logger logger = LoggerFactory.getLogger(CreateDebugSessionDialog.class);
    private static final String LOADING_USERS_TEXT = "Loading users";
    private static final String USER_LOAD_FAILED_TEXT = "Couldn't load users";
    private final ToolboxProject toolboxProject;
    private boolean usersLoaded = false;
    private boolean userLoadFailed = false;
    private JTextField nameField;
    private ComboBox<String> userComboBox;
    private ComboBox<String> logLevelComboBox;
    private DefaultListModel<String> classFiltersModel;
    private JList<String> classFiltersList;
    private Map<String, String> userMap = new HashMap<>();

    /**
     * Initializes the dialog with the given project context.
     *
     * @param toolboxProject The toolbox project context.
     */
    public CreateDebugSessionDialog(ToolboxProject toolboxProject) {
        super(toolboxProject.getProject(), true);
        this.toolboxProject = toolboxProject;
        init();
        setTitle("Create SDK Debug Log Session");
        loadUsers();
    }

    /**
     * Creates the central panel of the dialog containing the form fields.
     *
     * @return The constructed JComponent for the center panel.
     */
    @Nullable
    @Override
    protected JComponent createCenterPanel() {
        JPanel panel = new JPanel(new GridBagLayout());
        panel.setPreferredSize(new Dimension(500, 400));
        GridBagConstraints constraints = new GridBagConstraints();
        constraints.insets = new Insets(5, 5, 5, 5);
        constraints.fill = GridBagConstraints.HORIZONTAL;

        constraints.gridx = 0;
        constraints.gridy = 0;
        panel.add(new JLabel("Name:"), constraints);

        constraints.gridx = 1;
        constraints.weightx = 1.0;
        nameField = new JTextField();
        panel.add(nameField, constraints);

        constraints.gridx = 0;
        constraints.gridy = 1;
        constraints.weightx = 0.0;
        panel.add(new JLabel("User:"), constraints);

        constraints.gridx = 1;
        constraints.weightx = 1.0;
        userComboBox = new ComboBox<>();
        panel.add(userComboBox, constraints);

        constraints.gridx = 0;
        constraints.gridy = 2;
        constraints.weightx = 0.0;
        panel.add(new JLabel("Log Level:"), constraints);

        constraints.gridx = 1;
        constraints.weightx = 1.0;
        logLevelComboBox = new ComboBox<>(new String[]{"ALL", "EXCEPTIONS", "ERROR", "WARNING", "INFO", "DEBUG"});
        panel.add(logLevelComboBox, constraints);

        constraints.gridx = 0;
        constraints.gridy = 3;
        constraints.weightx = 0.0;
        constraints.anchor = GridBagConstraints.NORTH;
        panel.add(new JLabel("Class Filters:"), constraints);

        constraints.gridx = 1;
        constraints.weightx = 1.0;
        constraints.fill = GridBagConstraints.BOTH;
        constraints.weighty = 1.0;

        classFiltersModel = new DefaultListModel<>();
        classFiltersList = new JList<>(classFiltersModel);
        JScrollPane listScrollPane = new JScrollPane(classFiltersList);
        listScrollPane.setPreferredSize(new Dimension(0, 100));

        JPanel listPanel = new JPanel(new BorderLayout());
        listPanel.add(listScrollPane, BorderLayout.CENTER);

        JButton addButton = new JButton(AllIcons.General.Add);
        addButton.setToolTipText("Add Class Filter");
        addButton.addActionListener(new ActionListener() {
            /**
             * Asks for classes to add to the class filter list.
             *
             * @param actionEvent the button event
             */
            @Override
            public void actionPerformed(ActionEvent actionEvent) {
                ClassFilterDialog dialog = new ClassFilterDialog(toolboxProject);
                if (dialog.showAndGet()) {
                    List<String> selected = dialog.getSelectedClasses();
                    for (String className : selected) {
                        if (!classFiltersModel.contains(className)) {
                            classFiltersModel.addElement(className);
                        }
                    }
                }
            }
        });

        JToolBar toolbar = new JToolBar();
        toolbar.setFloatable(false);
        toolbar.add(addButton);
        listPanel.add(toolbar, BorderLayout.NORTH);

        panel.add(listPanel, constraints);

        return panel;
    }

    /**
     * Loads the list of active users from Vault on a pooled thread to populate the user dropdown. While
     * the users load, the dropdown is disabled and says so, and it says so too when loading failed.
     */
    private void loadUsers() {
        userComboBox.addItem(LOADING_USERS_TEXT);
        userComboBox.setEnabled(false);
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            Map<String, String> activeUsers = null;
            try {
                if (toolboxProject.prepareRequestFromBackground()) {
                    activeUsers = queryActiveUsers();
                }
            } catch (Exception loadFailure) {
                logger.error("Couldn't load active users", loadFailure);
            }
            Map<String, String> loadedUsers = activeUsers;
            ApplicationManager.getApplication().invokeLater(() -> {
                if (isDisposed()) {
                    return;
                }
                userComboBox.removeAllItems();
                if (loadedUsers == null) {
                    userLoadFailed = true;
                    userComboBox.addItem(USER_LOAD_FAILED_TEXT);
                    return;
                }
                for (Map.Entry<String, String> activeUser : loadedUsers.entrySet()) {
                    userComboBox.addItem(activeUser.getKey());
                    userMap.put(activeUser.getKey(), activeUser.getValue());
                }
                usersLoaded = true;
                userComboBox.setEnabled(true);
            }, ModalityState.any());
        });
    }

    /**
     * Queries every active user in Vault, following the result pages until the last one.
     * Stops at the first failed page and keeps the users read so far.
     *
     * @return the active usernames mapped to their user IDs, in query order, or null when Vault didn't
     *         return the first page
     */
    @Nullable
    private Map<String, String> queryActiveUsers() {
        Map<String, String> activeUsers = new LinkedHashMap<>();
        QueryRequest request = toolboxProject.getVaultClient().newRequest(QueryRequest.class);
        QueryResponse response = request.query("SELECT id, username__sys FROM user__sys WHERE status__v = 'active__v'");
        if (toolboxProject.handleSessionExpiration(response) || response == null || response.isFailure()) {
            return null;
        }
        while (response != null && !response.isFailure()) {
            if (response.getData() != null) {
                for (QueryResponse.QueryResult result : response.getData()) {
                    activeUsers.put(result.getString("username__sys"), result.getString("id"));
                }
            }
            QueryResponse.ResponseDetails details = response.getResponseDetails();
            String nextPage = details != null ? details.getNextPage() : null;
            if (nextPage == null) {
                break;
            }
            response = request.queryByPage(nextPage);
        }
        return activeUsers;
    }

    /**
     * Validates the form fields before allowing the OK action to proceed.
     *
     * @return A ValidationInfo object containing the error message and component, or null if validation passes.
     */
    @Nullable
    @Override
    protected ValidationInfo doValidate() {
        if (nameField.getText().trim().isEmpty()) {
            return new ValidationInfo("Name is required", nameField);
        }
        if (getUserId() == null) {
            if (userLoadFailed) {
                return new ValidationInfo("Couldn't load users from Vault. Close this dialog and open it again to retry", userComboBox);
            }
            if (!usersLoaded) {
                return new ValidationInfo("Users are still loading", userComboBox);
            }
            return new ValidationInfo("User is required", userComboBox);
        }
        return null;
    }

    /**
     * Creates the SDK Debug session in Vault. Reads the form on the UI thread, then calls Vault on a pooled
     * thread with the OK button disabled. Closes the dialog only when the session was created; otherwise
     * keeps it open and shows why creation failed.
     */
    @Override
    protected void doOKAction() {
        if (!getOKAction().isEnabled()) {
            return;
        }
        getOKAction().setEnabled(false);

        String sessionName = getSessionName();
        String userId = getUserId();
        String logLevel = getLogLevel();
        Set<String> classFilters = getClassFilters();

        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            String failureMessage = null;
            boolean sessionExpired = false;
            try {
                LogRequest request = toolboxProject.getVaultClient().newRequest(LogRequest.class);
                request.setLogLevel(logLevel);

                if (!classFilters.isEmpty()) {
                    request.setClassFilters(classFilters);
                }

                SdkDebugSessionCreateResponse response = request.createDebugLog(sessionName, userId);
                if (toolboxProject.handleSessionExpiration(response)) {
                    sessionExpired = true;
                } else if (response == null || response.isFailure()) {
                    failureMessage = describeFailure(response);
                }
            } catch (Exception creationFailure) {
                logger.error("Couldn't create the debug session " + sessionName, creationFailure);
                if (toolboxProject.handleSessionExpiration(creationFailure)) {
                    sessionExpired = true;
                } else {
                    failureMessage = FailureText.of(creationFailure);
                }
            }
            String finalFailureMessage = failureMessage;
            boolean finalSessionExpired = sessionExpired;
            ApplicationManager.getApplication().invokeLater(() -> {
                if (isDisposed()) {
                    return;
                }
                getOKAction().setEnabled(true);
                if (finalSessionExpired) {
                    return;
                }
                if (finalFailureMessage != null) {
                    Messages.showErrorDialog(getContentPanel(),
                            "Couldn't create the debug session: " + finalFailureMessage, "Create SDK Debug Log Session");
                    return;
                }
                super.doOKAction();
            }, ModalityState.any());
        });
    }

    /**
     * Describes why Vault didn't create the session, preferring the first error Vault returned.
     *
     * @param response Vault's response, or null
     * @return the reason to show the user
     */
    private static String describeFailure(@Nullable SdkDebugSessionCreateResponse response) {
        if (response != null) {
            if (response.getErrors() != null && !response.getErrors().isEmpty()) {
                String errorMessage = response.getErrors().get(0).getMessage();
                if (errorMessage != null && !errorMessage.isBlank()) {
                    return errorMessage;
                }
            }
            String responseMessage = response.getResponseMessage();
            if (responseMessage != null && !responseMessage.isBlank()) {
                return responseMessage;
            }
        }
        return "Vault returned no details";
    }

    /**
     * Retrieves the session name entered by the user.
     *
     * @return The session name.
     */
    public String getSessionName() {
        return nameField.getText().trim();
    }

    /**
     * Retrieves the Vault user ID corresponding to the selected username.
     *
     * @return The Vault user ID.
     */
    public String getUserId() {
        String selectedUser = (String) userComboBox.getSelectedItem();
        return userMap.get(selectedUser);
    }

    /**
     * Maps the human-readable log level selection to the Vault API system name.
     *
     * @return The system name of the selected log level.
     */
    public String getLogLevel() {
        String selected = (String) logLevelComboBox.getSelectedItem();
        if (selected == null) return null;
        switch (selected) {
            case "ALL": return "all__sys";
            case "EXCEPTIONS": return "exceptions__sys";
            case "ERROR": return "error__sys";
            case "WARNING": return "warning__sys";
            case "INFO": return "info__sys";
            case "DEBUG": return "debug__sys";
            default: return null;
        }
    }

    /**
     * Retrieves the set of class filters added to the session configuration.
     *
     * @return A set of class filter strings.
     */
    public Set<String> getClassFilters() {
        Set<String> filters = new HashSet<>();
        for (int i = 0; i < classFiltersModel.size(); i++) {
            filters.add(classFiltersModel.getElementAt(i));
        }
        return filters;
    }
}