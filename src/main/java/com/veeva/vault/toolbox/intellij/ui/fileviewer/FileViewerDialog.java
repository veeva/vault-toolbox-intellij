package com.veeva.vault.toolbox.intellij.ui.fileviewer;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.ActionToolbar;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.ui.JBSplitter;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBList;
import com.intellij.ui.components.JBPanel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.util.ui.JBUI;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import com.intellij.openapi.Disposable;

import javax.swing.*;
import java.awt.*;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A dialog for viewing files or directories. 
 * Supports hierarchical navigation of directories and specialized viewers for different file types.
 */
public class FileViewerDialog extends DialogWrapper {
    private final File target;
    private final Project project;

    /**
     * Initializes the file viewer dialog.
     *
     * @param project The current IntelliJ project.
     * @param target  The file or directory to view.
     */
    public FileViewerDialog(@Nullable Project project, File target) {
        super(project, true);
        this.project = project;
        this.target = target;
        init();
        setTitle("File Viewer: " + target.getName());
    }

    /**
     * Builds the dialog body. A directory shows a collapsible file list beside a viewer for the
     * selected file, with viewers cached per file name; a single file shows its viewer directly;
     * anything else shows an error label.
     *
     * @return the main panel of the dialog
     */
    @Override
    protected @Nullable JComponent createCenterPanel() {
        JBPanel<?> mainPanel = new JBPanel<>(new BorderLayout());
        mainPanel.setPreferredSize(new Dimension(900, 600));

        if (target.isDirectory()) {
            File[] files = target.listFiles();
            if (files != null) {
                Arrays.sort(files, (first, second) -> first.getName().compareToIgnoreCase(second.getName()));

                List<String> fileNames = new ArrayList<>();
                for (File file : files) {
                    if (file.isFile()) {
                        fileNames.add(file.getName());
                    }
                }

                JBList<String> fileList = new JBList<>(fileNames);
                fileList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);

                fileList.setCellRenderer(new DefaultListCellRenderer() {
                    /** Renders a file name with extra padding around the label. */
                    @Override
                    public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                        JLabel label = (JLabel) super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                        label.setBorder(JBUI.Borders.empty(4, 8));
                        return label;
                    }
                });

                JBScrollPane listScrollPane = new JBScrollPane(fileList);
                listScrollPane.setMinimumSize(new Dimension(150, 0));

                JBPanel<?> contentPanel = new JBPanel<>(new BorderLayout());
                contentPanel.add(new JBLabel("Select a file to view", SwingConstants.CENTER), BorderLayout.CENTER);

                JBSplitter splitter = new JBSplitter(false, 0.3f);

                DefaultActionGroup actionGroup = new DefaultActionGroup();
                actionGroup.add(new AnAction("Collapse File List", "Show/Hide the file list", AllIcons.General.ArrowLeft) {
                    /** Hides the file list when it is shown, and shows it again when it is hidden. */
                    @Override
                    public void actionPerformed(@NotNull AnActionEvent event) {
                        if (splitter.getFirstComponent() != null) {
                            splitter.setFirstComponent(null);
                        } else {
                            splitter.setFirstComponent(listScrollPane);
                        }
                    }

                    /** Switches the arrow icon and text between collapse and expand to match the file list's visibility. */
                    @Override
                    public void update(@NotNull AnActionEvent event) {
                        boolean isVisible = splitter.getFirstComponent() != null;
                        event.getPresentation().setIcon(isVisible ? AllIcons.General.ArrowLeft : AllIcons.General.ArrowRight);
                        event.getPresentation().setText(isVisible ? "Collapse File List" : "Expand File List");
                    }
                });

                ActionToolbar toolbar = ActionManager.getInstance().createActionToolbar("FileViewerToolbar", actionGroup, true);

                JBPanel<?> rightHeader = new JBPanel<>(new BorderLayout());
                rightHeader.add(toolbar.getComponent(), BorderLayout.WEST);
                rightHeader.setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, com.intellij.ui.JBColor.border()));

                JBPanel<?> rightPanel = new JBPanel<>(new BorderLayout());
                rightPanel.add(rightHeader, BorderLayout.NORTH);
                rightPanel.add(contentPanel, BorderLayout.CENTER);
                toolbar.setTargetComponent(rightPanel);

                splitter.setFirstComponent(listScrollPane);
                splitter.setSecondComponent(rightPanel);

                Map<String, JComponent> viewerCache = new HashMap<>();

                fileList.addListSelectionListener(event -> {
                    if (!event.getValueIsAdjusting()) {
                        String selectedName = fileList.getSelectedValue();
                        if (selectedName != null) {
                            JComponent viewer = viewerCache.computeIfAbsent(selectedName, cacheKey -> {
                                File selectedFile = new File(target, selectedName);
                                return createViewerComponent(project, selectedFile, getDisposable(), true);
                            });

                            contentPanel.removeAll();
                            contentPanel.add(viewer, BorderLayout.CENTER);
                            contentPanel.revalidate();
                            contentPanel.repaint();
                        }
                    }
                });

                if (!fileNames.isEmpty()) {
                    fileList.setSelectedIndex(0);
                }

                mainPanel.add(splitter, BorderLayout.CENTER);
            } else {
                mainPanel.add(new JBLabel("Directory is empty or not readable", SwingConstants.CENTER), BorderLayout.CENTER);
            }
        } else if (target.isFile()) {
            mainPanel.add(createViewerComponent(project, target, getDisposable(), false), BorderLayout.CENTER);
        } else {
            mainPanel.add(new JBLabel("Target does not exist or is not readable: " + target.getAbsolutePath()), BorderLayout.NORTH);
        }

        return mainPanel;
    }

    /**
     * Factory method for creating specialized viewer components based on file extensions.
     *
     * @param project          The current IntelliJ project.
     * @param file             The file to view.
     * @param parentDisposable Disposable parent for resource cleanup.
     * @param isNested         True if the component is being created inside an existing list-based viewer.
     * @return A JComponent capable of rendering the file content.
     */
    public static JComponent createViewerComponent(Project project, File file, Disposable parentDisposable, boolean isNested) {
        String name = file.getName().toLowerCase();

        if (name.endsWith(".zip") || name.endsWith(".vpk")) {
            if (isNested) {
                JBPanel<?> panel = new JBPanel<>(new GridBagLayout());
                JBPanel<?> inner = new JBPanel<>(new BorderLayout(0, 10));

                inner.add(new JBLabel("Archive File: " + file.getName(), AllIcons.FileTypes.Archive, SwingConstants.CENTER), BorderLayout.NORTH);

                JButton openButton = new JButton("Open Archive in New Window");
                openButton.addActionListener(event -> {
                    new FileViewerDialog(project, file).show();
                });

                inner.add(openButton, BorderLayout.CENTER);
                panel.add(inner);
                return panel;
            } else {
                return new ArchiveViewerPanel(project, file, parentDisposable);
            }
        } else if (name.endsWith(".csv")) {
            return new CsvDataViewerPanel(file);
        } else {
            return new TextDataViewerPanel(project, file, parentDisposable);
        }
    }

    /**
     * Shows only the OK button, which closes the dialog.
     *
     * @return the dialog actions
     */
    @NotNull
    @Override
    protected Action[] createActions() {
        return new Action[]{getOKAction()};
    }
}
