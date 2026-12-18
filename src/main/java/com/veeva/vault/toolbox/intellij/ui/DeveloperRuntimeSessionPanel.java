package com.veeva.vault.toolbox.intellij.ui;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.intellij.icons.AllIcons;
import com.intellij.ide.projectView.ProjectView;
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
import com.veeva.vault.toolbox.core.models.SdkRuntimeSession;
import com.veeva.vault.toolbox.core.utils.FileIO;
import com.veeva.vault.toolbox.intellij.project.ToolboxProject;
import com.veeva.vault.toolbox.intellij.tasks.AnalyzeLocalRuntimeLogTask;
import com.veeva.vault.toolbox.intellij.tasks.DownloadRuntimeLogTask;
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
 * Panel for managing and analyzing Vault SDK Runtime logs.
 * Provides capabilities to download logs from Vault, view local log files,
 * and perform analysis on runtime performance data.
 */
public class DeveloperRuntimeSessionPanel extends AbstractDeveloperSessionPanel<SdkRuntimeSession> {
    private static final Logger logger = LoggerFactory.getLogger(DeveloperRuntimeSessionPanel.class);

    /**
     * Initializes the SDK Runtime session panel.
     *
     * @param toolboxProject The toolbox project context.
     */
    public DeveloperRuntimeSessionPanel(ToolboxProject toolboxProject) {
        super(toolboxProject);
        initUI();

        setupIconRenderer();

        MouseAdapter localMouseAdapter = new MouseAdapter() {
            /**
             * Opens a downloaded log date folder: a single click on the View icon or a double click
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
                    DeveloperLogItem<SdkRuntimeSession> item = allItems.get(sessionTable.convertRowIndexToModel(row));

                    if (item.isLocal()) {
                        File vaultLogsDir = new File(toolboxProject.getLogsDirectory(), "/runtime/" + getSelectedVaultId());
                        File dateDir = new File(vaultLogsDir, item.getItem().getLogDate());

                        if (dateDir.exists()) {
                            boolean isActionIcon = "View".equals(columnName) || "Locate".equals(columnName);

                            if ((isActionIcon && mouseEvent.getClickCount() == 1) || (!isActionIcon && mouseEvent.getClickCount() == 2)) {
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

        sessionTable.getColumnModel().getColumn(1).setCellRenderer(clickableIconRenderer);
        sessionTable.getColumnModel().getColumn(2).setCellRenderer(clickableIconRenderer);
    }

    /**
     * Returns the logs subdirectory that holds runtime logs.
     *
     * @return {@code "runtime"}.
     */
    @Override
    protected String getLogTypeSubdir() {
        return "runtime";
    }

    /**
     * Gets the column names for the SDK Runtime session table.
     *
     * @return An array of column names.
     */
    @Override
    protected String[] getColumnNames() {
        return new String[]{"Select", "View", "Locate", "SDK Date"};
    }

    /**
     * Creates the action group for the toolbar.
     *
     * @return The created DefaultActionGroup.
     */
    @Override
    protected DefaultActionGroup createActionGroup() {
        DefaultActionGroup actionGroup = new DefaultActionGroup();

        actionGroup.add(new AnAction("Download Log", "Download Runtime usage logs for selected dates", AllIcons.Actions.Download) {
            /**
             * Downloads the runtime logs for the checked dates.
             *
             * @param actionEvent The action event.
             */
            @Override
            public void actionPerformed(@NotNull AnActionEvent actionEvent) {
                downloadSelectedLogs();
            }

            /**
             * Enables the action only when at least one checked date is available in Vault.
             *
             * @param actionEvent The action event whose presentation is updated.
             */
            @Override
            public void update(@NotNull AnActionEvent actionEvent) {
                List<DeveloperLogItem<SdkRuntimeSession>> selected = getSelectedItems();
                boolean canDownload = selected.stream().anyMatch(DeveloperLogItem::isInVault);
                actionEvent.getPresentation().setEnabled(!selected.isEmpty() && canDownload);
            }
        });

        actionGroup.addSeparator();

        actionGroup.add(new AnAction("Analyze Logs", "Analyze selected downloaded logs", AllIcons.Actions.IntentionBulb) {
            /**
             * Analyzes the CSV files of the checked, downloaded dates.
             *
             * @param actionEvent The action event.
             */
            @Override
            public void actionPerformed(@NotNull AnActionEvent actionEvent) {
                analyzeSelectedLogs();
            }

            /**
             * Enables the action only when every checked date has been downloaded.
             *
             * @param actionEvent The action event whose presentation is updated.
             */
            @Override
            public void update(@NotNull AnActionEvent actionEvent) {
                List<DeveloperLogItem<SdkRuntimeSession>> selected = getSelectedItems();
                boolean allLocal = selected.stream().allMatch(DeveloperLogItem::isLocal);
                actionEvent.getPresentation().setEnabled(!selected.isEmpty() && allLocal);
            }
        });

        actionGroup.add(new AnAction("Clear Local Files", "Delete selected session files from local drive", AllIcons.Actions.Cancel) {
            /**
             * Deletes the downloaded files of the checked dates after confirmation.
             *
             * @param actionEvent The action event.
             */
            @Override
            public void actionPerformed(@NotNull AnActionEvent actionEvent) {
                deleteSelectedLocalSessions();
            }

            /**
             * Enables the action only when at least one checked date has been downloaded.
             *
             * @param actionEvent The action event whose presentation is updated.
             */
            @Override
            public void update(@NotNull AnActionEvent actionEvent) {
                List<DeveloperLogItem<SdkRuntimeSession>> selected = getSelectedItems();
                boolean anyLocal = selected.stream().anyMatch(DeveloperLogItem::isLocal);
                actionEvent.getPresentation().setEnabled(!selected.isEmpty() && anyLocal);
            }
        });

        actionGroup.addSeparator();

        actionGroup.add(createImportAction(DeveloperLogsDialog.LogType.SDK_RUNTIME));

        actionGroup.addSeparator();

        actionGroup.add(new AnAction("Refresh", "Refresh list", AllIcons.Actions.Refresh) {
            /**
             * Reloads the list of runtime log dates.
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
     * Loads the downloaded logs from disk and, when the selected Vault is the connected one, adds the last
     * 30 days of logs available in Vault, then shows them newest first. Runs in the background; a newer load
     * replaces this one's results, and a failed or canceled load keeps the rows already shown.
     */
    @Override
    public void loadData() {
        int generation = startLoad();
        String selectedVaultId = getSelectedVaultId();
        boolean onConnectedVault = isOnConnectedVault();
        List<DeveloperLogItem<SdkRuntimeSession>> newItems = new ArrayList<>();
        boolean[] loadCompleted = {false};

        runInBackground("Loading runtime logs", indicator -> {
            Map<String, DeveloperLogItem<SdkRuntimeSession>> itemMap = new HashMap<>();
            File vaultLogsDir = new File(toolboxProject.getLogsDirectory(), "/runtime/" + selectedVaultId);

            if (vaultLogsDir.exists()) {
                try {
                    List<File> jsonFiles = FileIO.getFiles(vaultLogsDir, ".json");
                    if (jsonFiles != null) {
                        ObjectMapper mapper = new ObjectMapper();
                        for (File jsonFile : jsonFiles) {
                            indicator.checkCanceled();
                            try {
                                SdkRuntimeSession session = mapper.readValue(jsonFile, SdkRuntimeSession.class);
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
                        SdkRuntimeSession vaultSession = new SdkRuntimeSession();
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
     * Populates a row in the table model for the given SDK Runtime session item.
     *
     * @param item The item to populate the row with.
     */
    @Override
    protected void populateRow(DeveloperLogItem<SdkRuntimeSession> item) {
        tableModel.addRow(new Object[]{
                false,
                item.isLocal() ? AllIcons.Actions.Show : null,
                item.isLocal() ? AllIcons.General.Locate : null,
                item.getItem().getLogDate()
        });
    }

    /**
     * Downloads the logs for the selected items in the session table.
     */
    @Override
    protected void downloadSelectedLogs() {
        List<DeveloperLogItem<SdkRuntimeSession>> selectedSessions = getSelectedItems();
        if (selectedSessions.isEmpty()) return;

        LocalDate minDate = null;
        LocalDate maxDate = null;
        boolean requiresOverwriteConfirmation = false;

        for (DeveloperLogItem<SdkRuntimeSession> item : selectedSessions) {
            if (item.isInVault()) {
                if (item.isLocal()) {
                    requiresOverwriteConfirmation = true;
                }

                LocalDate date = LocalDate.parse(item.getItem().getLogDate(), DateTimeFormatter.ofPattern("yyyy-MM-dd"));
                if (minDate == null || date.isBefore(minDate)) minDate = date;
                if (maxDate == null || date.isAfter(maxDate)) maxDate = date;
            }
        }

        if (requiresOverwriteConfirmation && !confirm("Download Logs Again",
                "Some of the selected logs are already downloaded. Replace their files with the latest from Vault?",
                "Download")) {
            return;
        }

        if (minDate != null && maxDate != null) {
            String completedText = minDate.equals(maxDate)
                    ? "Runtime log for " + minDate + " downloaded"
                    : "Runtime logs from " + minDate + " to " + maxDate + " downloaded";
            DownloadRuntimeLogTask task = new DownloadRuntimeLogTask(toolboxProject.getProject(), minDate, maxDate, () -> {
                showStatus(completedText, true);
                loadData();
            });
            task.queue();
        }
    }

    /**
     * Initiates the analysis of selected local runtime logs.
     */
    private void analyzeSelectedLogs() {
        List<DeveloperLogItem<SdkRuntimeSession>> selectedSessions = getSelectedItems();

        if (selectedSessions.isEmpty()) return;

        File vaultLogsDir = new File(toolboxProject.getLogsDirectory(), "/runtime/" + getSelectedVaultId());
        List<File> allCsvFiles = new ArrayList<>();

        for (DeveloperLogItem<SdkRuntimeSession> item : selectedSessions) {
            if (item.isLocal()) {
                File dateDir = new File(vaultLogsDir, item.getItem().getLogDate());

                if (dateDir.exists()) {
                    try {
                        List<File> extractedCsvFiles = FileIO.getFiles(dateDir, ".csv");
                        if (extractedCsvFiles != null && !extractedCsvFiles.isEmpty()) {
                            allCsvFiles.addAll(extractedCsvFiles);
                        }
                    } catch (Exception listingFailure) {
                        logger.error("Failed to find csv files in date directory: " + item.getItem().getLogDate(), listingFailure);
                    }
                }
            }
        }

        if (allCsvFiles.isEmpty()) {
            showWarning("The selected logs have no downloaded CSV files to analyze. Download them first.");
            return;
        }

        AnalyzeLocalRuntimeLogTask task = new AnalyzeLocalRuntimeLogTask(toolboxProject.getProject(), allCsvFiles);
        task.queue();
    }

    /**
     * Deletes the downloaded files of the selected logs after the user confirms, then reports how many were
     * deleted, or which ones couldn't be.
     */
    private void deleteSelectedLocalSessions() {
        List<DeveloperLogItem<SdkRuntimeSession>> localLogs = new ArrayList<>();
        for (DeveloperLogItem<SdkRuntimeSession> item : getSelectedItems()) {
            if (item.isLocal()) {
                localLogs.add(item);
            }
        }
        if (localLogs.isEmpty()) return;

        if (!confirm("Delete Downloaded Files",
                "Delete the downloaded files of " + countOf(localLogs.size(), "log") + "?", "Delete")) {
            return;
        }

        File vaultLogsDir = new File(toolboxProject.getLogsDirectory(), "/runtime/" + getSelectedVaultId());
        List<String> failures = new ArrayList<>();
        for (DeveloperLogItem<SdkRuntimeSession> item : localLogs) {
            File dateDir = new File(vaultLogsDir, item.getItem().getLogDate());
            if (dateDir.exists()) {
                try {
                    FileUtils.deleteDirectory(dateDir);
                } catch (IOException deleteFailure) {
                    logger.error("Failed to delete log directory: " + dateDir.getAbsolutePath(), deleteFailure);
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
     * @return "SDK Runtime Log"
     */
    @Override
    protected String getFeatureName() {
        return "SDK Runtime Log";
    }

    /**
     * The text shown when the table has no logs, which happens for a Vault other than the connected one
     * when none of its logs are downloaded.
     *
     * @return the empty table text, pointing to the ways logs get into this panel
     */
    @Override
    protected String getEmptyTableText() {
        return "No runtime logs. Connect to this Vault to download them, or use Import Logs";
    }
}
