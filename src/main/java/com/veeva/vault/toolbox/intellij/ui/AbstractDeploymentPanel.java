package com.veeva.vault.toolbox.intellij.ui;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.ActionPopupMenu;
import com.intellij.openapi.actionSystem.ActionToolbar;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.ui.components.JBPanel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.table.JBTable;
import com.veeva.vault.toolbox.intellij.project.ToolboxProject;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.JTableHeader;
import javax.swing.table.TableColumn;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Base panel for deployment-related UI components.
 * Provides a table-based interface for displaying and selecting items for deployment.
 *
 * @param <T> The type of item being deployed.
 */
public abstract class AbstractDeploymentPanel<T> extends JBPanel<AbstractDeploymentPanel<T>> {
    protected final ToolboxProject toolboxProject;
    protected JBTable deploymentTable;
    protected DefaultTableModel tableModel;
    protected final List<DeploymentItem<T>> allItems = new ArrayList<>();
    protected DefaultActionGroup actionGroup;

    private boolean allSelected = false;

    /**
     * Constructs an AbstractDeploymentPanel.
     *
     * @param toolboxProject The current toolbox project context.
     */
    public AbstractDeploymentPanel(ToolboxProject toolboxProject) {
        this.toolboxProject = toolboxProject;
        setLayout(new BorderLayout());
    }

    /**
     * Initializes the UI components, including the table and toolbar.
     */
    protected void initUI() {
        tableModel = new DefaultTableModel(getColumnNames(), 0) {
            /** Reports the first column as Boolean for checkboxes and the presence columns as Icon. */
            @Override
            public Class<?> getColumnClass(int columnIndex) {
                if (columnIndex == 0) {
                    return Boolean.class;
                }
                String columnName = getColumnName(columnIndex);
                if ("Vault".equals(columnName) || "Local".equals(columnName) || "Loc".equals(columnName) || "VPK".equals(columnName) || 
                    "Components".equals(columnName) || "SDK".equals(columnName) || "WebSDK".equals(columnName)) {
                    return Icon.class;
                }
                return super.getColumnClass(columnIndex);
            }

            /** Allows editing only the selection checkbox column. */
            @Override
            public boolean isCellEditable(int row, int column) {
                return column == 0;
            }
        };

        deploymentTable = new JBTable(tableModel);
        deploymentTable.getEmptyText().setText(getEmptyTableText());
        deploymentTable.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        deploymentTable.setAutoCreateRowSorter(true);

        final boolean[] isDragging = {false};
        final boolean[] dragSelectState = {false};
        final int[] dragStartRow = {-1};
        final Map<Integer, Boolean> dragOriginalStates = new HashMap<>();
        final Set<Integer> dragModifiedRows = new HashSet<>();

        deploymentTable.addMouseListener(new MouseAdapter() {
            /**
             * Starts a drag-select on a left press over a row, remembering the start row and
             * choosing the opposite of that row's current checkbox state as the state to apply.
             */
            @Override
            public void mousePressed(MouseEvent event) {
                if (SwingUtilities.isRightMouseButton(event)) return;
                int row = deploymentTable.rowAtPoint(event.getPoint());
                if (row >= 0) {
                    int modelRow = deploymentTable.convertRowIndexToModel(row);
                    Boolean current = (Boolean) tableModel.getValueAt(modelRow, 0);
                    dragSelectState[0] = !Boolean.TRUE.equals(current);
                    dragStartRow[0] = row;
                    isDragging[0] = true;
                    dragOriginalStates.clear();
                    dragModifiedRows.clear();
                }
            }

            /** Ends the drag-select and forgets the rows it touched. */
            @Override
            public void mouseReleased(MouseEvent event) {
                isDragging[0] = false;
                dragStartRow[0] = -1;
                dragOriginalStates.clear();
                dragModifiedRows.clear();
            }
        });

        deploymentTable.addMouseListener(new MouseAdapter() {
            /** Opens the context menu when the press is the platform's popup trigger. */
            @Override
            public void mousePressed(MouseEvent event) {
                if (event.isPopupTrigger()) showContextMenu(event);
            }

            /** Opens the context menu when the release is the platform's popup trigger. */
            @Override
            public void mouseReleased(MouseEvent event) {
                if (event.isPopupTrigger()) showContextMenu(event);
            }

            /**
             * Ensures the right-clicked row is checked, then displays the action group as a context menu.
             *
             * @param event The mouse event that triggered the context menu.
             */
            private void showContextMenu(MouseEvent event) {
                int row = deploymentTable.rowAtPoint(event.getPoint());
                if (row < 0) return;
                int modelRow = deploymentTable.convertRowIndexToModel(row);
                if (!Boolean.TRUE.equals((Boolean) tableModel.getValueAt(modelRow, 0))) {
                    tableModel.setValueAt(true, modelRow, 0);
                }
                ActionPopupMenu popupMenu = ActionManager.getInstance()
                        .createActionPopupMenu("DeploymentContext", actionGroup);
                popupMenu.setTargetComponent(AbstractDeploymentPanel.this);
                popupMenu.getComponent().show(deploymentTable, event.getX(), event.getY());
            }
        });

        deploymentTable.addMouseMotionListener(new MouseAdapter() {
            /**
             * Applies the drag-select state to every row between the start row and the row under
             * the pointer, and restores the original state of rows that fall out of that range.
             */
            @Override
            public void mouseDragged(MouseEvent event) {
                if (!isDragging[0] || dragStartRow[0] < 0) return;
                int currentRow = deploymentTable.rowAtPoint(event.getPoint());
                if (currentRow < 0) {
                    currentRow = event.getY() < 0 ? 0 : deploymentTable.getRowCount() - 1;
                }
                if (currentRow < 0) return;

                int rangeMin = Math.min(dragStartRow[0], currentRow);
                int rangeMax = Math.max(dragStartRow[0], currentRow);

                Set<Integer> toRestore = new HashSet<>(dragModifiedRows);
                for (int viewRow = rangeMin; viewRow <= rangeMax; viewRow++) toRestore.remove(viewRow);
                for (int viewRow : toRestore) {
                    tableModel.setValueAt(dragOriginalStates.get(viewRow), deploymentTable.convertRowIndexToModel(viewRow), 0);
                    dragModifiedRows.remove(viewRow);
                    dragOriginalStates.remove(viewRow);
                }

                for (int viewRow = rangeMin; viewRow <= rangeMax; viewRow++) {
                    int modelRow = deploymentTable.convertRowIndexToModel(viewRow);
                    if (!dragModifiedRows.contains(viewRow)) {
                        dragOriginalStates.put(viewRow, (Boolean) tableModel.getValueAt(modelRow, 0));
                        dragModifiedRows.add(viewRow);
                    }
                    tableModel.setValueAt(dragSelectState[0], modelRow, 0);
                }
            }
        });

        for (int i = 0; i < deploymentTable.getColumnCount(); i++) {
            TableColumn column = deploymentTable.getColumnModel().getColumn(i);
            String name = tableModel.getColumnName(i);
            if ("Select".equals(name) || "Vault".equals(name) || "Local".equals(name) || "Loc".equals(name) || "VPK".equals(name)) {
                column.setMaxWidth(50);
                column.setMinWidth(50);
                column.setPreferredWidth(50);
            }
        }

        setupColumnWidths(deploymentTable);

        JTableHeader header = deploymentTable.getTableHeader();
        header.addMouseListener(new MouseAdapter() {
            /** Toggles every row's checkbox on or off when the Select column header is clicked. */
            @Override
            public void mouseClicked(MouseEvent event) {
                int columnIndex = header.columnAtPoint(event.getPoint());
                if (columnIndex == 0) {
                    allSelected = !allSelected;
                    for (int i = 0; i < tableModel.getRowCount(); i++) {
                        tableModel.setValueAt(allSelected, i, 0);
                    }
                }
            }
        });

        JBScrollPane scrollPane = new JBScrollPane(deploymentTable);
        scrollPane.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);

        actionGroup = createActionGroup();
        ActionToolbar actionToolbar = ActionManager.getInstance().createActionToolbar("DeploymentToolbar", actionGroup, true);
        actionToolbar.setTargetComponent(this);

        add(actionToolbar.getComponent(), BorderLayout.NORTH);
        add(scrollPane, BorderLayout.CENTER);
    }

    /**
     * Returns the column names for the deployment table.
     *
     * @return An array of column names.
     */
    protected abstract String[] getColumnNames();

    /**
     * The text shown in the table when it has no rows.
     *
     * @return the empty table text
     */
    protected String getEmptyTableText() {
        return "No packages";
    }

    /**
     * Configures the column widths for the given table.
     *
     * @param table The table to configure.
     */
    protected abstract void setupColumnWidths(JBTable table);

    /**
     * Creates the action group for the toolbar.
     *
     * @return The created DefaultActionGroup.
     */
    protected abstract DefaultActionGroup createActionGroup();

    /**
     * Loads the data to be displayed in the panel.
     */
    public abstract void loadData();

    /**
     * Populates a row in the table model for the given item.
     *
     * @param item The item to populate the row with.
     */
    protected abstract void populateRow(DeploymentItem<T> item);

    /**
     * Filters and updates the table with the current items.
     */
    protected void filterAndUpdateTable() {
        tableModel.setRowCount(0);
        for (DeploymentItem<T> item : allItems) {
            populateRow(item);
        }
        TableUtils.autoResizeColumns(deploymentTable);
    }

    /**
     * Returns a list of items that are currently selected in the table.
     *
     * @return A list of selected DeploymentItems.
     */
    protected List<DeploymentItem<T>> getSelectedItems() {
        List<DeploymentItem<T>> selected = new ArrayList<>();
        for (int i = 0; i < tableModel.getRowCount(); i++) {
            Boolean isSelected = (Boolean) tableModel.getValueAt(i, 0);
            if (Boolean.TRUE.equals(isSelected) && i < allItems.size()) {
                selected.add(allItems.get(i));
            }
        }
        return selected;
    }

    /**
     * Returns the icon representing the item's presence in Vault.
     *
     * @param item The item to check.
     * @return An Icon if the item is in Vault, null otherwise.
     */
    protected Icon getVaultIcon(DeploymentItem<T> item) {
        return item.isInVault() ? AllIcons.Actions.Checked : null;
    }

    /**
     * Returns the icon representing the item's presence locally.
     *
     * @param item The item to check.
     * @return An Icon if the item is local, null otherwise.
     */
    protected Icon getLocalIcon(DeploymentItem<T> item) {
        return item.isLocal() ? AllIcons.FileTypes.Any_type : null;
    }
}
