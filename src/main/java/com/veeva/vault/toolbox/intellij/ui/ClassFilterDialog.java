package com.veeva.vault.toolbox.intellij.ui;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.ui.components.JBPanel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.table.JBTable;
import com.veeva.vault.toolbox.intellij.project.ToolboxProject;
import com.veeva.vault.vapil.api.model.response.QueryResponse;
import com.veeva.vault.vapil.api.request.QueryRequest;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableColumn;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;

/**
 * Dialog for selecting Vault custom classes to filter.
 * Fetches available classes from Vault and allows the user to select them via a table.
 */
public class ClassFilterDialog extends DialogWrapper {
    private static final Logger logger = LoggerFactory.getLogger(ClassFilterDialog.class);
    private final ToolboxProject toolboxProject;
    private JBTable table;
    private DefaultTableModel tableModel;

    /**
     * Constructs a ClassFilterDialog.
     *
     * @param toolboxProject The current toolbox project context.
     */
    public ClassFilterDialog(ToolboxProject toolboxProject) {
        super(toolboxProject.getProject(), true);
        this.toolboxProject = toolboxProject;
        init();
        setTitle("Select Class Filters");
        loadClasses();
    }

    /**
     * Creates the center panel of the dialog containing the class selection table.
     *
     * @return The center panel component.
     */
    @Nullable
    @Override
    protected JComponent createCenterPanel() {
        JBPanel<?> panel = new JBPanel<>(new BorderLayout());
        panel.setPreferredSize(new Dimension(800, 400));

        String[] columnNames = {"Select", "Name", "Code Type"};
        tableModel = new DefaultTableModel(columnNames, 0) {
            /**
             * Reports the Select column as Boolean so it renders as a checkbox.
             *
             * @param columnIndex the model column index
             * @return the class used to render the column
             */
            @Override
            public Class<?> getColumnClass(int columnIndex) {
                if (columnIndex == 0) {
                    return Boolean.class;
                }
                return super.getColumnClass(columnIndex);
            }

            /**
             * Allows editing only the Select checkbox column.
             *
             * @param row    the row index
             * @param column the column index
             * @return {@code true} only for the Select column
             */
            @Override
            public boolean isCellEditable(int row, int column) {
                return column == 0;
            }
        };

        table = new JBTable(tableModel);
        table.getEmptyText().setText("Loading classes");
        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        table.setAutoCreateRowSorter(true);

        TableColumn selectColumn = table.getColumnModel().getColumn(0);
        selectColumn.setMaxWidth(50);
        selectColumn.setMinWidth(50);
        selectColumn.setPreferredWidth(50);

        table.getColumnModel().getColumn(1).setPreferredWidth(500);
        table.getColumnModel().getColumn(2).setPreferredWidth(200);

        panel.add(new JBScrollPane(table), BorderLayout.CENTER);
        return panel;
    }

    /**
     * Loads the custom classes from Vault on a pooled thread and fills the table. While they load, the
     * empty table says so; it also says so when loading failed or Vault has no custom classes.
     */
    private void loadClasses() {
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            QueryResponse loadedResponse = null;
            try {
                if (toolboxProject.prepareRequestFromBackground()) {
                    QueryRequest request = toolboxProject.getVaultClient().newRequest(QueryRequest.class);
                    QueryResponse response = request.query("SELECT component_name__v, component_type__v FROM vault_component__v WHERE component_name__v LIKE 'com.veeva.vault.custom%' ORDER BY component_name__v");
                    if (!toolboxProject.handleSessionExpiration(response) && response != null && !response.isFailure()) {
                        loadedResponse = response;
                    }
                }
            } catch (Exception loadFailure) {
                logger.error("Couldn't load custom classes", loadFailure);
            }
            QueryResponse finalResponse = loadedResponse;
            ApplicationManager.getApplication().invokeLater(() -> {
                if (isDisposed()) {
                    return;
                }
                tableModel.setRowCount(0);
                if (finalResponse == null) {
                    table.getEmptyText().setText("Couldn't load classes from Vault");
                    return;
                }
                table.getEmptyText().setText("No custom classes in this Vault");
                if (finalResponse.getData() != null) {
                    for (QueryResponse.QueryResult result : finalResponse.getData()) {
                        tableModel.addRow(new Object[]{
                                false,
                                result.getString("component_name__v"),
                                result.getString("component_type__v")
                        });
                    }
                }
                TableUtils.autoResizeColumns(table);
            }, ModalityState.any());
        });
    }

    /**
     * Returns a list of the class names that were selected by the user.
     *
     * @return A list of selected class names.
     */
    public List<String> getSelectedClasses() {
        List<String> selected = new ArrayList<>();
        for (int i = 0; i < tableModel.getRowCount(); i++) {
            Boolean isSelected = (Boolean) tableModel.getValueAt(i, 0);
            if (Boolean.TRUE.equals(isSelected)) {
                selected.add((String) tableModel.getValueAt(i, 1));
            }
        }
        return selected;
    }
}
