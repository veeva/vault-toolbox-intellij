package com.veeva.vault.toolbox.intellij.ui;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.intellij.icons.AllIcons;
import com.intellij.ide.projectView.ProjectView;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowId;
import com.intellij.openapi.wm.ToolWindowManager;
import com.veeva.vault.toolbox.core.utils.Date;
import com.veeva.vault.toolbox.core.utils.FileIO;
import com.veeva.vault.toolbox.intellij.project.ToolboxProject;
import com.veeva.vault.toolbox.intellij.tasks.AnalyzeLocalDebugLogTask;
import com.veeva.vault.toolbox.intellij.tasks.DownloadDebugLogTask;
import com.veeva.vault.toolbox.intellij.ui.fileviewer.FileViewerDialog;
import com.veeva.vault.vapil.api.model.common.SdkDebugSession;
import com.veeva.vault.vapil.api.model.response.QueryResponse;
import com.veeva.vault.vapil.api.model.response.SdkDebugSessionBulkResponse;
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
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Panel for managing and analyzing Vault SDK Debug sessions.
 * Provides capabilities to create, reset, delete, and download debug logs,
 * as well as tools for local log analysis.
 */
public class DeveloperDebugSessionPanel extends AbstractDeveloperSessionPanel<SdkDebugSession> {
    private static final Logger logger = LoggerFactory.getLogger(DeveloperDebugSessionPanel.class);
    private final Map<String, String> userNames = new HashMap<>();

    /**
     * Initializes the SDK Debug session panel.
     *
     * @param toolboxProject The toolbox project context.
     */
    public DeveloperDebugSessionPanel(ToolboxProject toolboxProject) {
        super(toolboxProject);
        initUI();

        setupIconRenderer();

        MouseAdapter localMouseAdapter = new MouseAdapter() {
            /**
             * Opens the downloaded session folder in the file viewer, or reveals it in the project
             * tree, when the user single-clicks a View or Locate cell or double-clicks any other cell.
             */
            @Override
            public void mouseClicked(MouseEvent event) {
                int row = sessionTable.rowAtPoint(event.getPoint());
                int column = sessionTable.columnAtPoint(event.getPoint());

                if (row >= 0 && column >= 0) {
                    String columnName = sessionTable.getColumnName(column);
                    DeveloperLogItem<SdkDebugSession> item = allItems.get(sessionTable.convertRowIndexToModel(row));

                    if (item.isLocal()) {
                        File vaultLogsDir = new File(toolboxProject.getLogsDirectory(), "/debug/" + getSelectedVaultId());
                        String baseFilename = item.getItem().getName() + "." + item.getItem().getId();
                        File sessionDir = new File(vaultLogsDir, baseFilename);

                        if (sessionDir.exists()) {
                            boolean isActionIcon = "View".equals(columnName) || "Locate".equals(columnName);

                            if ((isActionIcon && event.getClickCount() == 1) || (!isActionIcon && event.getClickCount() == 2)) {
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

            /** Shows a hand cursor over the View and Locate cells that hold an icon. */
            @Override
            public void mouseMoved(MouseEvent event) {
                int row = sessionTable.rowAtPoint(event.getPoint());
                int column = sessionTable.columnAtPoint(event.getPoint());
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
     * Names the logs subdirectory that holds SDK debug logs.
     *
     * @return {@code debug}
     */
    @Override
    protected String getLogTypeSubdir() {
        return "debug";
    }

    /**
     * Lists the table's column names.
     *
     * @return the column names, in display order
     */
    @Override
    protected String[] getColumnNames() {
        return new String[]{"Select", "Vault", "View", "Locate", "ID", "Name", "User ID", "User Name", "Log Level", "Status", "Created Date", "Expiration Date"};
    }

    /**
     * Adds a table row for a debug session, showing "All Users" when the session has no user and
     * the resolved username otherwise. The status is shown only for sessions still in Vault.
     *
     * @param item the session to add
     */
    @Override
    protected void populateRow(DeveloperLogItem<SdkDebugSession> item) {
        SdkDebugSession session = item.getItem();
        String userId = session.getUserId() != null ? session.getUserId().toString() : null;
        String userName = userId != null ? userNames.getOrDefault(userId, "") : "All Users";

        tableModel.addRow(new Object[]{
                false,
                getVaultIcon(item),
                item.isLocal() ? AllIcons.Actions.Show : null,
                item.isLocal() ? AllIcons.General.Locate : null,
                session.getId(),
                session.getName(),
                userId,
                userName,
                formatLogLevel(session.getLogLevel()),
                formatStatus(item.isInVault() ? session.getStatus() : null),
                Date.formatVaultDateTime(session.getCreatedDate()),
                Date.formatVaultDateTime(session.getExpirationDate())
        });
    }

    /**
     * Builds the toolbar and context menu actions: create, reset, delete from Vault, download,
     * analyze, clear local files, import, and refresh.
     *
     * @return the action group
     */
    @Override
    protected DefaultActionGroup createActionGroup() {
        DefaultActionGroup actionGroup = new DefaultActionGroup();

        actionGroup.add(new AnAction("Create Session", "Create a new debug log session", AllIcons.General.Add) {
            /** Opens the dialog to create a debug session. */
            @Override
            public void actionPerformed(@NotNull AnActionEvent event) {
                createSession();
            }
        });

        actionGroup.add(new AnAction("Reset Session", "Reset selected session(s)", AllIcons.Actions.Restart) {
            /** Resets the selected sessions in Vault. */
            @Override
            public void actionPerformed(@NotNull AnActionEvent event) {
                resetSelectedSessions();
            }

            /** Enables the action when a selected session is in Vault. */
            @Override
            public void update(@NotNull AnActionEvent event) {
                List<DeveloperLogItem<SdkDebugSession>> selected = getSelectedItems();
                boolean anyInVault = selected.stream().anyMatch(DeveloperLogItem::isInVault);
                event.getPresentation().setEnabled(!selected.isEmpty() && anyInVault);
            }
        });

        actionGroup.add(new AnAction("Delete from Vault", "Delete selected session(s) from Vault", AllIcons.Actions.GC) {
            /** Deletes the selected sessions from Vault. */
            @Override
            public void actionPerformed(@NotNull AnActionEvent event) {
                deleteSelectedVaultSessions();
            }

            /** Enables the action when a selected session is in Vault. */
            @Override
            public void update(@NotNull AnActionEvent event) {
                List<DeveloperLogItem<SdkDebugSession>> selected = getSelectedItems();
                boolean anyInVault = selected.stream().anyMatch(DeveloperLogItem::isInVault);
                event.getPresentation().setEnabled(!selected.isEmpty() && anyInVault);
            }
        });

        actionGroup.add(new AnAction("Download / Update Log", "Download or update logs for selected session(s)", AllIcons.Actions.Download) {
            /** Downloads or re-downloads the logs of the selected sessions. */
            @Override
            public void actionPerformed(@NotNull AnActionEvent event) {
                downloadSelectedLogs();
            }

            /** Enables the action when a selected session is in Vault. */
            @Override
            public void update(@NotNull AnActionEvent event) {
                List<DeveloperLogItem<SdkDebugSession>> selected = getSelectedItems();
                boolean canDownload = selected.stream().anyMatch(DeveloperLogItem::isInVault);
                event.getPresentation().setEnabled(!selected.isEmpty() && canDownload);
            }
        });

        actionGroup.addSeparator();

        actionGroup.add(new AnAction("Analyze Logs", "Analyze selected downloaded logs", AllIcons.Actions.IntentionBulb) {
            /** Analyzes the downloaded logs of the selected sessions. */
            @Override
            public void actionPerformed(@NotNull AnActionEvent event) {
                analyzeSelectedLogs();
            }

            /** Enables the action when every selected session has been downloaded. */
            @Override
            public void update(@NotNull AnActionEvent event) {
                List<DeveloperLogItem<SdkDebugSession>> selected = getSelectedItems();
                boolean allLocal = selected.stream().allMatch(DeveloperLogItem::isLocal);
                event.getPresentation().setEnabled(!selected.isEmpty() && allLocal);
            }
        });

        actionGroup.add(new AnAction("Clear Local Files", "Delete selected session files from local drive", AllIcons.Actions.Cancel) {
            /** Deletes the downloaded files of the selected sessions. */
            @Override
            public void actionPerformed(@NotNull AnActionEvent event) {
                deleteSelectedLocalSessions();
            }

            /** Enables the action when a selected session has been downloaded. */
            @Override
            public void update(@NotNull AnActionEvent event) {
                List<DeveloperLogItem<SdkDebugSession>> selected = getSelectedItems();
                boolean anyLocal = selected.stream().anyMatch(DeveloperLogItem::isLocal);
                event.getPresentation().setEnabled(!selected.isEmpty() && anyLocal);
            }
        });

        actionGroup.addSeparator();

        actionGroup.add(createImportAction(DeveloperLogsDialog.LogType.SDK_DEBUG));

        actionGroup.addSeparator();

        actionGroup.add(new AnAction("Refresh", "Refresh list", AllIcons.Actions.Refresh) {
            /** Reloads the list of sessions. */
            @Override
            public void actionPerformed(@NotNull AnActionEvent event) {
                loadData();
            }
        });

        return actionGroup;
    }

    /**
     * Names this panel in dialog titles.
     *
     * @return "SDK Debug Log"
     */
    @Override
    protected String getFeatureName() {
        return "SDK Debug Log";
    }

    /**
     * The text shown when the table has no sessions.
     *
     * @return the empty table text, pointing to the create button
     */
    @Override
    protected String getEmptyTableText() {
        return "No debug sessions. Click + to create one";
    }

    /**
     * Loads sessions in the background: downloaded sessions from the local JSON files, then, when the
     * selected Vault is the connected one, every active and inactive session in Vault. Resolves the
     * session users' names, sorts newest first, and refreshes the table. A newer load replaces this one's
     * results, and the table keeps its current rows when the load fails, is canceled, or the Vault
     * session has expired.
     */
    @Override
    public void loadData() {
        if (!toolboxProject.prepareRequest()) return;

        int generation = startLoad();
        String selectedVaultId = getSelectedVaultId();
        boolean onConnectedVault = isOnConnectedVault();
        List<DeveloperLogItem<SdkDebugSession>> newItems = new ArrayList<>();
        Map<String, String> newUserNames = new HashMap<>();
        boolean[] vaultListFailed = {false};
        boolean[] loadCompleted = {false};

        runInBackground("Loading debug sessions", indicator -> {
            Map<String, DeveloperLogItem<SdkDebugSession>> itemMap = new HashMap<>();
            List<String> userIds = new ArrayList<>();

            File vaultLogsDir = new File(toolboxProject.getLogsDirectory(), "/debug/" + selectedVaultId);
            if (vaultLogsDir.exists()) {
                try {
                    List<File> jsonFiles = FileIO.getFiles(vaultLogsDir, ".json");
                    if (jsonFiles != null) {
                        ObjectMapper mapper = new ObjectMapper();
                        for (File jsonFile : jsonFiles) {
                            try {
                                SdkDebugSession session = mapper.readValue(jsonFile, SdkDebugSession.class);
                                itemMap.put(session.getId(), new DeveloperLogItem<>(session, false, true));
                                if (session.getUserId() != null) userIds.add(session.getUserId().toString());
                            } catch (Exception readFailure) {
                                logger.error("Error reading JSON file: " + jsonFile.getName(), readFailure);
                            }
                        }
                    }
                } catch (Exception listingFailure) {
                    logger.error("Error listing JSON files", listingFailure);
                }
            }

            if (onConnectedVault) {
                indicator.checkCanceled();
                SdkDebugSessionBulkResponse response = toolboxProject.getVaultClient()
                        .newRequest(LogRequest.class)
                        .setIncludeInactive(true)
                        .retrieveAllDebugLogs();

                if (toolboxProject.handleSessionExpiration(response)) {
                    return;
                }

                if (response != null && !response.isFailure() && response.getData() != null) {
                    for (SdkDebugSession vaultSession : response.getData()) {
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
            if (!isCurrentLoad(generation) || !loadCompleted[0]) {
                return;
            }
            allItems.clear();
            allItems.addAll(newItems);
            userNames.clear();
            userNames.putAll(newUserNames);
            filterAndUpdateTable();
            if (vaultListFailed[0]) {
                showStatus("Vault didn't return its debug sessions. Showing downloaded logs only", false);
            }
        });
    }

    /**
     * Resolves Vault user IDs to usernames by querying the Vault user table.
     *
     * @param userIds List of user IDs to resolve.
     * @return A map of user ID to username; empty if there are no IDs or the query fails.
     */
    private Map<String, String> resolveUserNames(List<String> userIds) {
        Map<String, String> resolved = new HashMap<>();
        if (!userIds.isEmpty()) {
            String ids = userIds.stream().distinct().map(id -> "'" + id + "'").collect(Collectors.joining(","));
            String query = "SELECT id, username__sys FROM user__sys WHERE id CONTAINS (" + ids + ")";

            QueryResponse queryResponse = toolboxProject.getVaultClient()
                    .newRequest(QueryRequest.class)
                    .query(query);

            if (toolboxProject.handleSessionExpiration(queryResponse)) {
                return resolved;
            }

            if (queryResponse != null && !queryResponse.isFailure()) {
                for (QueryResponse.QueryResult result : queryResponse.getData()) {
                    resolved.put(result.getString("id"), result.getString("username__sys"));
                }
            }
        }
        return resolved;
    }

    /**
     * Maps Vault log level codes to user-friendly labels.
     *
     * @param level The log level code from Vault.
     * @return A human-readable log level string.
     */
    private String formatLogLevel(String level) {
        if (level == null) return "";
        return switch (level) {
            case "all__sys" -> "ALL";
            case "exceptions__sys" -> "EXCEPTIONS";
            case "error__sys" -> "ERROR";
            case "warning__sys" -> "WARNING";
            case "info__sys" -> "INFO";
            case "debug__sys" -> "DEBUG";
            default -> level;
        };
    }

    /**
     * Maps Vault session status codes to user-friendly labels.
     *
     * @param status The status code from Vault.
     * @return A human-readable status string.
     */
    private String formatStatus(String status) {
        if (status == null) return "";
        return switch (status) {
            case "active__sys" -> "Active";
            case "inactive__sys" -> "Inactive";
            default -> status;
        };
    }

    /**
     * Opens the dialog to create a new SDK Debug session. The dialog creates the session in Vault and
     * closes only when that succeeded, so this reports the new session and reloads the list.
     */
    private void createSession() {
        CreateDebugSessionDialog dialog = new CreateDebugSessionDialog(toolboxProject);
        if (dialog.showAndGet()) {
            showStatus("Debug session " + dialog.getSessionName() + " created", true);
            loadData();
        }
    }

    /**
     * Deletes the selected debug sessions from Vault after the user confirms, and reports the result for
     * the whole selection. Not allowed on a Production Vault.
     */
    private void deleteSelectedVaultSessions() {
        List<SdkDebugSession> sessionsInVault = selectedSessionsInVault();
        if (sessionsInVault.isEmpty()) return;

        if (toolboxProject.isProductionVault()) {
            showError("Debug sessions can't be deleted from a Production Vault.");
            return;
        }
        if (!confirm("Delete Sessions from Vault",
                "Delete " + countOf(sessionsInVault.size(), "session") + " from Vault? Downloaded files are kept.", "Delete")) {
            return;
        }
        runOnEach(sessionsInVault, SdkDebugSession::getName,
                session -> toolboxProject.getVaultClient().newRequest(LogRequest.class).deleteDebugLog(session.getId()),
                "Deleting sessions", "session", "delete", "deleted from Vault");
    }

    /**
     * Resets the selected debug sessions in Vault after the user confirms, clearing their log data in
     * Vault, and reports the result for the whole selection.
     */
    private void resetSelectedSessions() {
        List<SdkDebugSession> sessionsInVault = selectedSessionsInVault();
        if (sessionsInVault.isEmpty()) return;

        if (!confirm("Reset Sessions",
                "Reset " + countOf(sessionsInVault.size(), "session") + "? Their logs in Vault are cleared. Downloaded files are kept.",
                "Reset")) {
            return;
        }
        runOnEach(sessionsInVault, SdkDebugSession::getName,
                session -> toolboxProject.getVaultClient().newRequest(LogRequest.class).resetDebugLog(session.getId()),
                "Resetting sessions", "session", "reset", "reset");
    }

    /**
     * Collects the selected sessions that exist in Vault, the only ones Vault actions can apply to.
     *
     * @return the selected sessions in Vault
     */
    private List<SdkDebugSession> selectedSessionsInVault() {
        List<SdkDebugSession> sessionsInVault = new ArrayList<>();
        for (DeveloperLogItem<SdkDebugSession> item : getSelectedItems()) {
            if (item.isInVault()) {
                sessionsInVault.add(item.getItem());
            }
        }
        return sessionsInVault;
    }

    /**
     * Downloads the logs of the selected sessions that are in Vault, asking first when any of
     * them would replace a downloaded copy, then reports completion and reloads the list.
     */
    @Override
    protected void downloadSelectedLogs() {
        List<DeveloperLogItem<SdkDebugSession>> selectedSessions = getSelectedItems();
        List<SdkDebugSession> toDownload = new ArrayList<>();
        int alreadyDownloadedCount = 0;

        for (DeveloperLogItem<SdkDebugSession> item : selectedSessions) {
            if (item.isInVault()) {
                toDownload.add(item.getItem());
                if (item.isLocal()) {
                    alreadyDownloadedCount++;
                }
            }
        }

        if (toDownload.isEmpty()) return;

        if (alreadyDownloadedCount > 0 && !confirm("Update Downloaded Logs",
                countOf(alreadyDownloadedCount, "selected log") + (alreadyDownloadedCount == 1 ? " was" : " were")
                        + " already downloaded. Download again and replace the downloaded copies with the latest from Vault?",
                "Download")) {
            return;
        }

        DownloadDebugLogTask task = new DownloadDebugLogTask(toolboxProject.getProject(), toDownload, () -> {
            showStatus(countOf(toDownload.size(), "log") + " downloaded", true);
            loadData();
        });
        task.queue();
    }

    /**
     * Analyzes the local log files for the selected debug sessions.
     * Unzips files if necessary and triggers an analysis task.
     */
    private void analyzeSelectedLogs() {
        List<DeveloperLogItem<SdkDebugSession>> selectedSessions = getSelectedItems();
        if (selectedSessions.isEmpty()) return;

        File vaultLogsDir = new File(toolboxProject.getLogsDirectory(), "/debug/" + getSelectedVaultId());

        List<File> allTxtFilesToAnalyze = new ArrayList<>();
        List<String> selectedIds = new ArrayList<>();

        for (DeveloperLogItem<SdkDebugSession> item : selectedSessions) {
            if (item.isLocal()) {
                String baseFilename = item.getItem().getName() + "." + item.getItem().getId();
                File sessionDir = new File(vaultLogsDir, baseFilename);
                File zipFile = new File(sessionDir, baseFilename + ".zip");

                if (zipFile.exists()) {
                    try {
                        FileIO.unzipFiles(zipFile, sessionDir);
                    } catch (Exception unzipFailure) {
                        logger.error("Failed to unzip debug log", unzipFailure);
                    }
                }

                try {
                    List<File> extractedTxtFiles = FileIO.getFiles(sessionDir, ".txt");
                    if (extractedTxtFiles != null && !extractedTxtFiles.isEmpty()) {
                        allTxtFilesToAnalyze.addAll(extractedTxtFiles);
                        selectedIds.add(item.getItem().getId());
                    }
                } catch (Exception listingFailure) {
                    logger.error("Failed to find txt files in session directory", listingFailure);
                }
            }
        }

        if (!allTxtFilesToAnalyze.isEmpty()) {
            String logIdSuffix;
            if (selectedIds.size() == 1) {
                logIdSuffix = selectedIds.get(0);
            } else {
                logIdSuffix = "bulk_" + selectedIds.size() + "_sessions_" + Date.getDateTimeAsFileName(ZonedDateTime.now());
            }

            AnalyzeLocalDebugLogTask task = new AnalyzeLocalDebugLogTask(
                    toolboxProject.getProject(),
                    allTxtFilesToAnalyze,
                    logIdSuffix
            );
            task.queue();

        } else {
            showWarning("The selected sessions have no downloaded log files to analyze. Download them first.");
        }
    }

    /**
     * Deletes the downloaded files of the selected debug sessions after the user confirms, then reports
     * how many were deleted, or which ones couldn't be.
     */
    private void deleteSelectedLocalSessions() {
        List<DeveloperLogItem<SdkDebugSession>> localSessions = new ArrayList<>();
        for (DeveloperLogItem<SdkDebugSession> item : getSelectedItems()) {
            if (item.isLocal()) {
                localSessions.add(item);
            }
        }
        if (localSessions.isEmpty()) return;

        if (!confirm("Delete Downloaded Files",
                "Delete the downloaded files of " + countOf(localSessions.size(), "session") + "? Sessions in Vault are kept.", "Delete")) {
            return;
        }

        File vaultLogsDir = new File(toolboxProject.getLogsDirectory(), "/debug/" + getSelectedVaultId());
        List<String> failures = new ArrayList<>();
        for (DeveloperLogItem<SdkDebugSession> item : localSessions) {
            String baseFilename = item.getItem().getName() + "." + item.getItem().getId();
            File sessionDir = new File(vaultLogsDir, baseFilename);
            if (sessionDir.exists()) {
                try {
                    FileUtils.deleteDirectory(sessionDir);
                } catch (IOException deleteFailure) {
                    logger.error("Failed to delete debug log directory: " + sessionDir.getName(), deleteFailure);
                    failures.add(item.getItem().getName() + ": " + FailureText.of(deleteFailure));
                }
            }
        }

        ApplicationManager.getApplication().invokeLater(() -> {
            VirtualFile vaultLogsVirtualDirectory = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(vaultLogsDir);
            if (vaultLogsVirtualDirectory != null) {
                vaultLogsVirtualDirectory.refresh(true, true);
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
