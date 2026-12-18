package com.veeva.vault.toolbox.intellij.ui;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.intellij.icons.AllIcons;
import com.intellij.ide.projectView.ProjectView;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowId;
import com.intellij.openapi.wm.ToolWindowManager;
import com.veeva.vault.toolbox.core.utils.Date;
import com.veeva.vault.toolbox.intellij.project.ToolboxProject;
import com.veeva.vault.toolbox.intellij.tasks.DownloadProfilerLogTask;
import com.veeva.vault.toolbox.intellij.ui.fileviewer.FileViewerDialog;
import com.veeva.vault.vapil.api.model.common.SdkProfilingSession;
import com.veeva.vault.vapil.api.model.response.QueryResponse;
import com.veeva.vault.vapil.api.model.response.SdkProfilingSessionBulkResponse;
import com.veeva.vault.vapil.api.model.response.SdkProfilingSessionCreateResponse;
import com.veeva.vault.vapil.api.model.response.VaultResponse;
import com.veeva.vault.vapil.api.request.LogRequest;
import com.veeva.vault.vapil.api.request.QueryRequest;
import org.apache.commons.io.FileUtils;
import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.*;
import javax.swing.table.TableCellRenderer;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Panel for managing and analyzing Vault SDK Profiler sessions.
 * Provides capabilities to create, end, delete, and download profiling logs,
 * as well as tools for local log analysis and performance metrics visualization.
 */
public class DeveloperProfilerSessionPanel extends AbstractDeveloperSessionPanel<SdkProfilingSession> {
    private static final Logger logger = LoggerFactory.getLogger(DeveloperProfilerSessionPanel.class);
    private final Map<String, String> userNames = new HashMap<>();

    /**
     * Initializes the SDK Profiler session panel.
     *
     * @param toolboxProject The toolbox project context.
     */
    public DeveloperProfilerSessionPanel(ToolboxProject toolboxProject) {
        super(toolboxProject);
        initUI();

        setupIconRenderer();

        MouseAdapter localMouseAdapter = new MouseAdapter() {
            /**
             * Opens a downloaded session folder: a single click on the View icon or a double click
             * elsewhere on the row opens it in the file viewer, and a single click on the Locate icon
             * selects it in the Project view.
             *
             * @param mouseEvent The mouse click event on the session table.
             */
            @Override
            public void mouseClicked(MouseEvent mouseEvent) {
                int row = sessionTable.rowAtPoint(mouseEvent.getPoint());
                int column = sessionTable.columnAtPoint(mouseEvent.getPoint());

                if (row >= 0 && column >= 0) {
                    String columnName = sessionTable.getColumnName(column);
                    DeveloperLogItem<SdkProfilingSession> item = allItems.get(sessionTable.convertRowIndexToModel(row));

                    if (item.isLocal()) {
                        File vaultLogsDir = new File(toolboxProject.getLogsDirectory(), "/profiler/" + getSelectedVaultId());
                        String sessionFolderName = item.getItem().getName() + "." + item.getItem().getId();
                        File sessionDir = new File(vaultLogsDir, sessionFolderName);

                        if (sessionDir.exists()) {
                            boolean isActionIcon = "View".equals(columnName) || "Locate".equals(columnName);

                            if ((isActionIcon && mouseEvent.getClickCount() == 1) || (!isActionIcon && mouseEvent.getClickCount() == 2)) {
                                if ("Locate".equals(columnName)) {
                                    VirtualFile virtualFile = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(sessionDir);
                                    if (virtualFile != null) {
                                        ApplicationManager.getApplication().invokeLater(() -> {
                                            ToolWindow projectViewToolWindow = ToolWindowManager.getInstance(toolboxProject.getProject())
                                                    .getToolWindow(ToolWindowId.PROJECT_VIEW);

                                            if (projectViewToolWindow != null) {
                                                Runnable selectFile = () -> ProjectView.getInstance(toolboxProject.getProject()).select(null, virtualFile, false);

                                                if (!projectViewToolWindow.isVisible()) {
                                                    projectViewToolWindow.show(selectFile);
                                                } else {
                                                    selectFile.run();
                                                }
                                            }
                                        }, ModalityState.any());
                                    }
                                } else {
                                    new FileViewerDialog(toolboxProject.getProject(), sessionDir).show();
                                }
                            }
                        }
                    }
                }
            }

            /**
             * Shows a hand cursor while hovering over a View or Locate icon, and the default cursor elsewhere.
             *
             * @param mouseEvent The mouse move event on the session table.
             */
            @Override
            public void mouseMoved(MouseEvent mouseEvent) {
                int row = sessionTable.rowAtPoint(mouseEvent.getPoint());
                int column = sessionTable.columnAtPoint(mouseEvent.getPoint());
                if (row >= 0 && column >= 0) {
                    String columnName = sessionTable.getColumnName(column);
                    if ("View".equals(columnName) || "Locate".equals(columnName)) {
                        Object value = sessionTable.getValueAt(row, column);
                        if (value != null) {
                            sessionTable.setCursor(new Cursor(Cursor.HAND_CURSOR));
                            return;
                        }
                    }
                }
                sessionTable.setCursor(new Cursor(Cursor.DEFAULT_CURSOR));
            }
        };

        sessionTable.addMouseListener(localMouseAdapter);
        sessionTable.addMouseMotionListener(localMouseAdapter);
    }

    /**
     * Configures specialized renderers for action icons in the session table.
     */
    private void setupIconRenderer() {
        TableCellRenderer defaultIconRenderer = sessionTable.getDefaultRenderer(Icon.class);

        TableCellRenderer clickableIconRenderer = (table, value, isSelected, hasFocus, row, column) -> {
            Component component = defaultIconRenderer.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
            if (component instanceof JComponent) {
                String columnName = sessionTable.getColumnName(column);
                if (value != null) {
                    if ("View".equals(columnName)) {
                        ((JComponent) component).setToolTipText("Open in File Viewer");
                    } else if ("Locate".equals(columnName)) {
                        ((JComponent) component).setToolTipText("Locate in Project Tree");
                    }
                } else {
                    ((JComponent) component).setToolTipText(null);
                }
            }
            return component;
        };

        sessionTable.getColumnModel().getColumn(2).setCellRenderer(clickableIconRenderer);
        sessionTable.getColumnModel().getColumn(3).setCellRenderer(clickableIconRenderer);
    }

    /**
     * Returns the logs subdirectory that holds profiler logs.
     *
     * @return {@code "profiler"}.
     */
    @Override
    protected String getLogTypeSubdir() {
        return "profiler";
    }

    /**
     * Gets the column names for the SDK Profiler session table.
     *
     * @return An array of column names.
     */
    @Override
    protected String[] getColumnNames() {
        return new String[]{"Select", "Vault", "View", "Locate", "Name", "Label", "Status", "Description", "User ID", "User Name", "Created Date", "Expiration Date"};
    }

    /**
     * Populates a row in the table model for the given SDK Profiler session item.
     *
     * @param item The item to populate the row with.
     */
    @Override
    protected void populateRow(DeveloperLogItem<SdkProfilingSession> item) {
        SdkProfilingSession session = item.getItem();
        String userId = session.getUserId() != null ? session.getUserId().toString() : null;
        String userName = userId != null ? userNames.getOrDefault(userId, "") : "All Users";

        tableModel.addRow(new Object[]{
                false,
                getVaultIcon(item),
                item.isLocal() ? AllIcons.Actions.Show : null,
                item.isLocal() ? AllIcons.General.Locate : null,
                session.getName(),
                session.getLabel(),
                getStatusLabel(item.isInVault() ? session.getStatus() : null),
                session.getDescription(),
                userId,
                userName,
                Date.formatVaultDateTime(session.getCreatedDate()),
                Date.formatVaultDateTime(session.getExpirationDate())
        });
    }

    /**
     * Creates the action group for the toolbar.
     *
     * @return The created DefaultActionGroup.
     */
    @Override
    protected DefaultActionGroup createActionGroup() {
        DefaultActionGroup actionGroup = new DefaultActionGroup();

        actionGroup.add(new AnAction("Create Session", "Create a new profiling session", AllIcons.General.Add) {
            /**
             * Opens the dialog to create a new profiling session.
             *
             * @param actionEvent The action event.
             */
            @Override
            public void actionPerformed(@NotNull AnActionEvent actionEvent) {
                createSession();
            }

            /**
             * Disables the action while a session in Vault is still in progress.
             *
             * @param actionEvent The action event whose presentation is updated.
             */
            @Override
            public void update(@NotNull AnActionEvent actionEvent) {
                boolean anyInProgress = allItems.stream()
                        .filter(DeveloperLogItem::isInVault)
                        .anyMatch(item -> "in_progress__sys".equalsIgnoreCase(item.getItem().getStatus()));
                actionEvent.getPresentation().setEnabled(!anyInProgress);
            }
        });

        actionGroup.add(new AnAction("End Session", "End selected active session(s)", AllIcons.Actions.Suspend) {
            /**
             * Ends the checked active session in Vault.
             *
             * @param actionEvent The action event.
             */
            @Override
            public void actionPerformed(@NotNull AnActionEvent actionEvent) {
                endSelectedSessions();
            }

            /**
             * Enables the action only when exactly one session is checked and it is in progress in Vault.
             *
             * @param actionEvent The action event whose presentation is updated.
             */
            @Override
            public void update(@NotNull AnActionEvent actionEvent) {
                List<DeveloperLogItem<SdkProfilingSession>> selected = getSelectedItems();
                actionEvent.getPresentation().setEnabled(selected.size() == 1 &&
                        selected.get(0).isInVault() &&
                        "in_progress__sys".equalsIgnoreCase(selected.get(0).getItem().getStatus()));
            }
        });

        actionGroup.add(new AnAction("Delete Session", "Delete selected inactive session(s) from Vault", AllIcons.Actions.GC) {
            /**
             * Deletes the checked sessions from Vault after confirmation.
             *
             * @param actionEvent The action event.
             */
            @Override
            public void actionPerformed(@NotNull AnActionEvent actionEvent) {
                deleteSelectedVaultSessions();
            }

            /**
             * Enables the action only when every checked session is in Vault and is complete or failed.
             *
             * @param actionEvent The action event whose presentation is updated.
             */
            @Override
            public void update(@NotNull AnActionEvent actionEvent) {
                List<DeveloperLogItem<SdkProfilingSession>> selected = getSelectedItems();
                boolean allSelectedAreDeletable = !selected.isEmpty() && selected.stream()
                        .allMatch(item -> item.isInVault() &&
                                ("complete__sys".equalsIgnoreCase(item.getItem().getStatus()) ||
                                        "error__sys".equalsIgnoreCase(item.getItem().getStatus())));
                actionEvent.getPresentation().setEnabled(allSelectedAreDeletable);
            }
        });

        actionGroup.add(new AnAction("Download Log", "Download logs for selected completed session(s)", AllIcons.Actions.Download) {
            /**
             * Downloads the logs of the checked sessions that are not yet local.
             *
             * @param actionEvent The action event.
             */
            @Override
            public void actionPerformed(@NotNull AnActionEvent actionEvent) {
                downloadSelectedLogs();
            }

            /**
             * Enables the action only when every checked session is complete in Vault and at least one is not yet downloaded.
             *
             * @param actionEvent The action event whose presentation is updated.
             */
            @Override
            public void update(@NotNull AnActionEvent actionEvent) {
                List<DeveloperLogItem<SdkProfilingSession>> selected = getSelectedItems();
                boolean allSelectedAreComplete = !selected.isEmpty() && selected.stream()
                        .allMatch(item -> item.isInVault() && "complete__sys".equalsIgnoreCase(item.getItem().getStatus()));
                boolean anyNotDownloaded = selected.stream().anyMatch(item -> !item.isLocal());
                actionEvent.getPresentation().setEnabled(allSelectedAreComplete && anyNotDownloaded);
            }
        });

        actionGroup.addSeparator();

        actionGroup.add(new AnAction("Analyze Logs", "Analyze selected downloaded logs", AllIcons.Actions.IntentionBulb) {
            /**
             * Opens the profiler analysis for the checked, downloaded sessions.
             *
             * @param actionEvent The action event.
             */
            @Override
            public void actionPerformed(@NotNull AnActionEvent actionEvent) {
                analyzeSelectedLogs();
            }

            /**
             * Enables the action only when every checked session has been downloaded.
             *
             * @param actionEvent The action event whose presentation is updated.
             */
            @Override
            public void update(@NotNull AnActionEvent actionEvent) {
                List<DeveloperLogItem<SdkProfilingSession>> selected = getSelectedItems();
                boolean allLocal = selected.stream().allMatch(DeveloperLogItem::isLocal);
                actionEvent.getPresentation().setEnabled(!selected.isEmpty() && allLocal);
            }
        });

        actionGroup.add(new AnAction("Clear Local Files", "Delete selected session files from local drive", AllIcons.Actions.Cancel) {
            /**
             * Deletes the downloaded files of the checked sessions after confirmation.
             *
             * @param actionEvent The action event.
             */
            @Override
            public void actionPerformed(@NotNull AnActionEvent actionEvent) {
                deleteSelectedLocalSessions();
            }

            /**
             * Enables the action only when at least one checked session has been downloaded.
             *
             * @param actionEvent The action event whose presentation is updated.
             */
            @Override
            public void update(@NotNull AnActionEvent actionEvent) {
                List<DeveloperLogItem<SdkProfilingSession>> selected = getSelectedItems();
                boolean anyLocal = selected.stream().anyMatch(DeveloperLogItem::isLocal);
                actionEvent.getPresentation().setEnabled(!selected.isEmpty() && anyLocal);
            }
        });

        actionGroup.addSeparator();

        actionGroup.add(createImportAction(DeveloperLogsDialog.LogType.SDK_PROFILER));

        actionGroup.addSeparator();

        actionGroup.add(new AnAction("Refresh", "Refresh list", AllIcons.Actions.Refresh) {
            /**
             * Reloads the list of profiling sessions.
             *
             * @param actionEvent The action event.
             */
            @Override
            public void actionPerformed(@NotNull AnActionEvent actionEvent) {
                loadData();
            }
        });

        return actionGroup;
    }

    /**
     * Names this panel in dialog titles.
     *
     * @return "SDK Profiler"
     */
    @Override
    protected String getFeatureName() {
        return "SDK Profiler";
    }

    /**
     * The text shown when the table has no sessions.
     *
     * @return the empty table text, pointing to the create button
     */
    @Override
    protected String getEmptyTableText() {
        return "No profiler sessions. Click + to create one";
    }

    /**
     * Loads the downloaded sessions from disk and, when the selected Vault is the connected one, the sessions
     * in Vault, then shows them newest first. Runs in the background; a newer load replaces this one's results,
     * and a load that fails, is canceled or hits an expired Vault session leaves the rows already shown.
     */
    @Override
    public void loadData() {
        if (!toolboxProject.prepareRequest()) return;

        int generation = startLoad();
        String selectedVaultId = getSelectedVaultId();
        boolean onConnectedVault = isOnConnectedVault();
        List<DeveloperLogItem<SdkProfilingSession>> newItems = new ArrayList<>();
        Map<String, String> newUserNames = new HashMap<>();
        boolean[] vaultListFailed = {false};
        boolean[] loadCompleted = {false};

        runInBackground("Loading profiler sessions", indicator -> {
            Map<String, DeveloperLogItem<SdkProfilingSession>> itemMap = new HashMap<>();
            List<String> userIds = new ArrayList<>();

            File vaultLogsDir = new File(toolboxProject.getLogsDirectory(), "/profiler/" + selectedVaultId);
            if (vaultLogsDir.exists()) {
                File[] sessionDirs = vaultLogsDir.listFiles(File::isDirectory);
                if (sessionDirs != null) {
                    ObjectMapper mapper = new ObjectMapper();
                    for (File sessionDir : sessionDirs) {
                        File[] jsonFiles = sessionDir.listFiles((dir, name) -> name.endsWith(".json"));
                        if (jsonFiles != null && jsonFiles.length > 0) {
                            try {
                                SdkProfilingSession session = mapper.readValue(jsonFiles[0], SdkProfilingSession.class);
                                itemMap.put(session.getId(), new DeveloperLogItem<>(session, false, true));
                                if (session.getUserId() != null) userIds.add(session.getUserId().toString());
                            } catch (Exception readFailure) {
                                logger.error("Error reading JSON file in: " + sessionDir.getName(), readFailure);
                            }
                        }
                    }
                }
            }

            if (onConnectedVault) {
                indicator.checkCanceled();
                SdkProfilingSessionBulkResponse response = toolboxProject.getVaultClient()
                        .newRequest(LogRequest.class)
                        .retrieveAllProfilingSessions();

                if (toolboxProject.handleSessionExpiration(response)) {
                    return;
                }

                if (response != null && !response.isFailure() && response.getData() != null) {
                    for (SdkProfilingSession vaultSession : response.getData()) {
                        boolean wasLocal = itemMap.containsKey(vaultSession.getId());
                        itemMap.put(vaultSession.getId(), new DeveloperLogItem<>(vaultSession, true, wasLocal));
                        if (vaultSession.getUserId() != null) userIds.add(vaultSession.getUserId().toString());
                    }
                } else {
                    vaultListFailed[0] = true;
                }
            }

            indicator.checkCanceled();
            newUserNames.putAll(resolveUserNames(userIds));

            newItems.addAll(itemMap.values());
            newItems.sort((first, second) -> {
                String firstDate = first.getItem().getCreatedDate();
                String secondDate = second.getItem().getCreatedDate();
                if (firstDate == null && secondDate == null) return 0;
                if (firstDate == null) return 1;
                if (secondDate == null) return -1;
                return secondDate.compareTo(firstDate);
            });
            loadCompleted[0] = true;
        }, () -> {
            if (!loadCompleted[0] || !isCurrentLoad(generation)) {
                return;
            }
            allItems.clear();
            allItems.addAll(newItems);
            userNames.clear();
            userNames.putAll(newUserNames);
            filterAndUpdateTable();
            if (vaultListFailed[0]) {
                showStatus("Vault didn't return its profiler sessions. Showing downloaded sessions only", false);
            }
        });
    }

    /**
     * Resolves Vault user IDs to usernames by querying the Vault user table.
     *
     * @param userIds List of user IDs to resolve.
     * @return The usernames keyed by user ID; empty when no IDs were given or the query failed.
     */
    private Map<String, String> resolveUserNames(List<String> userIds) {
        Map<String, String> resolved = new HashMap<>();
        if (!userIds.isEmpty()) {
            String ids = userIds.stream().distinct().map(id -> "'" + id + "'").collect(Collectors.joining(","));
            String query = "SELECT id, username__sys FROM user__sys WHERE id CONTAINS (" + ids + ")";

            QueryResponse queryResponse = toolboxProject.getVaultClient()
                    .newRequest(QueryRequest.class)
                    .query(query);

            if (queryResponse != null && !queryResponse.isFailure()) {
                for (QueryResponse.QueryResult result : queryResponse.getData()) {
                    resolved.put(result.getString("id"), result.getString("username__sys"));
                }
            }
        }
        return resolved;
    }

    /**
     * Maps Vault session status codes to user-friendly labels.
     *
     * @param status The status code from Vault.
     * @return A human-readable status string.
     */
    private String getStatusLabel(String status) {
        if (status == null) return "";
        switch (status) {
            case "in_progress__sys": return "In Progress";
            case "processing__sys": return "Processing";
            case "complete__sys": return "Complete";
            case "error__sys": return "Error";
            default: return status;
        }
    }

    /**
     * Opens the dialog to create a new SDK Profiler session, then creates it in the background.
     * Enforces Vault's limits of 10 sessions and one active session.
     */
    private void createSession() {
        long vaultCount = allItems.stream().filter(DeveloperLogItem::isInVault).count();
        if (vaultCount >= 10) {
            showWarning("Vault allows up to 10 profiler sessions. Delete a session from Vault, then try again.");
            return;
        }

        boolean activeExists = allItems.stream()
                .filter(DeveloperLogItem::isInVault)
                .anyMatch(item -> "in_progress__sys".equalsIgnoreCase(item.getItem().getStatus()));

        if (activeExists) {
            showWarning("A profiler session is already active. End it before creating a new one.");
            return;
        }

        CreateProfilerSessionDialog dialog = new CreateProfilerSessionDialog(toolboxProject);
        if (!dialog.showAndGet()) {
            return;
        }
        String label = dialog.getLabel();
        String userId = dialog.getUserId();
        String description = dialog.getDescription();
        String[] failureMessage = {null};
        boolean[] sessionExpired = {false};
        runInBackground("Creating profiler session", indicator -> {
            LogRequest request = toolboxProject.getVaultClient().newRequest(LogRequest.class);
            if (userId != null) {
                request.setUserId(userId);
            }
            if (description != null && !description.isEmpty()) {
                request.setDescription(description);
            }
            SdkProfilingSessionCreateResponse response = request.createProfilingSession(label);
            if (toolboxProject.handleSessionExpiration(response)) {
                sessionExpired[0] = true;
            } else if (response == null || response.isFailure()) {
                String reason = response != null ? response.getResponseMessage() : null;
                failureMessage[0] = reason != null && !reason.isBlank() ? reason : "Vault returned no details";
            }
        }, () -> {
            if (sessionExpired[0]) {
                return;
            }
            if (failureMessage[0] != null) {
                showError("Couldn't create the profiler session: " + failureMessage[0]);
                return;
            }
            showStatus("Profiler session " + label + " created", true);
            loadData();
        });
    }

    /**
     * Ends the selected active profiling sessions in Vault and reports the result for the whole selection.
     */
    private void endSelectedSessions() {
        List<SdkProfilingSession> sessionsInVault = selectedSessionsInVault();
        runOnEach(sessionsInVault, SdkProfilingSession::getName,
                session -> toolboxProject.getVaultClient().newRequest(LogRequest.class).endProfilingSession(session.getName()),
                "Ending sessions", "session", "end", "ended");
    }

    /**
     * Deletes the selected profiling sessions from Vault after the user confirms, and reports the result for
     * the whole selection. Not allowed on a Production Vault.
     */
    private void deleteSelectedVaultSessions() {
        List<SdkProfilingSession> sessionsInVault = selectedSessionsInVault();
        if (sessionsInVault.isEmpty()) return;

        if (toolboxProject.isProductionVault()) {
            showError("Profiler sessions can't be deleted from a Production Vault.");
            return;
        }
        if (!confirm("Delete Sessions from Vault",
                "Delete " + countOf(sessionsInVault.size(), "session") + " from Vault? Downloaded files are kept.", "Delete")) {
            return;
        }
        runOnEach(sessionsInVault, SdkProfilingSession::getName,
                session -> toolboxProject.getVaultClient().newRequest(LogRequest.class).deleteProfilingSession(session.getName()),
                "Deleting sessions", "session", "delete", "deleted from Vault");
    }

    /**
     * Collects the selected sessions that exist in Vault, the only ones Vault actions can apply to.
     *
     * @return the selected sessions in Vault
     */
    private List<SdkProfilingSession> selectedSessionsInVault() {
        List<SdkProfilingSession> sessionsInVault = new ArrayList<>();
        for (DeveloperLogItem<SdkProfilingSession> item : getSelectedItems()) {
            if (item.isInVault()) {
                sessionsInVault.add(item.getItem());
            }
        }
        return sessionsInVault;
    }

    /**
     * Downloads the logs for the selected items in the session table.
     */
    @Override
    protected void downloadSelectedLogs() {
        List<DeveloperLogItem<SdkProfilingSession>> selectedSessions = getSelectedItems();
        List<SdkProfilingSession> toDownload = new ArrayList<>();
        for (DeveloperLogItem<SdkProfilingSession> item : selectedSessions) {
            if (item.isInVault() && !item.isLocal()) {
                toDownload.add(item.getItem());
            }
        }

        if (toDownload.isEmpty()) return;

        DownloadProfilerLogTask task = new DownloadProfilerLogTask(toolboxProject.getProject(), toDownload, () -> {
            showStatus(countOf(toDownload.size(), "log") + " downloaded", true);
            loadData();
        });
        task.queue();
    }

    /**
     * Initiates the analysis of selected local profiling logs.
     * Opens the performance visualization dialog.
     */
    private void analyzeSelectedLogs() {
        List<DeveloperLogItem<SdkProfilingSession>> selectedSessions = getSelectedItems();
        if (selectedSessions.isEmpty()) return;

        Map<SdkProfilingSession, File> sessionFiles = new HashMap<>();
        File vaultLogsDir = new File(toolboxProject.getLogsDirectory(), "/profiler/" + getSelectedVaultId());

        for (DeveloperLogItem<SdkProfilingSession> item : selectedSessions) {
            if (item.isLocal()) {
                String sessionFolderName = item.getItem().getName() + "." + item.getItem().getId();
                File sessionDir = new File(vaultLogsDir, sessionFolderName);

                if (sessionDir.exists()) {
                    File[] csvFiles = sessionDir.listFiles((dir, name) -> name.endsWith(".csv"));
                    if (csvFiles != null && csvFiles.length > 0) {
                        sessionFiles.put(item.getItem(), csvFiles[0]);
                    }
                }
            }
        }

        if (!sessionFiles.isEmpty()) {
            SdkProfilerAnalysisDialog dialog = new SdkProfilerAnalysisDialog(toolboxProject.getProject(), sessionFiles);
            dialog.show();
        } else {
            showWarning("The selected sessions have no downloaded profiler CSV to analyze. Download them first.");
        }
    }

    /**
     * Deletes the downloaded files of the selected profiling sessions after the user confirms, then reports
     * how many were deleted, or which ones couldn't be.
     */
    private void deleteSelectedLocalSessions() {
        List<DeveloperLogItem<SdkProfilingSession>> localSessions = new ArrayList<>();
        for (DeveloperLogItem<SdkProfilingSession> item : getSelectedItems()) {
            if (item.isLocal()) {
                localSessions.add(item);
            }
        }
        if (localSessions.isEmpty()) return;

        if (!confirm("Delete Downloaded Files",
                "Delete the downloaded files of " + countOf(localSessions.size(), "session") + "? Sessions in Vault are kept.", "Delete")) {
            return;
        }

        File vaultLogsDir = new File(toolboxProject.getLogsDirectory(), "/profiler/" + getSelectedVaultId());
        List<String> failures = new ArrayList<>();
        for (DeveloperLogItem<SdkProfilingSession> item : localSessions) {
            String sessionFolderName = item.getItem().getName() + "." + item.getItem().getId();
            File sessionDir = new File(vaultLogsDir, sessionFolderName);
            if (sessionDir.exists()) {
                try {
                    FileUtils.deleteDirectory(sessionDir);
                } catch (IOException deleteFailure) {
                    logger.error("Failed to delete profiler log directory: " + sessionDir.getName(), deleteFailure);
                    failures.add(item.getItem().getName() + ": " + FailureText.of(deleteFailure));
                }
            }
        }

        ApplicationManager.getApplication().invokeLater(() -> {
            VirtualFile vVaultLogsDir = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(vaultLogsDir);
            if (vVaultLogsDir != null) {
                vVaultLogsDir.refresh(true, true);
            }
        });
        toolboxProject.refresh();

        if (failures.isEmpty()) {
            showStatus("Downloaded files of " + countOf(localSessions.size(), "session") + " deleted", true);
        } else {
            showError("Couldn't delete the downloaded files of " + failures.size() + " of "
                    + countOf(localSessions.size(), "session") + ":\n" + String.join("\n", failures));
        }
        loadData();
    }
}
