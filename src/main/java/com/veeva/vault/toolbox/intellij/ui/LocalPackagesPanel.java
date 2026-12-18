package com.veeva.vault.toolbox.intellij.ui;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VfsUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowId;
import com.intellij.openapi.wm.ToolWindowManager;
import com.intellij.ide.projectView.ProjectView;
import com.veeva.vault.toolbox.core.models.VpkBuildManifest;
import com.veeva.vault.toolbox.intellij.project.ToolboxProject;
import com.veeva.vault.toolbox.intellij.tasks.BuildVpkTask;
import com.veeva.vault.toolbox.intellij.tasks.DeployVpkTask;
import com.veeva.vault.toolbox.intellij.tasks.ValidateVpkTask;
import com.veeva.vault.toolbox.intellij.ui.fileviewer.FileViewerDialog;
import icons.ToolboxIcons;
import org.apache.commons.io.FileUtils;
import com.intellij.ui.table.JBTable;
import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.*;
import javax.swing.table.TableCellRenderer;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Panel for managing Vault packages located in the local project directory.
 * Provides functionality for creating, editing, building, and deploying VPK packages.
 */
public class LocalPackagesPanel extends AbstractDeploymentPanel<File> {
    private static final Logger logger = LoggerFactory.getLogger(LocalPackagesPanel.class);

    /**
     * Initializes the local packages panel with the specified project context.
     *
     * @param toolboxProject The toolbox project context.
     */
    public LocalPackagesPanel(ToolboxProject toolboxProject) {
        super(toolboxProject);
        initUI();

        MouseAdapter localMouseAdapter = new MouseAdapter() {
            /**
             * Opens the clicked package's VPK in the File Viewer, or reveals its package folder in the
             * Project view when the Locate column is clicked. Icon columns respond to a single click and
             * other columns to a double click; nothing happens until the package has been built.
             *
             * @param event the mouse click on the packages table
             */
            @Override
            public void mouseClicked(MouseEvent event) {
                int row = deploymentTable.rowAtPoint(event.getPoint());
                int column = deploymentTable.columnAtPoint(event.getPoint());

                if (row >= 0 && column >= 0) {
                    String columnName = deploymentTable.getColumnName(column);
                    boolean isActionIcon = "VPK".equals(columnName) || "Locate".equals(columnName);

                    if ((isActionIcon && event.getClickCount() == 1) || (!isActionIcon && event.getClickCount() == 2)) {
                        DeploymentItem<File> item = allItems.get(deploymentTable.convertRowIndexToModel(row));
                        File manifestFile = item.getItem();

                        File packageDirectory = manifestFile.getParentFile();
                        File vpkFile = vpkFileFor(manifestFile);

                        if (vpkFile.exists()) {
                            if ("Locate".equals(columnName)) {
                                VirtualFile virtualFile = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(packageDirectory);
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
                                new FileViewerDialog(toolboxProject.getProject(), vpkFile).show();
                            }
                        }
                    }
                }
            }

            /**
             * Shows a hand cursor while the pointer is over a VPK or Locate icon, and the default cursor elsewhere.
             *
             * @param event the mouse movement over the packages table
             */
            @Override
            public void mouseMoved(MouseEvent event) {
                int row = deploymentTable.rowAtPoint(event.getPoint());
                int column = deploymentTable.columnAtPoint(event.getPoint());
                if (row >= 0 && column >= 0) {
                    String columnName = deploymentTable.getColumnName(column);
                    if ("VPK".equals(columnName) || "Locate".equals(columnName)) {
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
     * Gets the column names for the local packages table.
     *
     * @return An array of column names.
     */
    @Override
    protected String[] getColumnNames() {
        return new String[]{"Select", "VPK", "Locate", "Name", "Summary", "Description", "Components", "Java SDK", "Web SDK"};
    }

    /**
     * Configures column widths and cell renderers for the local packages table.
     *
     * @param table The table to configure.
     */
    @Override
    protected void setupColumnWidths(JBTable table) {
        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);

        TableCellRenderer defaultIconRenderer = table.getDefaultRenderer(Icon.class);

        TableCellRenderer clickableIconRenderer = (renderedTable, value, isSelected, hasFocus, row, column) -> {
            Component rendererComponent = defaultIconRenderer.getTableCellRendererComponent(renderedTable, value, isSelected, hasFocus, row, column);
            if (rendererComponent instanceof JComponent) {
                String columnName = table.getColumnName(column);
                if (value != null) {
                    if ("VPK".equals(columnName)) {
                        ((JComponent) rendererComponent).setToolTipText("Open in File Viewer");
                    } else if ("Locate".equals(columnName)) {
                        ((JComponent) rendererComponent).setToolTipText("Locate in Project Tree");
                    }
                } else {
                    ((JComponent) rendererComponent).setToolTipText(null);
                }
            }
            return rendererComponent;
        };

        table.getColumnModel().getColumn(1).setCellRenderer(clickableIconRenderer);
        table.getColumnModel().getColumn(2).setCellRenderer(clickableIconRenderer);
        table.getColumnModel().getColumn(6).setCellRenderer(defaultIconRenderer);
        table.getColumnModel().getColumn(7).setCellRenderer(defaultIconRenderer);
        table.getColumnModel().getColumn(8).setCellRenderer(defaultIconRenderer);

        table.getColumnModel().getColumn(0).setMinWidth(50);
        table.getColumnModel().getColumn(0).setMaxWidth(50);
        table.getColumnModel().getColumn(1).setMinWidth(50);
        table.getColumnModel().getColumn(1).setMaxWidth(50);
        table.getColumnModel().getColumn(2).setMinWidth(50);
        table.getColumnModel().getColumn(2).setMaxWidth(50);
    }

    /**
     * Packs the table columns while maintaining reasonable maximum width limits.
     */
    private void packTableWithLimits() {
        if (deploymentTable != null) {
            TableUtils.autoResizeColumns(deploymentTable);
        }
    }

    /**
     * Creates the action group for the toolbar.
     *
     * @return The created DefaultActionGroup.
     */
    @Override
    protected DefaultActionGroup createActionGroup() {
        DefaultActionGroup actionGroup = new DefaultActionGroup();

        actionGroup.add(new AnAction("Create", "Create new package", AllIcons.General.Add) {
            /**
             * Opens the package designer for a new package, then reloads the package list.
             *
             * @param event the event that triggered the action
             */
            @Override
            public void actionPerformed(@NotNull AnActionEvent event) {
                DesignPackageDialog dialog = new DesignPackageDialog(toolboxProject, null);
                dialog.show();
                loadData();
            }
        });

        actionGroup.add(new AnAction("Edit", "Edit selected package", AllIcons.Actions.Edit) {
            /**
             * Opens the package designer for the selected package, then reloads the package list.
             *
             * @param event the event that triggered the action
             */
            @Override
            public void actionPerformed(@NotNull AnActionEvent event) {
                List<DeploymentItem<File>> selected = getSelectedItems();
                if (selected.size() == 1) {
                    DesignPackageDialog dialog = new DesignPackageDialog(toolboxProject, selected.get(0).getItem());
                    dialog.show();
                    loadData();
                }
            }

            /**
             * Enables the action only when exactly one package manifest is selected.
             *
             * @param event the event whose presentation is updated
             */
            @Override
            public void update(@NotNull AnActionEvent event) {
                List<DeploymentItem<File>> selected = getSelectedItems();
                event.getPresentation().setEnabled(selected.size() == 1 && selected.get(0).getItem().getName().endsWith(".json"));
            }
        });

        actionGroup.add(new AnAction("Make a Copy", "Make a copy of the selected package", AllIcons.Actions.Copy) {
            /**
             * Saves a copy of the selected package manifest under a new {@code -COPY} package folder,
             * numbered {@code -COPY2}, {@code -COPY3} and so on when earlier copies exist, opens the copy
             * in the package designer, then reloads the package list.
             *
             * @param event the event that triggered the action
             */
            @Override
            public void actionPerformed(@NotNull AnActionEvent event) {
                List<DeploymentItem<File>> selected = getSelectedItems();
                if (selected.size() == 1) {
                    File originalFile = selected.get(0).getItem();
                    VpkBuildManifest manifest = VpkBuildManifest.load(originalFile);
                    if (manifest != null) {
                        String copySuffix = findUnusedCopySuffix(manifest.getName());
                        String newName = manifest.getName() != null ? manifest.getName() + copySuffix : copySuffix.substring(1);
                        manifest.setName(newName);

                        File projectDirectory = new File(toolboxProject.getVpkDirectory(), newName);
                        File packagesDirectory = new File(projectDirectory, "packages");
                        packagesDirectory.mkdirs();

                        String newFileName = originalFile.getName().replace(".json", copySuffix + ".json");
                        File newFile = new File(packagesDirectory, newFileName);
                        manifest.save(newFile);

                        DesignPackageDialog dialog = new DesignPackageDialog(toolboxProject, newFile);
                        dialog.show();
                        loadData();
                    }
                }
            }

            /**
             * Enables the action only when exactly one package manifest is selected.
             *
             * @param event the event whose presentation is updated
             */
            @Override
            public void update(@NotNull AnActionEvent event) {
                List<DeploymentItem<File>> selected = getSelectedItems();
                event.getPresentation().setEnabled(selected.size() == 1 && selected.get(0).getItem().getName().endsWith(".json"));
            }
        });

        actionGroup.add(new AnAction("Delete", "Delete selected package", AllIcons.Actions.GC) {
            /**
             * Asks for confirmation, then deletes the project folder of each selected package and
             * refreshes the package list and the project.
             *
             * @param event the event that triggered the action
             */
            @Override
            public void actionPerformed(@NotNull AnActionEvent event) {
                List<DeploymentItem<File>> selected = getSelectedItems();
                if (!selected.isEmpty()) {
                    String packageCount = selected.size() == 1 ? "1 package" : selected.size() + " packages";
                    int confirm = Messages.showOkCancelDialog(LocalPackagesPanel.this,
                            "Delete " + packageCount + " and their folders from the project?",
                            "Delete Packages", "Delete", Messages.getCancelButton(), Messages.getQuestionIcon());
                    if (confirm == Messages.OK) {
                        for (DeploymentItem<File> item : selected) {
                            File jsonFile = item.getItem();
                            File packagesDirectory = jsonFile.getParentFile();
                            File projectDirectory = packagesDirectory.getParentFile();

                            try {
                                FileUtils.deleteDirectory(projectDirectory);
                            } catch (Exception deleteFailure) {
                                logger.error("Could not delete package folder " + projectDirectory, deleteFailure);
                            }
                        }

                        VirtualFile virtualVpkDirectory = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(toolboxProject.getVpkDirectory());
                        if (virtualVpkDirectory != null) {
                            virtualVpkDirectory.refresh(false, true);
                        }

                        loadData();

                        if (toolboxProject != null) {
                            toolboxProject.refresh();
                        }
                    }
                }
            }

            /**
             * Enables the action when at least one package is selected.
             *
             * @param event the event whose presentation is updated
             */
            @Override
            public void update(@NotNull AnActionEvent event) {
                event.getPresentation().setEnabled(!getSelectedItems().isEmpty());
            }
        });

        actionGroup.addSeparator();

        actionGroup.add(new AnAction("Build", "Build selected package", ToolboxIcons.Hammer) {
            /**
             * Queues a build of the selected package's VPK and reloads the package list when it finishes.
             *
             * @param event the event that triggered the action
             */
            @Override
            public void actionPerformed(@NotNull AnActionEvent event) {
                List<DeploymentItem<File>> selected = getSelectedItems();
                if (selected.size() == 1) {
                    ApplicationManager.getApplication().invokeLater(() -> {
                        VirtualFile virtualFile = VfsUtil.findFileByIoFile(selected.get(0).getItem(), true);
                        BuildVpkTask task = new BuildVpkTask(toolboxProject.getProject(), virtualFile, false, () -> loadData());
                        task.queue();
                    });
                }
            }

            /**
             * Enables the action only when exactly one package manifest is selected.
             *
             * @param event the event whose presentation is updated
             */
            @Override
            public void update(@NotNull AnActionEvent event) {
                List<DeploymentItem<File>> selected = getSelectedItems();
                event.getPresentation().setEnabled(selected.size() == 1 && selected.get(0).getItem().getName().endsWith(".json"));
            }
        });

        actionGroup.add(new AnAction("Validate", "Validate selected package", ToolboxIcons.Check) {
            /**
             * Connects to Vault if needed, then queues validation of the selected package's VPK.
             * Tells the user to build first when the VPK does not exist.
             *
             * @param event the event that triggered the action
             */
            @Override
            public void actionPerformed(@NotNull AnActionEvent event) {
                if (!toolboxProject.isConnected()) {
                    if (!toolboxProject.connectWithDialog()) {
                        return;
                    }
                }

                List<DeploymentItem<File>> selected = getSelectedItems();
                if (selected.size() == 1) {
                    ApplicationManager.getApplication().invokeLater(() -> {
                        File vpkFile = vpkFileFor(selected.get(0).getItem());
                        VirtualFile virtualFile = VfsUtil.findFileByIoFile(vpkFile, true);
                        if (virtualFile == null) {
                            showVpkNotFound(vpkFile);
                            return;
                        }

                        ValidateVpkTask task = new ValidateVpkTask(toolboxProject.getProject(), virtualFile);
                        task.queue();
                    });
                }
            }

            /**
             * Enables the action only when exactly one package manifest is selected and its VPK has been built.
             *
             * @param event the event whose presentation is updated
             */
            @Override
            public void update(@NotNull AnActionEvent event) {
                List<DeploymentItem<File>> selected = getSelectedItems();
                if (selected.size() == 1 && selected.get(0).getItem().getName().endsWith(".json")) {
                    event.getPresentation().setEnabled(vpkFileFor(selected.get(0).getItem()).exists());
                } else {
                    event.getPresentation().setEnabled(false);
                }
            }
        });

        actionGroup.add(new AnAction("Deploy", "Deploy selected package", ToolboxIcons.Upload) {
            /**
             * Connects to Vault if needed, then queues deployment of the selected package's VPK.
             * Tells the user to build first when the VPK does not exist.
             *
             * @param event the event that triggered the action
             */
            @Override
            public void actionPerformed(@NotNull AnActionEvent event) {
                if (!toolboxProject.isConnected()) {
                    if (!toolboxProject.connectWithDialog()) {
                        return;
                    }
                }

                List<DeploymentItem<File>> selected = getSelectedItems();
                if (selected.size() == 1) {
                    ApplicationManager.getApplication().invokeLater(() -> {
                        File vpkFile = vpkFileFor(selected.get(0).getItem());
                        VirtualFile virtualFile = VfsUtil.findFileByIoFile(vpkFile, true);
                        if (virtualFile == null) {
                            showVpkNotFound(vpkFile);
                            return;
                        }
                        DeployVpkTask task = new DeployVpkTask(toolboxProject.getProject(), virtualFile);
                        task.queue();
                    });
                }
            }

            /**
             * Enables the action only when exactly one package manifest is selected and its VPK has been built.
             *
             * @param event the event whose presentation is updated
             */
            @Override
            public void update(@NotNull AnActionEvent event) {
                List<DeploymentItem<File>> selected = getSelectedItems();
                if (selected.size() == 1 && selected.get(0).getItem().getName().endsWith(".json")) {
                    event.getPresentation().setEnabled(vpkFileFor(selected.get(0).getItem()).exists());
                } else {
                    event.getPresentation().setEnabled(false);
                }
            }
        });

        actionGroup.add(new AnAction("Build and Deploy", "Build and deploy selected package", ToolboxIcons.DoubleRight) {
            /**
             * Connects to Vault if needed, then queues a build of the selected package that
             * deploys the VPK afterwards and reloads the package list when it finishes.
             *
             * @param event the event that triggered the action
             */
            @Override
            public void actionPerformed(@NotNull AnActionEvent event) {
                if (!toolboxProject.isConnected()) {
                    if (!toolboxProject.connectWithDialog()) {
                        return;
                    }
                }

                List<DeploymentItem<File>> selected = getSelectedItems();
                if (selected.size() == 1) {
                    ApplicationManager.getApplication().invokeLater(() -> {
                        VirtualFile virtualFile = VfsUtil.findFileByIoFile(selected.get(0).getItem(), true);
                        BuildVpkTask task = new BuildVpkTask(toolboxProject.getProject(), virtualFile, true, () -> loadData());
                        task.queue();
                    });
                }
            }

            /**
             * Enables the action only when exactly one package manifest is selected.
             *
             * @param event the event whose presentation is updated
             */
            @Override
            public void update(@NotNull AnActionEvent event) {
                List<DeploymentItem<File>> selected = getSelectedItems();
                event.getPresentation().setEnabled(selected.size() == 1 && selected.get(0).getItem().getName().endsWith(".json"));
            }
        });

        actionGroup.addSeparator();

        actionGroup.add(new AnAction("Refresh", "Refresh list", AllIcons.Actions.Refresh) {
            /**
             * Reloads the package list from the project's VPK directory.
             *
             * @param event the event that triggered the action
             */
            @Override
            public void actionPerformed(@NotNull AnActionEvent event) {
                loadData();
            }
        });

        return actionGroup;
    }

    /**
     * Loads the data to be displayed in the panel.
     */
    @Override
    public void loadData() {
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            List<DeploymentItem<File>> newItems = new ArrayList<>();
            File vpkRoot = toolboxProject.getVpkDirectory();

            if (vpkRoot.exists() && vpkRoot.isDirectory()) {
                File[] projectDirectories = vpkRoot.listFiles(File::isDirectory);
                if (projectDirectories != null) {
                    for (File projectDirectory : projectDirectories) {
                        File packagesDirectory = new File(projectDirectory, "packages");
                        if (packagesDirectory.exists() && packagesDirectory.isDirectory()) {
                            File[] files = packagesDirectory.listFiles((directory, name) -> name.endsWith(".json"));
                            if (files != null) {
                                for (File file : files) {
                                    newItems.add(new DeploymentItem<>(file, false, true));
                                }
                            }
                        }
                    }
                }
            }

            SwingUtilities.invokeLater(() -> {
                allItems.clear();
                tableModel.setRowCount(0);
                allItems.addAll(newItems);
                filterAndUpdateTable();
                packTableWithLimits();
            });
        });
    }

    /**
     * Populates a row in the table model for the given local package item.
     *
     * @param item The item to populate the row with.
     */
    @Override
    protected void populateRow(DeploymentItem<File> item) {
        File file = item.getItem();
        String name = file.getName();
        String summary = "";
        String description = "";
        boolean hasComponents = false;
        boolean hasSdk = false;
        boolean hasWebSdk = false;

        File vpkFile = vpkFileFor(file);
        Icon vpkIcon = vpkFile.exists() ? ToolboxIcons.Vpk : null;
        Icon locateIcon = vpkFile.exists() ? AllIcons.General.Locate : null;

        if (file.getName().endsWith(".json")) {
            VpkBuildManifest manifest = VpkBuildManifest.load(file);
            if (manifest != null) {
                name = manifest.getName() != null && !manifest.getName().isEmpty() ? manifest.getName() : file.getName();
                summary = manifest.getSummary() != null ? manifest.getSummary() : "";
                description = manifest.getDescription() != null ? manifest.getDescription() : "";
                hasComponents = manifest.getComponents() != null && !manifest.getComponents().isEmpty();
                hasSdk = manifest.getJavaSdk() != null;
                hasWebSdk = manifest.getWebSdk() != null;
            }
        }

        tableModel.addRow(new Object[]{
                false,
                vpkIcon,
                locateIcon,
                name,
                summary,
                description,
                hasComponents ? AllIcons.Actions.Checked : null,
                hasSdk ? AllIcons.Actions.Checked : null,
                hasWebSdk ? AllIcons.Actions.Checked : null
        });
    }

    /**
     * Returns the VPK that building a package writes: {@code <package name>.vpk} beside its manifest.
     * The package name comes from the manifest, so a renamed package still finds its VPK; the
     * manifest file name is used when the manifest cannot be read.
     *
     * @param manifestFile the package manifest JSON file
     * @return the expected VPK file, which may not exist yet
     */
    private static File vpkFileFor(File manifestFile) {
        VpkBuildManifest manifest = VpkBuildManifest.load(manifestFile);
        String packageName = manifest != null && manifest.getName() != null && !manifest.getName().isBlank()
                ? manifest.getName()
                : manifestFile.getName().replaceFirst("(?i)\\.json$", "");
        return new File(manifestFile.getParentFile(), packageName + ".vpk");
    }

    /**
     * Tells the user the package's VPK could not be found, so it needs to be built first.
     *
     * @param vpkFile the VPK that was expected
     */
    private void showVpkNotFound(File vpkFile) {
        Messages.showErrorDialog(toolboxProject.getProject(),
                "Could not find " + vpkFile.getName() + ". Build the package first.", "VPK Not Found");
    }

    /**
     * Picks the first copy suffix, {@code -COPY}, {@code -COPY2}, {@code -COPY3} and so on, whose
     * package folder does not exist yet, so making a copy never overwrites an earlier copy.
     *
     * @param packageName the name of the package being copied, or {@code null} when it has none
     * @return the suffix to append to the package name and the manifest file name
     */
    private String findUnusedCopySuffix(String packageName) {
        int copyNumber = 1;
        while (true) {
            String suffix = copyNumber == 1 ? "-COPY" : "-COPY" + copyNumber;
            String candidateName = packageName != null ? packageName + suffix : suffix.substring(1);
            if (!new File(toolboxProject.getVpkDirectory(), candidateName).exists()) {
                return suffix;
            }
            copyNumber++;
        }
    }

    /**
     * The text shown when the table has no packages.
     *
     * @return the empty table text
     */
    @Override
    protected String getEmptyTableText() {
        return "No packages in this project. Click + to create one";
    }
}
