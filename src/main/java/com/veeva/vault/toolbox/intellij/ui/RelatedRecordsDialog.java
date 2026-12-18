package com.veeva.vault.toolbox.intellij.ui;

import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.table.JBTable;
import com.intellij.util.ui.JBUI;
import com.intellij.openapi.progress.ProgressManager;
import com.veeva.vault.toolbox.intellij.tasks.ExportVqlCsvTask;
import com.veeva.vault.toolbox.intellij.tasks.SubqueryPages;
import com.veeva.vault.vapil.api.model.response.QueryResponse;
import org.jetbrains.annotations.NotNull;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Read-only table of the related records that a {@code SELECT}-clause subquery returned for
 * one row of the VQL Console results, such as the {@code approved_countries__cr} records of
 * one product. Columns follow the order of the first related record's fields, followed by
 * any fields that only later records have. Rows can be sorted, and selected cells copied.
 * Vault returns at most 250 related records per subquery; when it returned only part of
 * them, Load All fetches the rest through {@link SubqueryPages}.
 */
public class RelatedRecordsDialog extends DialogWrapper {

    /** The subquery result for one parent row. */
    private final QueryResponse related;
    /** Fetches a page of results by URL, or {@code null} when pages cannot be fetched. */
    private final Function<String, QueryResponse> pageLoader;
    /** The related records shown, as field maps. */
    private final List<Map<String, Object>> records = new ArrayList<>();
    /** The table model, refilled when more records load. */
    private final DefaultTableModel model = new DefaultTableModel() {
        /**
         * Keeps every cell read-only; related records cannot be edited from this view.
         *
         * @param row    the model row
         * @param column the model column
         * @return always {@code false}
         */
        @Override
        public boolean isCellEditable(int row, int column) {
            return false;
        }
    };
    /** The table of related records. */
    private final JBTable table = new JBTable(model);
    /** The line above the table saying how many records are shown. */
    private final JBLabel summaryLabel = new JBLabel();
    /** The URL of the next page of related records, or {@code null} when all are shown. */
    private String nextPage;
    /** Fetches the remaining related records. */
    private final Action loadAllAction = new AbstractAction("Load All") {
        /**
         * Loads the remaining related records.
         *
         * @param event the action event
         */
        @Override
        public void actionPerformed(java.awt.event.ActionEvent event) {
            loadAll();
        }
    };

    /**
     * Creates the dialog.
     *
     * @param parent     the component the dialog is centered on
     * @param title      the dialog title, naming the relationship and the parent record
     * @param related    the subquery result for one parent row, as parsed by VAPIL
     * @param pageLoader fetches a page of results by URL, or {@code null} to offer no Load All
     */
    public RelatedRecordsDialog(@NotNull Component parent, @NotNull String title, @NotNull QueryResponse related,
                                Function<String, QueryResponse> pageLoader) {
        super(parent, false);
        this.related = related;
        this.pageLoader = pageLoader;
        if (related.getData() != null) {
            for (QueryResponse.QueryResult record : related.getData()) {
                records.add(record.toMap());
            }
        }
        QueryResponse.ResponseDetails details = related.getResponseDetails();
        nextPage = details != null && details.hasNextPage() ? details.getNextPage() : null;
        loadAllAction.setEnabled(nextPage != null);
        setTitle(title);
        setOKButtonText("Close");
        init();
    }

    /**
     * Lays out a summary line above the table of related records.
     *
     * @return the dialog's main content panel
     */
    @Override
    protected JComponent createCenterPanel() {
        table.setAutoCreateRowSorter(true);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        table.setCellSelectionEnabled(true);
        table.getEmptyText().setText("No related records");
        fillTable();

        JPanel panel = new JPanel(new BorderLayout(0, 6));
        panel.add(summaryLabel, BorderLayout.NORTH);
        panel.add(new JBScrollPane(table), BorderLayout.CENTER);
        panel.setPreferredSize(new Dimension(JBUI.scale(640), JBUI.scale(320)));
        return panel;
    }

    /**
     * Refills the table and the summary from the loaded records.
     */
    private void fillTable() {
        List<String> columns = columnsOf(records);
        model.setColumnIdentifiers(columns.toArray());
        model.setRowCount(0);
        for (Map<String, Object> record : records) {
            Object[] cells = new Object[columns.size()];
            for (int column = 0; column < columns.size(); column++) {
                cells[column] = ExportVqlCsvTask.cellString(record.get(columns.get(column)));
            }
            model.addRow(cells);
        }
        TableUtils.autoResizeColumns(table);
        summaryLabel.setText(summary(records.size()));
    }

    /**
     * Fetches the remaining related records in a cancellable modal progress, then shows
     * them all. Reports a failed page in the summary line.
     */
    private void loadAll() {
        if (nextPage == null || pageLoader == null) {
            return;
        }
        List<Map<String, Object>> loaded = new ArrayList<>();
        String[] failure = new String[1];
        boolean finished = ProgressManager.getInstance().runProcessWithProgressSynchronously(() -> {
            try {
                loaded.addAll(SubqueryPages.remainingRecords(nextPage, pageLoader,
                        ProgressManager.getInstance().getProgressIndicator()));
            } catch (IllegalStateException pageFailure) {
                failure[0] = pageFailure.getMessage();
            }
        }, "Loading Related Records", true, null, getContentPanel());
        if (!finished) {
            return;
        }
        if (failure[0] != null) {
            summaryLabel.setText(summary(records.size()) + ". Could not load the rest: " + failure[0]);
            return;
        }
        records.addAll(loaded);
        nextPage = null;
        loadAllAction.setEnabled(false);
        fillTable();
    }

    /**
     * Offers Load All on the left when more related records can be fetched.
     *
     * @return the left-side actions
     */
    @Override
    protected Action @NotNull [] createLeftSideActions() {
        return nextPage != null && pageLoader != null ? new Action[]{loadAllAction} : new Action[0];
    }

    /**
     * Offers only the Close button, since the dialog has nothing to confirm.
     *
     * @return the dialog's actions
     */
    @Override
    protected Action @NotNull [] createActions() {
        return new Action[]{getOKAction()};
    }

    /**
     * Describes how many related records are shown, including how many Vault reported in
     * total when the subquery returned only part of them.
     *
     * @param shown the number of related records in the table
     * @return the summary text
     */
    private String summary(int shown) {
        QueryResponse.ResponseDetails details = related.getResponseDetails();
        Integer total = details != null ? details.getTotal() : null;
        if (total != null && total > shown) {
            return String.format("Showing %,d of %,d related records", shown, total);
        }
        return shown == 1 ? "1 related record" : shown + " related records";
    }

    /**
     * Collects the column names across the related records, in first-seen order.
     *
     * @param records the related records
     * @return the column names
     */
    private static List<String> columnsOf(List<Map<String, Object>> records) {
        LinkedHashSet<String> columns = new LinkedHashSet<>();
        for (Map<String, Object> record : records) {
            columns.addAll(record.keySet());
        }
        return new ArrayList<>(columns);
    }
}
