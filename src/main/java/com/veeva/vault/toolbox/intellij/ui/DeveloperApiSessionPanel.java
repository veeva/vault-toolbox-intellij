package com.veeva.vault.toolbox.intellij.ui;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.intellij.icons.AllIcons;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowId;
import com.intellij.openapi.wm.ToolWindowManager;
import com.intellij.ide.projectView.ProjectView;
import com.veeva.vault.toolbox.core.utils.FileIO;
import com.veeva.vault.toolbox.intellij.project.ToolboxProject;
import com.veeva.vault.toolbox.intellij.tasks.AnalyzeLocalApiLogTask;
import com.veeva.vault.toolbox.intellij.tasks.DownloadApiLogTask;
import com.veeva.vault.toolbox.core.models.SdkApiSession;
import com.veeva.vault.toolbox.intellij.ui.fileviewer.FileViewerDialog;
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
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Panel for managing and analyzing Vault API Usage logs.
 * Supports downloading remote logs, viewing local log files, and running analysis tasks.
 */
public class DeveloperApiSessionPanel extends AbstractDeveloperSessionPanel<SdkApiSession> {
    private static final Logger logger = LoggerFactory.getLogger(DeveloperApiSessionPanel.class);

    /**
     * Initializes the API session panel.
     *
     * @param toolboxProject The toolbox project context.
     */
    public DeveloperApiSessionPanel(ToolboxProject toolboxProject) {
        super(toolboxProject);
        initUI();

        setupIconRenderer();

        MouseAdapter localMouseAdapter = new MouseAdapter() {
            /**
             * Opens or locates the session file when the user clicks a View or Locate cell.
             *
             * @param event the mouse event
             */
            @Override
            public void mouseClicked(MouseEvent event) {
                int row = sessionTable.rowAtPoint(event.getPoint());
                int column = sessionTable.columnAtPoint(event.getPoint());

                if (row >= 0 && column >= 0) {
                    String columnName = sessionTable.getColumnName(column);
                    DeveloperLogItem<SdkApiSession> item = allItems.get(sessionTable.convertRowIndexToModel(row));

                    if (item.isLocal()) {
                        File vaultLogsDir = new File(toolboxProject.getLogsDirectory(), "/api/" + getSelectedVaultId());
                        File dateDir = new File(vaultLogsDir, item.getItem().getLogDate());

                        if (dateDir.exists()) {
                            boolean isActionIcon = "View".equals(columnName) || "Locate".equals(columnName);

                            if ((isActionIcon && event.getClickCount() == 1) || (!isActionIcon && event.getClickCount() == 2)) {
                                if ("Locate".equals(columnName)) {
                                    VirtualFile virtualFile = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(dateDir);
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
                                    new FileViewerDialog(toolboxProject.getProject(), dateDir).show();
                                }
                            }
                        }
                    }
                }
            }

            /**
             * Shows a hand cursor over the clickable View and Locate cells.
             *
             * @param event the mouse event
             */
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
     * Names the logs subdirectory that holds API usage logs.
     *
     * @return {@code api}
     */
    @Override
    protected String getLogTypeSubdir() {
        return "api";
    }

    /**
     * Lists the table's column names.
     *
     * @return the column names, in display order
     */
    @Override
    protected String[] getColumnNames() {
        return new String[]{"Select", "API Date", "View", "Locate"};
    }

    /**
     * Populates a row in the table model for the given API session item.
     *
     * @param item The item to populate the row with.
     */
    @Override
    protected void populateRow(DeveloperLogItem<SdkApiSession> item) {
        tableModel.addRow(new Object[]{
                false,
                item.getItem().getLogDate(),
                item.isLocal() ? AllIcons.Actions.Show : null,
                item.isLocal() ? AllIcons.General.Locate : null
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

        actionGroup.add(new AnAction("Download Log", "Download API usage logs for selected dates", AllIcons.Actions.Download) {
            /**
             * Downloads the selected logs from Vault.
             *
             * @param event the action event
             */
            @Override
            public void actionPerformed(@NotNull AnActionEvent event) {
                downloadSelectedLogs();
            }

            /**
             * Enables the action when a selected log is in Vault and not yet downloaded.
             *
             * @param event the action event
             */
            @Override
            public void update(@NotNull AnActionEvent event) {
                List<DeveloperLogItem<SdkApiSession>> selected = getSelectedItems();
                boolean canDownload = selected.stream().anyMatch(item -> item.isInVault() && !item.isLocal());
                event.getPresentation().setEnabled(!selected.isEmpty() && canDownload);
            }
        });

        actionGroup.addSeparator();

        actionGroup.add(new AnAction("Analyze Logs", "Analyze selected downloaded logs", AllIcons.Actions.IntentionBulb) {
            /**
             * Analyzes the selected downloaded logs.
             *
             * @param event the action event
             */
            @Override
            public void actionPerformed(@NotNull AnActionEvent event) {
                analyzeSelectedLogs();
            }

            /**
             * Enables the action when every selected log has been downloaded.
             *
             * @param event the action event
             */
            @Override
            public void update(@NotNull AnActionEvent event) {
                List<DeveloperLogItem<SdkApiSession>> selected = getSelectedItems();
                boolean allLocal = selected.stream().allMatch(DeveloperLogItem::isLocal);
                event.getPresentation().setEnabled(!selected.isEmpty() && allLocal);
            }
        });

        actionGroup.add(new AnAction("Clear Local Files", "Delete selected session files from local drive", AllIcons.Actions.Cancel) {
            /**
             * Deletes the downloaded files of the selected logs.
             *
             * @param event the action event
             */
            @Override
            public void actionPerformed(@NotNull AnActionEvent event) {
                deleteSelectedLocalSessions();
            }

            /**
             * Enables the action when a selected log has been downloaded.
             *
             * @param event the action event
             */
            @Override
            public void update(@NotNull AnActionEvent event) {
                List<DeveloperLogItem<SdkApiSession>> selected = getSelectedItems();
                boolean anyLocal = selected.stream().anyMatch(DeveloperLogItem::isLocal);
                event.getPresentation().setEnabled(!selected.isEmpty() && anyLocal);
            }
        });

        actionGroup.addSeparator();

        actionGroup.add(createImportAction(DeveloperLogsDialog.LogType.API_USAGE));

        actionGroup.addSeparator();

        actionGroup.add(new AnAction("Refresh", "Refresh list", AllIcons.Actions.Refresh) {
            /**
             * Reloads the list of logs.
             *
             * @param event the action event
             */
            @Override
            public void actionPerformed(@NotNull AnActionEvent event) {
                loadData();
            }
        });

        return actionGroup;
    }

    /**
     * Loads the downloaded logs from disk and, when the selected Vault is the connected one, adds the last
     * 30 days of logs available in Vault, then shows them newest first. Runs in the background; a newer load
     * replaces this one's results, and a failed or canceled load keeps the rows already shown.
     */
    @Override
    public void loadData() {
        int generation = startLoad();
        String selectedVaultId = getSelectedVaultId();
        boolean onConnectedVault = isOnConnectedVault();
        List<DeveloperLogItem<SdkApiSession>> newItems = new ArrayList<>();
        boolean[] loadCompleted = {false};

        runInBackground("Loading API usage logs", indicator -> {
            Map<String, DeveloperLogItem<SdkApiSession>> itemMap = new HashMap<>();
            File vaultLogsDir = new File(toolboxProject.getLogsDirectory(), "/api/" + selectedVaultId);

            if (vaultLogsDir.exists()) {
                try {
                    List<File> jsonFiles = FileIO.getFiles(vaultLogsDir, ".json");

                    if (jsonFiles != null) {
                        ObjectMapper mapper = new ObjectMapper();
                        for (File jsonFile : jsonFiles) {
                            indicator.checkCanceled();
                            try {
                                SdkApiSession session = mapper.readValue(jsonFile, SdkApiSession.class);
                                session.setFileName(jsonFile.getParentFile().getName());
                                itemMap.put(session.getLogDate(), new DeveloperLogItem<>(session, false, true));
                            } catch (Exception readFailure) {
                                logger.error("Error reading JSON file: " + jsonFile.getName(), readFailure);
                            }
                        }
                    }
                } catch (ProcessCanceledException cancellation) {
                    throw cancellation;
                } catch (Exception listingFailure) {
                    logger.error("Error listing JSON files", listingFailure);
                }
            }

            if (onConnectedVault) {
                LocalDate today = LocalDate.now(ZoneId.of("UTC"));
                for (int i = 0; i < 30; i++) {
                    String dateString = DateTimeFormatter.ofPattern("yyyy-MM-dd").format(today.minusDays(i));

                    if (itemMap.containsKey(dateString)) {
                        itemMap.get(dateString).setInVault(true);
                    } else {
                        SdkApiSession vaultSession = new SdkApiSession();
                        vaultSession.setLogDate(dateString);
                        itemMap.put(dateString, new DeveloperLogItem<>(vaultSession, true, false));
                    }
                }
            }

            newItems.addAll(itemMap.values());
            newItems.sort((first, second) -> second.getItem().getLogDate().compareTo(first.getItem().getLogDate()));
            loadCompleted[0] = true;
        }, () -> {
            if (!isCurrentLoad(generation) || !loadCompleted[0]) {
                return;
            }
            allItems.clear();
            allItems.addAll(newItems);
            filterAndUpdateTable();
        });
    }

    /**
     * Downloads the logs for the selected items in the session table.
     */
    @Override
    protected void downloadSelectedLogs() {
        List<DeveloperLogItem<SdkApiSession>> selectedSessions = getSelectedItems();
        if (selectedSessions.isEmpty()) return;

        LocalDate minDate = null;
        LocalDate maxDate = null;

        for (DeveloperLogItem<SdkApiSession> item : selectedSessions) {
            if (item.isInVault() && !item.isLocal()) {
                LocalDate date = LocalDate.parse(item.getItem().getLogDate(), DateTimeFormatter.ofPattern("yyyy-MM-dd"));
                if (minDate == null || date.isBefore(minDate)) minDate = date;
                if (maxDate == null || date.isAfter(maxDate)) maxDate = date;
            }
        }

        if (minDate != null && maxDate != null) {
            String completedText = minDate.equals(maxDate)
                    ? "API usage log for " + minDate + " downloaded"
                    : "API usage logs from " + minDate + " to " + maxDate + " downloaded";
            DownloadApiLogTask task = new DownloadApiLogTask(toolboxProject.getProject(), minDate, maxDate, () -> {
                showStatus(completedText, true);
                loadData();
            });
            task.queue();
        }
    }

    /**
     * Initiates the analysis task for selected local API logs.
     */
    private void analyzeSelectedLogs() {
        List<DeveloperLogItem<SdkApiSession>> selectedSessions = getSelectedItems();
        if (selectedSessions.isEmpty()) return;

        File vaultLogsDir = new File(toolboxProject.getLogsDirectory(), "/api/" + getSelectedVaultId());
        List<File> csvFiles = new ArrayList<>();

        for (DeveloperLogItem<SdkApiSession> item : selectedSessions) {
            if (item.isLocal()) {
                File dateDir = new File(vaultLogsDir, item.getItem().getLogDate());

                if (dateDir.exists()) {
                    File[] foundCsvs = dateDir.listFiles((dir, name) -> name.toLowerCase().endsWith(".csv"));

                    if (foundCsvs != null && foundCsvs.length > 0) {
                        csvFiles.add(foundCsvs[0]);
                    }
                }
            }
        }

        if (csvFiles.isEmpty()) {
            showWarning("The selected logs have no downloaded CSV files to analyze. Download them first.");
            return;
        }

        AnalyzeLocalApiLogTask task = new AnalyzeLocalApiLogTask(toolboxProject.getProject(), csvFiles);
        task.queue();
    }

    /**
     * Deletes the downloaded files of the selected logs after the user confirms, then reports how many were
     * deleted, or which ones couldn't be.
     */
    private void deleteSelectedLocalSessions() {
        List<DeveloperLogItem<SdkApiSession>> localLogs = new ArrayList<>();
        for (DeveloperLogItem<SdkApiSession> item : getSelectedItems()) {
            if (item.isLocal()) {
                localLogs.add(item);
            }
        }
        if (localLogs.isEmpty()) return;

        if (!confirm("Delete Downloaded Files",
                "Delete the downloaded files of " + countOf(localLogs.size(), "log") + "?", "Delete")) {
            return;
        }

        File vaultLogsDir = new File(toolboxProject.getLogsDirectory(), "/api/" + getSelectedVaultId());
        List<String> failures = new ArrayList<>();
        for (DeveloperLogItem<SdkApiSession> item : localLogs) {
            File dateDir = new File(vaultLogsDir, item.getItem().getLogDate());
            if (dateDir.exists()) {
                try {
                    FileUtils.deleteDirectory(dateDir);
                } catch (IOException deleteFailure) {
                    logger.error("Failed to delete log directory: {}", dateDir.getAbsolutePath(), deleteFailure);
                    failures.add(item.getItem().getLogDate() + ": " + FailureText.of(deleteFailure));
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
            showStatus("Downloaded files of " + countOf(localLogs.size(), "log") + " deleted", true);
        } else {
            showError("Couldn't delete the downloaded files of " + failures.size() + " of "
                    + countOf(localLogs.size(), "log") + ":\n" + String.join("\n", failures));
        }
        loadData();
    }

    /**
     * Names this panel in dialog titles.
     *
     * @return "API Usage Log"
     */
    @Override
    protected String getFeatureName() {
        return "API Usage Log";
    }

    /**
     * The text shown when the table has no logs, which happens for a Vault other than the connected one
     * when none of its logs are downloaded.
     *
     * @return the empty table text, pointing to the ways logs get into this panel
     */
    @Override
    protected String getEmptyTableText() {
        return "No API usage logs. Connect to this Vault to download them, or use Import Logs";
    }
}
