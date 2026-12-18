package com.veeva.vault.toolbox.intellij.ui;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.intellij.ide.BrowserUtil;
import com.intellij.ui.DocumentAdapter;
import com.intellij.ui.SearchTextField;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.table.JBTable;
import com.intellij.util.ui.JBUI;
import com.veeva.vault.toolbox.intellij.language.vql.VqlText;
import com.veeva.vault.toolbox.intellij.tasks.ExportVqlCsvTask;
import com.veeva.vault.vapil.api.model.VaultModel;
import com.veeva.vault.vapil.api.model.metadata.VaultObjectField;
import com.veeva.vault.vapil.api.model.response.QueryResponse;
import org.jetbrains.annotations.NotNull;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableRowSorter;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Results grid for the VQL Console. Wraps a sortable {@link JBTable} and adds the
 * interactions a query console needs: a live quick-filter over loaded rows, copy
 * (selected rows or a single cell) to the clipboard, a double-click cell detail viewer
 * (useful for long or flattened multi-value cells), and "Open in Vault" for id cells.
 * Subquery columns, such as {@code approved_countries__cr} from
 * {@code (SELECT id FROM approved_countries__cr)}, show their related records as JSON and open
 * as a table on double-click or with "View Related Records".
 */
public class VqlResultsTable extends JPanel {

    /** Widest a subquery column grows to when sized to its content, before scaling. */
    private static final int MAX_SUBQUERY_COLUMN_WIDTH = 420;

    private final DefaultTableModel model = new DefaultTableModel() {
        /**
         * Allows editing only fields of a queried Vault object. The {@code id} column,
         * relationship lookups such as {@code country__cr.name__v}, and subquery columns are
         * read-only, because Save Changes updates fields on the queried object and these are
         * not its fields. So are fields the query describe marks as not editable,
         * multi-value, or Long Text / Rich Text, whose values VQL returns cut short or
         * flattened, so saving them could lose data.
         *
         * @param row    the model row
         * @param column the model column
         * @return {@code true} when the cell can be edited and saved to Vault
         */
        @Override
        public boolean isCellEditable(int row, int column) {
            if (!canEditInVault()) return false;
            String columnName = columns.get(column);
            return !"id".equalsIgnoreCase(columnName) && !columnName.contains(".") && !isSubqueryColumn(column)
                    && !isReadOnlyField(describedFields.get(columnName));
        }
    };
    
    private final java.util.Map<Integer, java.util.Map<String, String>> pendingEdits = new java.util.HashMap<>();
    private java.util.function.Consumer<Boolean> onDirtyStateChanged = null;

    /**
     * Checks if editing in Vault is permitted.
     *
     * @return true if permitted, false otherwise
     */
    private boolean canEditInVault() {
        return VqlText.isVaultObject(objectName) && columns.contains("id");
    }

    /**
     * Tells whether the query describe rules out editing a field: Vault says it is not
     * editable, it holds several values, or it is Long Text or Rich Text, which VQL returns
     * cut to 250 characters.
     *
     * @param field the field's description from the query describe, or {@code null} when not described
     * @return {@code true} when the field must stay read-only
     */
    static boolean isReadOnlyField(VaultObjectField field) {
        if (field == null) {
            return false;
        }
        String type = field.getType() == null ? "" : field.getType();
        return Boolean.FALSE.equals(field.getEditable()) || Boolean.TRUE.equals(field.getMultiValue())
                || "LongText".equalsIgnoreCase(type) || "RichText".equalsIgnoreCase(type);
    }

    /**
     * Checks if there are any pending edits.
     *
     * @return true if there are pending edits, false otherwise
     */
    public boolean hasPendingEdits() {
        return !pendingEdits.isEmpty();
    }

    /**
     * Retrieves the map of pending edits.
     *
     * @return the map of pending edits
     */
    public java.util.Map<Integer, java.util.Map<String, String>> getPendingEdits() {
        return pendingEdits;
    }

    /**
     * Stops the current cell editing, if any.
     */
    public void stopCellEditing() {
        if (table.isEditing() && table.getCellEditor() != null) {
            table.getCellEditor().stopCellEditing();
        }
    }

    /**
     * Commits pending edits by applying them to the original rows, effectively making the
     * edited values the new baseline.
     */
    public void commitPendingEdits() {
        for (java.util.Map.Entry<Integer, java.util.Map<String, String>> rowEdit : pendingEdits.entrySet()) {
            int modelRow = rowEdit.getKey();
            if (modelRow >= 0 && modelRow < originalRows.size()) {
                for (java.util.Map.Entry<String, String> columnEdit : rowEdit.getValue().entrySet()) {
                    int columnIndex = columns.indexOf(columnEdit.getKey());
                    if (columnIndex >= 0) {
                        originalRows.get(modelRow)[columnIndex] = columnEdit.getValue();
                    }
                }
            }
        }
        clearPendingEdits();
    }

    /**
     * Clears all pending edits and refreshes the table.
     */
    public void clearPendingEdits() {
        pendingEdits.clear();
        if (onDirtyStateChanged != null) {
            onDirtyStateChanged.accept(false);
        }
        table.repaint();
    }

    /**
     * Sets the listener for dirty state changes.
     *
     * @param listener the listener to set
     */
    public void setOnDirtyStateChanged(java.util.function.Consumer<Boolean> listener) {
        this.onDirtyStateChanged = listener;
    }

    private final JBTable table = new JBTable(model);
    private final TableRowSorter<DefaultTableModel> sorter = new TableRowSorter<>(model);
    private final SearchTextField filterField = new SearchTextField();
    private final JBLabel countLabel = new JBLabel();

    private static final ObjectMapper JSON = new ObjectMapper();

    private List<String> columns = new ArrayList<>();
    /** The returned fields described by Vault, by name; empty when the response had no describe. */
    private java.util.Map<String, VaultObjectField> describedFields = new java.util.HashMap<>();
    /** The 1-based number of the first row on this page. */
    private int firstRowNumber = 1;
    /** The total number of rows the query matched, or {@code null} when Vault did not say. */
    private Integer totalRows;
    private List<? extends VaultModel> rawRows = new ArrayList<>();
    private List<String[]> originalRows = new ArrayList<>();
    private String objectName;
    private String baseUrl;
    private String timing = "";
    /** Fetches a page of results by URL, for loading more related records; may be {@code null}. */
    private java.util.function.Function<String, QueryResponse> pageLoader;

    /**
     * Constructs a new VqlResultsTable.
     */
    public VqlResultsTable() {
        super(new BorderLayout());

        table.setRowSorter(sorter);
        table.getEmptyText().setText("No results to show");
        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        table.setCellSelectionEnabled(true);
        

        javax.swing.table.JTableHeader header = table.getTableHeader();
        if (header != null) {
            header.setFont(header.getFont().deriveFont(java.awt.Font.BOLD));
            header.addMouseMotionListener(new java.awt.event.MouseMotionAdapter() {
                /**
                 * Shows the hovered column's label and type from the query describe.
                 *
                 * @param event the mouse event
                 */
                @Override
                public void mouseMoved(MouseEvent event) {
                    int viewColumn = header.columnAtPoint(event.getPoint());
                    int modelColumn = viewColumn < 0 ? -1 : table.convertColumnIndexToModel(viewColumn);
                    header.setToolTipText(modelColumn < 0 || modelColumn >= columns.size()
                            ? null : headerTooltip(columns.get(modelColumn), describedFields.get(columns.get(modelColumn))));
                }
            });
        }

        filterField.addDocumentListener(new DocumentAdapter() {
            /** Reapplies the quick filter whenever the filter text changes. */
            @Override
            protected void textChanged(@NotNull DocumentEvent event) {
                applyFilter();
            }
        });

        JPanel top = new JPanel(new BorderLayout());
        top.setBorder(JBUI.Borders.empty(2, 6));
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        left.add(new JBLabel("Filter:"));
        left.add(filterField);
        top.add(left, BorderLayout.WEST);
        top.add(countLabel, BorderLayout.EAST);

        add(top, BorderLayout.NORTH);
        add(new JBScrollPane(table), BorderLayout.CENTER);

        model.addTableModelListener(event -> {
            if (event.getType() == javax.swing.event.TableModelEvent.UPDATE) {
                int row = event.getFirstRow();
                int column = event.getColumn();
                if (row >= 0 && column >= 0 && row < originalRows.size()) {
                    String columnName = columns.get(column);
                    Object value = model.getValueAt(row, column);
                    String editedText = value != null ? value.toString() : "";
                    
                    String originalText = originalRows.get(row)[column];
                    if (originalText == null) originalText = "";
                    
                    if (editedText.equals(originalText)) {
                        if (pendingEdits.containsKey(row)) {
                            pendingEdits.get(row).remove(columnName);
                            if (pendingEdits.get(row).isEmpty()) {
                                pendingEdits.remove(row);
                            }
                        }
                    } else {
                        pendingEdits.computeIfAbsent(row, rowKey -> new java.util.HashMap<>()).put(columnName, editedText);
                    }
                    
                    if (onDirtyStateChanged != null) {
                        onDirtyStateChanged.accept(!pendingEdits.isEmpty());
                    }
                }
            }
        });

        table.setDefaultRenderer(Object.class, new javax.swing.table.DefaultTableCellRenderer() {
            /**
             * Highlights unselected cells with pending, unsaved edits in the modified-item colors
             * and restores the table's colors on the other unselected cells.
             */
            @Override
            public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
                Component component = super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
                int modelRow = table.convertRowIndexToModel(row);
                int modelColumn = table.convertColumnIndexToModel(column);
                if (pendingEdits.containsKey(modelRow) && pendingEdits.get(modelRow).containsKey(columns.get(modelColumn))) {
                    if (!isSelected) {
                        component.setBackground(com.intellij.ui.JBColor.namedColor("Table.modifiedItemBackground", new com.intellij.ui.JBColor(new Color(255, 250, 205), new Color(80, 70, 40))));
                        component.setForeground(com.intellij.ui.JBColor.namedColor("Table.modifiedItemForeground", com.intellij.ui.JBColor.foreground()));
                    }
                } else if (!isSelected) {
                    component.setBackground(table.getBackground());
                    component.setForeground(table.getForeground());
                }
                return component;
            }
        });

        installInteractions();
    }

    /**
     * Replaces the displayed data.
     *
     * @param columns        ordered column names
     * @param rows           row values flattened to strings (one array per row, same order as {@code rawRows})
     * @param rawRows        the original result rows, used by the cell viewer to show structured values
     * @param objectName     the query target, for "Open in Vault" and editing (may be null)
     * @param baseUrl        the Vault base URL (e.g. {@code https://dns}), for "Open in Vault" (may be null)
     * @param fields         the returned fields from the query describe, for header tooltips and
     *                       read-only rules (may be null)
     * @param firstRowNumber the 1-based number of the first row on this page
     * @param totalRows      the total number of matching rows, or {@code null} when unknown
     */
    public void setData(List<String> columns, List<String[]> rows, List<? extends VaultModel> rawRows,
                        String objectName, String baseUrl, List<VaultObjectField> fields,
                        int firstRowNumber, Integer totalRows) {
        this.describedFields = new java.util.HashMap<>();
        if (fields != null) {
            for (VaultObjectField field : fields) {
                if (field.getName() != null) {
                    describedFields.put(field.getName(), field);
                }
            }
        }
        this.firstRowNumber = firstRowNumber;
        this.totalRows = totalRows;
        this.columns = columns;
        this.rawRows = rawRows;
        this.originalRows = new ArrayList<>(rows);
        this.objectName = objectName;
        this.baseUrl = baseUrl;

        clearPendingEdits();
        
        model.setColumnIdentifiers(columns.toArray());
        model.setRowCount(0);
        for (String[] row : rows) {
            model.addRow(row);
        }
        filterField.setText("");
        TableUtils.autoResizeColumns(table);
        capSubqueryColumnWidths();
        applyFilter();
    }

    /**
     * Sets how the related records viewer fetches further pages of a subquery.
     *
     * @param pageLoader fetches a page of results by URL, or {@code null} to offer no Load All
     */
    public void setPageLoader(java.util.function.Function<String, QueryResponse> pageLoader) {
        this.pageLoader = pageLoader;
    }

    /**
     * Builds the tooltip of a column header: the field label and type when Vault described
     * the field, otherwise the column name.
     *
     * @param column the column name
     * @param field  the field's description, or {@code null}
     * @return the tooltip text
     */
    static String headerTooltip(String column, VaultObjectField field) {
        if (field == null) {
            return column;
        }
        StringBuilder tooltip = new StringBuilder();
        tooltip.append(field.getLabel() != null && !field.getLabel().isEmpty() ? field.getLabel() : column);
        if (field.getType() != null && !field.getType().isEmpty()) {
            tooltip.append(" (").append(field.getType()).append(')');
        }
        if (isReadOnlyField(field)) {
            tooltip.append(", read-only");
        }
        return tooltip.toString();
    }

    /**
     * Tells whether a column holds subquery results, judged by the first row with a value in it.
     *
     * @param column the model column
     * @return {@code true} when the column's values are subquery results
     */
    private boolean isSubqueryColumn(int column) {
        if (column < 0 || column >= columns.size()) {
            return false;
        }
        String columnName = columns.get(column);
        for (VaultModel row : rawRows) {
            Object value = row.get(columnName);
            if (value != null) {
                return ExportVqlCsvTask.isSubqueryResult(value);
            }
        }
        return false;
    }

    /**
     * Keeps subquery columns from growing as wide as their JSON text, which would push the
     * other columns out of view. The full value stays available in the related records
     * viewer and through Copy Cell.
     */
    private void capSubqueryColumnWidths() {
        int maxWidth = JBUI.scale(MAX_SUBQUERY_COLUMN_WIDTH);
        for (int column = 0; column < columns.size(); column++) {
            if (!isSubqueryColumn(column)) {
                continue;
            }
            javax.swing.table.TableColumn tableColumn = table.getColumnModel().getColumn(table.convertColumnIndexToView(column));
            if (tableColumn.getPreferredWidth() > maxWidth) {
                tableColumn.setPreferredWidth(maxWidth);
            }
        }
    }

    /**
     * Applies the current filter text to the table rows.
     */
    private void applyFilter() {
        String text = filterField.getText().trim();
        sorter.setRowFilter(text.isEmpty() ? null : RowFilter.regexFilter("(?i)" + Pattern.quote(text)));
        updateCount();
    }

    /** Sets the elapsed query time shown beside the row count, or clears it when negative.
     *
     * @param millis the query time in milliseconds
     */
    public void setQueryTime(long millis) {
        timing = millis >= 0 ? String.format("  ·  %.2fs", millis / 1000.0) : "";
        updateCount();
    }

    /**
     * Updates the row count label to reflect the current table state.
     */
    private void updateCount() {
        int shown = table.getRowCount();
        int loaded = model.getRowCount();
        String count = shown == loaded ? rangeText(firstRowNumber, loaded, totalRows) : shown + " / " + loaded + " shown";
        countLabel.setText(count + timing);
    }

    /**
     * Describes which rows a page holds, such as {@code 1001–2000 of 5,432}, or just the row
     * count when the page holds every matching row or Vault did not report a total.
     *
     * @param firstRowNumber the 1-based number of the first row on the page
     * @param pageRows       the number of rows on the page
     * @param totalRows      the total number of matching rows, or {@code null} when unknown
     * @return the text for the count label
     */
    static String rangeText(int firstRowNumber, int pageRows, Integer totalRows) {
        if (totalRows == null || (firstRowNumber == 1 && pageRows >= totalRows)) {
            return String.format("%,d %s", pageRows, pageRows == 1 ? "row" : "rows");
        }
        int lastRowNumber = firstRowNumber + pageRows - 1;
        return String.format("%,d–%,d of %,d", firstRowNumber, lastRowNumber, totalRows);
    }

    /**
     * Installs mouse and keyboard interactions for the table.
     */
    private void installInteractions() {

        table.getActionMap().put("copy", new AbstractAction() {
            /** Copies the selected rows, or every visible row when none is selected, as tab-separated text. */
            @Override
            public void actionPerformed(ActionEvent event) {
                copySelectedRows();
            }
        });

        table.addMouseListener(new MouseAdapter() {
            /**
             * Opens the related records viewer when a subquery cell is double-clicked.
             *
             * @param event the mouse event
             */
            @Override
            public void mouseClicked(MouseEvent event) {
                if (event.getClickCount() != 2 || !SwingUtilities.isLeftMouseButton(event)) {
                    return;
                }
                int row = table.rowAtPoint(event.getPoint());
                int column = table.columnAtPoint(event.getPoint());
                if (row >= 0 && column >= 0 && isSubqueryColumn(table.convertColumnIndexToModel(column))) {
                    showRelatedRecords(row, column);
                }
            }

            /** Shows the context menu when the press is the platform's popup trigger. */
            @Override
            public void mousePressed(MouseEvent event) {
                maybeShowPopup(event);
            }

            /** Shows the context menu when the release is the platform's popup trigger. */
            @Override
            public void mouseReleased(MouseEvent event) {
                maybeShowPopup(event);
            }
        });
    }

    /**
     * Shows a popup menu if the given mouse event is a trigger.
     *
     * @param mouseEvent the mouse event
     */
    private void maybeShowPopup(MouseEvent mouseEvent) {
        if (!mouseEvent.isPopupTrigger()) {
            return;
        }
        int row = table.rowAtPoint(mouseEvent.getPoint());
        int column = table.columnAtPoint(mouseEvent.getPoint());
        if (row < 0) {
            return;
        }
        if (!table.isRowSelected(row)) {
            table.setRowSelectionInterval(row, row);
            if (column >= 0) {
                table.setColumnSelectionInterval(column, column);
            }
        }

        JPopupMenu menu = new JPopupMenu();
        if (column >= 0) {
            menu.add(new AbstractAction("Copy Cell") {
                /** Copies the clicked cell's value to the clipboard. */
                @Override
                public void actionPerformed(ActionEvent actionEvent) {
                    copyCell(row, column);
                }
            });
            if (isSubqueryColumn(table.convertColumnIndexToModel(column))) {
                menu.add(new AbstractAction("View Related Records") {
                    /**
                     * Opens the related records viewer for the clicked subquery cell.
                     *
                     * @param actionEvent the action event
                     */
                    @Override
                    public void actionPerformed(ActionEvent actionEvent) {
                        showRelatedRecords(row, column);
                    }
                });
            }
        }
        if (canOpenInVault()) {
            if (menu.getComponentCount() > 0) {
                menu.addSeparator();
            }
            menu.add(new AbstractAction("Open in Vault") {
                /** Opens the clicked row's record in Vault in the browser. */
                @Override
                public void actionPerformed(ActionEvent actionEvent) {
                    openInVault(row);
                }
            });
        }
        if (menu.getComponentCount() > 0) {
            menu.show(table, mouseEvent.getX(), mouseEvent.getY());
        }
    }

    /**
     * Shows the related records of a subquery cell in a read-only table. The nested result
     * is read through VAPIL's {@link QueryResponse.QueryResult#getSubQuery(String)}.
     *
     * @param viewRow the row index in the view
     * @param viewColumn the column index in the view
     */
    private void showRelatedRecords(int viewRow, int viewColumn) {
        int modelRow = table.convertRowIndexToModel(viewRow);
        String relationship = columns.get(table.convertColumnIndexToModel(viewColumn));
        if (modelRow < 0 || modelRow >= rawRows.size()
                || !(rawRows.get(modelRow) instanceof QueryResponse.QueryResult row)) {
            return;
        }
        QueryResponse related = row.getSubQuery(relationship);
        if (related == null) {
            return;
        }
        Object id = row.get("id");
        String title = relationship + (id != null ? " for " + id : "");
        new RelatedRecordsDialog(this, title, related, pageLoader).show();
    }

    /**
     * Copies the selected rows to the clipboard.
     */
    private void copySelectedRows() {
        int[] viewRows = table.getSelectedRows();
        if (viewRows.length == 0) {
            viewRows = new int[table.getRowCount()];
            for (int i = 0; i < viewRows.length; i++) {
                viewRows[i] = i;
            }
        }
        StringBuilder clipboardText = new StringBuilder();
        clipboardText.append(String.join("\t", columns)).append('\n');
        for (int viewRow : viewRows) {
            int modelRow = table.convertRowIndexToModel(viewRow);
            for (int column = 0; column < columns.size(); column++) {
                if (column > 0) {
                    clipboardText.append('\t');
                }
                Object value = model.getValueAt(modelRow, column);
                clipboardText.append(value == null ? "" : value.toString());
            }
            clipboardText.append('\n');
        }
        copyToClipboard(clipboardText.toString());
    }

    /**
     * Copies the value of a specific cell to the clipboard.
     *
     * @param viewRow the row index in the view
     * @param viewColumn the column index in the view
     */
    private void copyCell(int viewRow, int viewColumn) {
        Object value = model.getValueAt(table.convertRowIndexToModel(viewRow), table.convertColumnIndexToModel(viewColumn));
        copyToClipboard(value == null ? "" : value.toString());
    }

    /**
     * Copies the given text to the system clipboard.
     *
     * @param text the text to copy
     */
    private static void copyToClipboard(String text) {
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null);
    }

    /**
     * Checks if the query context supports opening records in Vault.
     *
     * @return true if supported, false otherwise
     */
    private boolean canOpenInVault() {
        return baseUrl != null && !baseUrl.isEmpty()
                && (VqlText.isVaultObject(objectName) || VqlText.isDocumentTarget(objectName))
                && columns.contains("id");
    }

    /**
     * Opens the record corresponding to the specified row in Vault.
     *
     * @param viewRow the row index in the view
     */
    private void openInVault(int viewRow) {
        if (!canOpenInVault()) {
            return;
        }
        int modelRow = table.convertRowIndexToModel(viewRow);
        String path = recordPath(objectName, cellText(modelRow, "id"),
                cellText(modelRow, "major_version_number__v"), cellText(modelRow, "minor_version_number__v"));
        if (path != null) {
            BrowserUtil.browse(baseUrl + path);
        }
    }

    /**
     * Reads a cell of a model row by column name.
     *
     * @param modelRow the model row
     * @param column   the column name
     * @return the cell text, or {@code null} when the column is not in the results or the cell is empty
     */
    private String cellText(int modelRow, String column) {
        int index = columns.indexOf(column);
        Object value = index < 0 ? null : model.getValueAt(modelRow, index);
        return value == null || value.toString().isEmpty() ? null : value.toString();
    }

    /**
     * Builds the Vault UI path of a result row. An object record opens its record page,
     * {@code /ui/#object/{object}/{id}}. A document opens its Doc Info page,
     * {@code /ui/#doc_info/{id}}, at the row's version when the query returned both version
     * numbers, as an {@code ALLVERSIONS} query does.
     *
     * @param target       the query target
     * @param id           the row's id
     * @param majorVersion the row's major version number, or {@code null}
     * @param minorVersion the row's minor version number, or {@code null}
     * @return the path to append to the Vault base URL, or {@code null} when the row has no UI page
     */
    static String recordPath(String target, String id, String majorVersion, String minorVersion) {
        if (id == null) {
            return null;
        }
        if (VqlText.isDocumentTarget(target)) {
            String path = "/ui/#doc_info/" + id;
            return majorVersion != null && minorVersion != null ? path + "/" + majorVersion + "/" + minorVersion : path;
        }
        return VqlText.isVaultObject(target) ? "/ui/#object/" + target + "/" + id : null;
    }
}
