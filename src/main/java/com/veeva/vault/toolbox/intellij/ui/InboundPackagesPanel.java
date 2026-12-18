package com.veeva.vault.toolbox.intellij.ui;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.intellij.icons.AllIcons;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowId;
import com.intellij.openapi.wm.ToolWindowManager;
import com.intellij.ide.projectView.ProjectView;
import com.veeva.vault.toolbox.core.utils.Date;
import com.veeva.vault.toolbox.intellij.listeners.ConnectionListener;
import com.veeva.vault.toolbox.intellij.project.ToolboxProject;
import com.veeva.vault.toolbox.intellij.tasks.DownloadDeploymentLogsTask;
import com.veeva.vault.toolbox.intellij.ui.fileviewer.FileViewerDialog;
import com.veeva.vault.vapil.api.model.response.QueryResponse;
import com.veeva.vault.vapil.api.request.QueryRequest;
import org.apache.commons.io.FileUtils;
import com.intellij.ui.table.JBTable;
import org.jetbrains.annotations.NotNull;

import javax.swing.*;
import javax.swing.table.TableCellRenderer;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.File;
import java.io.IOException;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Panel for managing inbound Vault packages retrieved from a Vault instance.
 * Supports viewing deployment logs, downloading remote logs, and status tracking.
 */
public class InboundPackagesPanel extends AbstractDeploymentPanel<QueryResponse.QueryResult> {
    private static final Logger logger = LoggerFactory.getLogger(InboundPackagesPanel.class);

    /**
     * Initializes the inbound packages panel with the specified project context.
     *
     * @param toolboxProject   The toolbox project context.
     * @param parentDisposable Disposable whose disposal removes the connection listener this panel
     *                         registers on the project-wide toolbox project.
     */
    public InboundPackagesPanel(ToolboxProject toolboxProject, Disposable parentDisposable) {
        super(toolboxProject);
        initUI();

        ConnectionListener connectionListener = new ConnectionListener() {
            /**
             * Reloads the inbound packages once a Vault connection is established.
             */
            @Override
            public void connected() {
                ApplicationManager.getApplication().invokeLater(InboundPackagesPanel.this::loadData);
            }

            /**
             * Clears the table when the Vault connection ends.
             */
            @Override
            public void disconnected() {
                ApplicationManager.getApplication().invokeLater(() -> {
                    allItems.clear();
                    tableModel.setRowCount(0);
                    filterAndUpdateTable();
                });
            }
        };
        toolboxProject.addConnectionListener(connectionListener);
        Disposer.register(parentDisposable, () -> toolboxProject.removeConnectionListener(connectionListener));

        MouseAdapter localMouseAdapter = new MouseAdapter() {
            /**
             * Opens a package's downloaded log folder: a single click on the View icon or a double
             * click elsewhere on the row opens it in the file viewer, and a single click on the
             * Locate icon selects it in the Project view.
             *
             * @param mouseEvent The mouse click event on the deployment table.
             */
            @Override
            public void mouseClicked(MouseEvent mouseEvent) {
                int row = deploymentTable.rowAtPoint(mouseEvent.getPoint());
                int column = deploymentTable.columnAtPoint(mouseEvent.getPoint());

                if (row >= 0 && column >= 0) {
                    String columnName = deploymentTable.getColumnName(column);
                    DeploymentItem<QueryResponse.QueryResult> item = allItems.get(deploymentTable.convertRowIndexToModel(row));

                    if (item.isLocal()) {
                        String packageId = item.getItem().getString("id");
                        String packageName = item.getItem().getString("name__v");

                        if (packageId != null) {
                            File logDir = new File(toolboxProject.getLogsDirectory(), "deployment/" + toolboxProject.getVaultId() + "/" + packageName + "." + packageId);

                            if (logDir.exists()) {
                                boolean isActionIcon = "View".equals(columnName) || "Locate".equals(columnName);

                                if ((isActionIcon && mouseEvent.getClickCount() == 1) || (!isActionIcon && mouseEvent.getClickCount() == 2)) {
                                    if ("Locate".equals(columnName)) {
                                        VirtualFile virtualFile = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(logDir);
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
                                        new FileViewerDialog(toolboxProject.getProject(), logDir).show();
                                    }
                                }
                            }
                        }
                    }
                }
            }

            /**
             * Shows a hand cursor while hovering over a View or Locate icon, and the default cursor elsewhere.
             *
             * @param mouseEvent The mouse move event on the deployment table.
             */
            @Override
            public void mouseMoved(MouseEvent mouseEvent) {
                int row = deploymentTable.rowAtPoint(mouseEvent.getPoint());
                int column = deploymentTable.columnAtPoint(mouseEvent.getPoint());
                if (row >= 0 && column >= 0) {
                    String columnName = deploymentTable.getColumnName(column);
                    if ("View".equals(columnName) || "Locate".equals(columnName)) {
                        Object value = deploymentTable.getValueAt(row, column);
                        if (value != null) {
                            deploymentTable.setCursor(new Cursor(Cursor.HAND_CURSOR));
                            return;
                        }
                    }
                }
                deploymentTable.setCursor(new Cursor(Cursor.DEFAULT_CURSOR));
            }
        };

        deploymentTable.addMouseListener(localMouseAdapter);
        deploymentTable.addMouseMotionListener(localMouseAdapter);
    }

    /**
     * Gets the column names for the inbound packages table.
     *
     * @return An array of column names.
     */
    @Override
    protected String[] getColumnNames() {
        return new String[]{"Select", "View", "Locate", "Name", "Summary", "Description", "Deployment Status", "Modified Date"};
    }

    /**
     * Configures column widths and cell renderers for the inbound packages table.
     *
     * @param table The table to configure.
     */
    @Override
    protected void setupColumnWidths(JBTable table) {
        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);

        TableCellRenderer defaultIconRenderer = table.getDefaultRenderer(Icon.class);

        TableCellRenderer clickableIconRenderer = (renderedTable, value, isSelected, hasFocus, row, column) -> {
            Component component = defaultIconRenderer.getTableCellRendererComponent(renderedTable, value, isSelected, hasFocus, row, column);
            if (component instanceof JComponent) {
                String columnName = table.getColumnName(column);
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

        table.getColumnModel().getColumn(1).setCellRenderer(clickableIconRenderer);
        table.getColumnModel().getColumn(2).setCellRenderer(clickableIconRenderer);

        table.getColumnModel().getColumn(0).setMinWidth(50);
        table.getColumnModel().getColumn(0).setMaxWidth(50);
        table.getColumnModel().getColumn(1).setMinWidth(50);
        table.getColumnModel().getColumn(1).setMaxWidth(50);
        table.getColumnModel().getColumn(2).setMinWidth(50);
        table.getColumnModel().getColumn(2).setMaxWidth(50);
    }

    /**
     * Creates the action group for the toolbar.
     *
     * @return The created DefaultActionGroup.
     */
    @Override
    protected DefaultActionGroup createActionGroup() {
        DefaultActionGroup actionGroup = new DefaultActionGroup();

        actionGroup.add(new AnAction("Download", "Download selected package logs", AllIcons.Actions.Download) {
            /**
             * Downloads the deployment logs of every checked package that has none locally, then
             * refreshes the project, reloads the table and reports how many downloads failed.
             *
             * @param actionEvent The action event.
             */
            @Override
            public void actionPerformed(@NotNull AnActionEvent actionEvent) {
                List<DeploymentItem<QueryResponse.QueryResult>> selected = getSelectedItems();
                if (selected.isEmpty()) return;

                final AtomicInteger downloadsRemaining = new AtomicInteger(selected.size());
                final AtomicInteger downloadsFailed = new AtomicInteger();

                Runnable onAllDownloadsComplete = () -> ApplicationManager.getApplication().invokeLater(() -> {
                    if (toolboxProject != null) {
                        toolboxProject.refresh();
                    }
                    loadData();
                    showDownloadSummary(selected.size(), downloadsFailed.get());
                });

                for (DeploymentItem<QueryResponse.QueryResult> item : selected) {
                    QueryResponse.QueryResult packageRecord = item.getItem();
                    String packageId = packageRecord.getString("id");
                    String packageName = packageRecord.getString("name__v");
                    if (packageId != null) {
                        File logDir = new File(toolboxProject.getLogsDirectory(), "deployment/" + toolboxProject.getVaultId() + "/" + packageName + "." + packageId);
                        if (logDir.exists() && logDir.isDirectory() && logDir.list() != null && logDir.list().length > 0) {
                            if (downloadsRemaining.decrementAndGet() == 0) {
                                onAllDownloadsComplete.run();
                            }
                            continue;
                        }

                        ApplicationManager.getApplication().invokeLater(() -> {
                            DownloadDeploymentLogsTask task =
                                    new DownloadDeploymentLogsTask(toolboxProject.getProject(), packageId, packageName) {
                                        /**
                                         * Counts the download as failed unless it succeeded, then reports
                                         * the outcome once every selected package has finished.
                                         */
                                        @Override
                                        public void onFinished() {
                                            super.onFinished();
                                            if (!isSucceeded()) {
                                                downloadsFailed.incrementAndGet();
                                            }
                                            if (downloadsRemaining.decrementAndGet() == 0) {
                                                onAllDownloadsComplete.run();
                                            }
                                        }
                                    };
                            task.queue();
                        });
                    } else {
                        downloadsFailed.incrementAndGet();
                        if (downloadsRemaining.decrementAndGet() == 0) {
                            onAllDownloadsComplete.run();
                        }
                    }
                }
            }

            /**
             * Enables the action only while at least one package is checked.
             *
             * @param actionEvent The action event whose presentation is updated.
             */
            @Override
            public void update(@NotNull AnActionEvent actionEvent) {
                actionEvent.getPresentation().setEnabled(!getSelectedItems().isEmpty());
            }
        });

        actionGroup.add(new AnAction("Clear Local Logs", "Delete local logs for selected packages", AllIcons.Actions.Cancel) {
            /**
             * Deletes the local deployment logs of the checked packages after confirmation, then
             * refreshes the logs directory and reloads the table.
             *
             * @param actionEvent The action event.
             */
            @Override
            public void actionPerformed(@NotNull AnActionEvent actionEvent) {
                List<DeploymentItem<QueryResponse.QueryResult>> selected = getSelectedItems();
                if (!selected.isEmpty()) {
                    String packageCount = selected.size() == 1 ? "1 package" : selected.size() + " packages";
                    int confirm = Messages.showOkCancelDialog(InboundPackagesPanel.this,
                            "Delete the downloaded deployment logs of " + packageCount + "? The packages in Vault are kept.",
                            "Delete Deployment Logs", "Delete", Messages.getCancelButton(), Messages.getQuestionIcon());
                    if (confirm == Messages.OK) {
                        List<String> failedPackages = new ArrayList<>();
                        for (DeploymentItem<QueryResponse.QueryResult> item : selected) {
                            String packageId = item.getItem().getString("id");
                            String packageName = item.getItem().getString("name__v");
                            if (packageId != null) {
                                File logDir = new File(toolboxProject.getLogsDirectory(), "deployment/" + toolboxProject.getVaultId() + "/" + packageName + "." + packageId);
                                if (logDir.exists()) {
                                    try {
                                        FileUtils.deleteDirectory(logDir);
                                    } catch (IOException deleteFailure) {
                                        logger.warn("Could not delete deployment logs " + logDir, deleteFailure);
                                        failedPackages.add(packageName + ": " + FailureText.of(deleteFailure));
                                    }
                                }
                            }
                        }

                        VirtualFile vLogsDir = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(toolboxProject.getLogsDirectory());
                        if (vLogsDir != null) {
                            vLogsDir.refresh(false, true);
                        }

                        if (toolboxProject != null) {
                            toolboxProject.refresh();
                        }
                        if (!failedPackages.isEmpty()) {
                            Messages.showErrorDialog(InboundPackagesPanel.this,
                                    "Couldn't delete the deployment logs of " + failedPackages.size() + " of " + packageCount + ":\n"
                                            + String.join("\n", failedPackages), "Delete Deployment Logs");
                        }
                        loadData();
                    }
                }
            }

            /**
             * Enables the action only when at least one checked package has local logs.
             *
             * @param actionEvent The action event whose presentation is updated.
             */
            @Override
            public void update(@NotNull AnActionEvent actionEvent) {
                List<DeploymentItem<QueryResponse.QueryResult>> selected = getSelectedItems();
                boolean anyLocal = selected.stream().anyMatch(DeploymentItem::isLocal);
                actionEvent.getPresentation().setEnabled(!selected.isEmpty() && anyLocal);
            }
        });

        actionGroup.addSeparator();

        actionGroup.add(new AnAction("Refresh", "Refresh inbound packages", AllIcons.Actions.Refresh) {
            /**
             * Reloads the inbound packages from Vault.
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
     * Tells the user how the deployment log download went: an information message when every
     * selected package has its logs, otherwise a warning with the number that failed.
     *
     * @param packageCount  the number of packages selected for download
     * @param failedCount   the number of packages whose logs could not be downloaded
     */
    private void showDownloadSummary(int packageCount, int failedCount) {
        if (failedCount == 0) {
            Messages.showInfoMessage(toolboxProject.getProject(),
                    "Downloaded deployment logs for " + packageCount + " package(s).",
                    "Download Complete");
        } else {
            Messages.showWarningDialog(toolboxProject.getProject(),
                    "Could not download deployment logs for " + failedCount + " of " + packageCount + " package(s).",
                    "Download Incomplete");
        }
    }

    /**
     * Loads the data to be displayed in the panel.
     */
    @Override
    public void loadData() {
        if (!toolboxProject.isConnected()) {
            if (!toolboxProject.connectWithDialog()) {
                filterAndUpdateTable();
                return;
            }
        }

        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            try {
                String query = "SELECT id, name__v, summary__v, description__v, deployment_status__v, modified_date__v FROM vault_package__v ORDER BY modified_date__v DESC";
                QueryResponse response = toolboxProject.getVaultClient().newRequest(QueryRequest.class).query(query);

                if (toolboxProject.handleSessionExpiration(response)) {
                    SwingUtilities.invokeLater(() -> {
                        allItems.clear();
                        tableModel.setRowCount(0);
                        filterAndUpdateTable();
                    });
                    return;
                }

                List<DeploymentItem<QueryResponse.QueryResult>> newItems = new ArrayList<>();
                boolean isError = false;
                String errorMsg = "";

                if (response != null && !response.isFailure() && response.getData() != null) {
                    for (QueryResponse.QueryResult row : response.getData()) {
                        String packageId = row.getString("id");
                        String packageName = row.getString("name__v");
                        File logDir = new File(toolboxProject.getLogsDirectory(), "deployment/" + toolboxProject.getVaultId() + "/" + packageName + "." + packageId);
                        boolean isLocal = logDir.exists() && logDir.isDirectory() && logDir.list() != null && logDir.list().length > 0;
                        newItems.add(new DeploymentItem<>(row, true, isLocal));
                    }
                } else if (response != null) {
                    isError = true;
                    errorMsg = response.getResponseMessage();
                    if ((errorMsg == null || errorMsg.isEmpty()) && response.getErrors() != null && !response.getErrors().isEmpty()) {
                        errorMsg = response.getErrors().get(0).getMessage();
                    }
                }

                final boolean finalIsError = isError;
                final String finalErrorMsg = errorMsg;

                SwingUtilities.invokeLater(() -> {
                    allItems.clear();
                    tableModel.setRowCount(0);
                    allItems.addAll(newItems);
                    
                    if (finalIsError) {
                        Messages.showErrorDialog(this, "Vault couldn't return the inbound packages: "
                                + (finalErrorMsg != null && !finalErrorMsg.isBlank() ? finalErrorMsg : "Vault returned no details"),
                                "Inbound Packages");
                    }
                    filterAndUpdateTable();


                });
            } catch (Exception loadFailure) {
                if (toolboxProject.handleSessionExpiration(loadFailure)) {
                    SwingUtilities.invokeLater(() -> {
                        allItems.clear();
                        tableModel.setRowCount(0);
                        filterAndUpdateTable();
                    });
                    return;
                }
                SwingUtilities.invokeLater(() -> {
                    allItems.clear();
                    tableModel.setRowCount(0);
                    filterAndUpdateTable();
                });
            }
        });
    }

    /**
     * Populates a row in the table model for the given inbound package item.
     *
     * @param item The item to populate the row with.
     */
    @Override
    protected void populateRow(DeploymentItem<QueryResponse.QueryResult> item) {
        QueryResponse.QueryResult packageRecord = item.getItem();

        String deploymentStatus = "";
        if (packageRecord.getListString("deployment_status__v") != null && !packageRecord.getListString("deployment_status__v").isEmpty()) {
            deploymentStatus = packageRecord.getListString("deployment_status__v").get(0);
        }

        tableModel.addRow(new Object[]{
                false,
                item.isLocal() ? AllIcons.Actions.Show : null,
                item.isLocal() ? AllIcons.General.Locate : null,
                packageRecord.getString("name__v"),
                packageRecord.getString("summary__v"),
                packageRecord.getString("description__v"),
                formatStatus(deploymentStatus),
                Date.formatVaultDateTime(packageRecord.getString("modified_date__v"))
        });
    }

    /**
     * Converts raw Vault status codes into user-friendly display labels.
     *
     * @param status The raw status code from the Vault API.
     * @return A human-readable status string.
     */
    private String formatStatus(String status) {
        if (status == null) return "";
        switch (status) {
            case "imported__v": return "Imported";
            case "verified__v": return "Verified";
            case "not_verified__v": return "Not Verified";
            case "in_deploy__v": return "In Deployment";
            case "deployed__v": return "Deployed";
            case "deployed_with_warning__v": return "Deployed with warnings";
            case "not_supported__v": return "Not Supported";
            case "skipped__v": return "Skipped";
            case "error__v": return "Error";
            case "failed_with_partial_commit__v": return "Failed with Partial Commit";
            case "deployed_with_failures__v": return "Deployed with failures";
            case "deployed_with_error__v": return "Deployed with error";
            case "blocked__v": return "Blocked";
            case "queued__v": return "Queued";
            default: return status;
        }
    }

    /**
     * The text shown when the table has no packages.
     *
     * @return the empty table text
     */
    @Override
    protected String getEmptyTableText() {
        return "No inbound packages in this Vault";
    }
}
