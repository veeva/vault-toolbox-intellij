package com.veeva.vault.toolbox.intellij.ui;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.progress.EmptyProgressIndicator;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.ui.AnimatedIcon;
import com.intellij.ui.components.ActionLink;
import com.veeva.vault.vapil.api.model.response.VaultResponse;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.ActionPopupMenu;
import com.intellij.openapi.actionSystem.ActionToolbar;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBPanel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.table.JBTable;
import com.veeva.vault.toolbox.core.logs.LogArchiveImporter;
import com.intellij.openapi.ui.Messages;
import com.veeva.vault.toolbox.intellij.project.ToolboxProject;
import com.veeva.vault.toolbox.intellij.tasks.ImportLogArchiveTask;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.fileChooser.FileChooser;
import com.intellij.openapi.fileChooser.FileChooserDescriptor;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.JTableHeader;
import javax.swing.table.TableColumn;
import java.awt.*;
import java.awt.event.ActionListener;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

/**
 * Base panel for developer session-related UI components.
 * Provides a table-based interface for displaying and selecting developer logs or session items.
 * <p>
 * The panels are shown in a modal dialog, where IDE notifications and status bar progress appear behind the
 * dialog. So work that calls Vault runs through {@link #runInBackground}, which shows a spinner, the progress
 * text and a Cancel link in a status line at the bottom of the panel, and results are reported there too:
 * successes as a short status message, failures in one error dialog for the whole batch.
 *
 * @param <T> The type of item being managed in the session.
 */
public abstract class AbstractDeveloperSessionPanel<T> extends JBPanel<AbstractDeveloperSessionPanel<T>> {
    protected final ToolboxProject toolboxProject;
    protected JBTable sessionTable;
    protected DefaultTableModel tableModel;
    protected final List<DeveloperLogItem<T>> allItems = new ArrayList<>();
    protected DefaultActionGroup actionGroup;
    protected JComboBox<String> vaultSelector;

    private static final Logger logger = LoggerFactory.getLogger(AbstractDeveloperSessionPanel.class);

    private boolean allSelected = false;
    private boolean updatingVaultSelector = false;
    private final JBLabel statusLabel = new JBLabel();
    private final ActionLink cancelLink = new ActionLink("Cancel", (ActionListener) event -> cancelBackgroundWork());
    private final List<ProgressIndicator> runningIndicators = new ArrayList<>();
    private String runningProgressText = "";
    private String resultText = "";
    private boolean resultSucceeded = false;
    private int loadGeneration = 0;

    /**
     * Work that runs on a pooled thread for {@link #runInBackground}. It should call
     * {@link ProgressIndicator#checkCanceled()} between Vault calls so Cancel takes effect.
     */
    @FunctionalInterface
    protected interface BackgroundWork {
        /**
         * Runs the work.
         *
         * @param indicator the indicator to check for cancellation
         * @throws Exception any failure, which is shown to the user in an error dialog
         */
        void run(ProgressIndicator indicator) throws Exception;
    }

    /**
     * One Vault call made for each selected item by {@link #runOnEach}.
     *
     * @param <I> the type of the selected items
     */
    @FunctionalInterface
    protected interface VaultCall<I> {
        /**
         * Calls Vault for one item.
         *
         * @param item the item to act on
         * @return Vault's response, checked for failure and session expiration
         * @throws Exception any failure, which is counted as a failure for this item
         */
        VaultResponse call(I item) throws Exception;
    }

    /**
     * Constructs an AbstractDeveloperSessionPanel.
     *
     * @param toolboxProject The current toolbox project context.
     */
    public AbstractDeveloperSessionPanel(ToolboxProject toolboxProject) {
        this.toolboxProject = toolboxProject;
        setLayout(new BorderLayout());
    }

    /**
     * Initializes the UI components, including the table and toolbar.
     */
    protected void initUI() {
        tableModel = new DefaultTableModel(getColumnNames(), 0) {
            /**
             * Reports the selection column as Boolean so it renders as a checkbox, and the Vault,
             * Local, View and Locate columns as icons.
             *
             * @param columnIndex The model column index.
             * @return The class used to render the column.
             */
            @Override
            public Class<?> getColumnClass(int columnIndex) {
                if (columnIndex == 0) {
                    return Boolean.class;
                }
                String columnName = getColumnName(columnIndex);
                if ("Vault".equals(columnName) || "Local".equals(columnName) || "View".equals(columnName) || "Locate".equals(columnName)) {
                    return Icon.class;
                }
                return super.getColumnClass(columnIndex);
            }

            /**
             * Allows editing only the selection checkbox column.
             *
             * @param row    The row index.
             * @param column The column index.
             * @return {@code true} only for the first column.
             */
            @Override
            public boolean isCellEditable(int row, int column) {
                return column == 0;
            }
        };

        sessionTable = new JBTable(tableModel);
        sessionTable.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        sessionTable.setAutoCreateRowSorter(true);

        final boolean[] isDragging = {false};
        final boolean[] dragSelectState = {false};
        final int[] dragStartRow = {-1};
        final Map<Integer, Boolean> dragOriginalStates = new HashMap<>();
        final Set<Integer> dragModifiedRows = new HashSet<>();

        sessionTable.addMouseListener(new MouseAdapter() {
            /**
             * Starts a drag selection on a left press over a row, remembering the start row and
             * whether the drag checks or unchecks rows (the opposite of the pressed row's state).
             *
             * @param mouseEvent The mouse press event.
             */
            @Override
            public void mousePressed(MouseEvent mouseEvent) {
                if (SwingUtilities.isRightMouseButton(mouseEvent)) return;
                int row = sessionTable.rowAtPoint(mouseEvent.getPoint());
                if (row >= 0) {
                    int modelRow = sessionTable.convertRowIndexToModel(row);
                    Boolean current = (Boolean) tableModel.getValueAt(modelRow, 0);
                    dragSelectState[0] = !Boolean.TRUE.equals(current);
                    dragStartRow[0] = row;
                    isDragging[0] = true;
                    dragOriginalStates.clear();
                    dragModifiedRows.clear();
                }
            }

            /**
             * Ends the drag selection and clears its tracking state.
             *
             * @param mouseEvent The mouse release event.
             */
            @Override
            public void mouseReleased(MouseEvent mouseEvent) {
                isDragging[0] = false;
                dragStartRow[0] = -1;
                dragOriginalStates.clear();
                dragModifiedRows.clear();
            }
        });

        sessionTable.addMouseListener(new MouseAdapter() {
            /**
             * Shows the context menu when the press is the platform's popup trigger.
             *
             * @param mouseEvent The mouse press event.
             */
            @Override
            public void mousePressed(MouseEvent mouseEvent) {
                if (mouseEvent.isPopupTrigger()) showContextMenu(mouseEvent);
            }

            /**
             * Shows the context menu when the release is the platform's popup trigger.
             *
             * @param mouseEvent The mouse release event.
             */
            @Override
            public void mouseReleased(MouseEvent mouseEvent) {
                if (mouseEvent.isPopupTrigger()) showContextMenu(mouseEvent);
            }

            /**
             * Ensures the right-clicked row is checked, then displays the action group as a context menu.
             *
             * @param mouseEvent The mouse event that triggered the context menu.
             */
            private void showContextMenu(MouseEvent mouseEvent) {
                int row = sessionTable.rowAtPoint(mouseEvent.getPoint());
                if (row < 0) return;
                int modelRow = sessionTable.convertRowIndexToModel(row);
                if (!Boolean.TRUE.equals((Boolean) tableModel.getValueAt(modelRow, 0))) {
                    tableModel.setValueAt(true, modelRow, 0);
                }
                ActionPopupMenu popupMenu = ActionManager.getInstance()
                        .createActionPopupMenu("DeveloperSessionContext", actionGroup);
                popupMenu.setTargetComponent(AbstractDeveloperSessionPanel.this);
                popupMenu.getComponent().show(sessionTable, mouseEvent.getX(), mouseEvent.getY());
            }
        });

        sessionTable.addMouseMotionListener(new MouseAdapter() {
            /**
             * Applies the drag's check state to every row between the start row and the row under
             * the cursor, and restores the original state of rows that fall out of that range.
             *
             * @param mouseEvent The mouse drag event.
             */
            @Override
            public void mouseDragged(MouseEvent mouseEvent) {
                if (!isDragging[0] || dragStartRow[0] < 0) return;
                int currentRow = sessionTable.rowAtPoint(mouseEvent.getPoint());
                if (currentRow < 0) {
                    currentRow = mouseEvent.getY() < 0 ? 0 : sessionTable.getRowCount() - 1;
                }
                if (currentRow < 0) return;

                int rangeMin = Math.min(dragStartRow[0], currentRow);
                int rangeMax = Math.max(dragStartRow[0], currentRow);

                Set<Integer> toRestore = new HashSet<>(dragModifiedRows);
                for (int viewRow = rangeMin; viewRow <= rangeMax; viewRow++) toRestore.remove(viewRow);
                for (int viewRow : toRestore) {
                    tableModel.setValueAt(dragOriginalStates.get(viewRow), sessionTable.convertRowIndexToModel(viewRow), 0);
                    dragModifiedRows.remove(viewRow);
                    dragOriginalStates.remove(viewRow);
                }

                for (int viewRow = rangeMin; viewRow <= rangeMax; viewRow++) {
                    int modelRow = sessionTable.convertRowIndexToModel(viewRow);
                    if (!dragModifiedRows.contains(viewRow)) {
                        dragOriginalStates.put(viewRow, (Boolean) tableModel.getValueAt(modelRow, 0));
                        dragModifiedRows.add(viewRow);
                    }
                    tableModel.setValueAt(dragSelectState[0], modelRow, 0);
                }
            }
        });

        for (int i = 0; i < sessionTable.getColumnCount(); i++) {
            TableColumn column = sessionTable.getColumnModel().getColumn(i);
            String name = tableModel.getColumnName(i);
            if ("Select".equals(name) || "Vault".equals(name) || "Local".equals(name) || "View".equals(name) || "Locate".equals(name)) {
                column.setMaxWidth(50);
                column.setMinWidth(50);
                column.setPreferredWidth(50);
            }
        }

        JTableHeader header = sessionTable.getTableHeader();
        header.addMouseListener(new MouseAdapter() {
            /**
             * Toggles the check state of every row when the selection column header is clicked.
             *
             * @param mouseEvent The mouse click event on the table header.
             */
            @Override
            public void mouseClicked(MouseEvent mouseEvent) {
                int columnIndex = header.columnAtPoint(mouseEvent.getPoint());
                if (columnIndex == 0) {
                    allSelected = !allSelected;
                    for (int i = 0; i < tableModel.getRowCount(); i++) {
                        tableModel.setValueAt(allSelected, i, 0);
                    }
                }
            }
        });

        JBScrollPane scrollPane = new JBScrollPane(sessionTable);
        scrollPane.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);

        vaultSelector = new JComboBox<>();
        refreshVaultSelector();
        vaultSelector.addActionListener(event -> {
            if (!updatingVaultSelector) {
                loadData();
            }
        });

        JPanel vaultRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 3));
        vaultRow.add(new JBLabel("Vault:"));
        vaultRow.add(vaultSelector);

        actionGroup = createActionGroup();
        ActionToolbar actionToolbar = ActionManager.getInstance().createActionToolbar("DeveloperSessionToolbar", actionGroup, true);
        actionToolbar.setTargetComponent(this);

        JPanel northPanel = new JPanel(new BorderLayout());
        northPanel.add(vaultRow, BorderLayout.WEST);
        northPanel.add(actionToolbar.getComponent(), BorderLayout.CENTER);

        sessionTable.getEmptyText().setText(getEmptyTableText());
        cancelLink.setVisible(false);
        JPanel statusRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 3));
        statusRow.add(statusLabel);
        statusRow.add(cancelLink);

        add(northPanel, BorderLayout.NORTH);
        add(scrollPane, BorderLayout.CENTER);
        add(statusRow, BorderLayout.SOUTH);
    }

    /**
     * Names this panel's feature in dialog titles, such as "SDK Profiler".
     *
     * @return the feature name
     */
    protected abstract String getFeatureName();

    /**
     * The text shown in the table when it has no rows.
     *
     * @return the empty table text
     */
    protected String getEmptyTableText() {
        return "No logs for this Vault";
    }

    /**
     * Runs work that may call Vault on a pooled thread, showing a spinner, the progress text and a Cancel
     * link in the panel's status line while it runs. A failure other than cancellation is logged and shown
     * in an error dialog. Must be called on the UI thread. Results are posted back with
     * {@link ModalityState#any()}, because the panel can start loading before its modal dialog is shown, when
     * the dialog's modality isn't known yet; the follow-up only updates Swing components, so it is safe to run
     * while any dialog is open.
     *
     * @param progressText the status line text while the work runs, such as "Deleting sessions"
     * @param work         the work to run
     * @param onFinished   run on the UI thread after the work ends, whether it succeeded, failed or was
     *                     canceled; or null
     */
    protected void runInBackground(String progressText, BackgroundWork work, @Nullable Runnable onFinished) {
        ProgressIndicator indicator = new EmptyProgressIndicator(ModalityState.any());
        runningIndicators.add(indicator);
        runningProgressText = progressText;
        updateStatusRow();
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            Exception failure = null;
            try {
                ProgressManager.getInstance().runProcess(() -> {
                    try {
                        work.run(indicator);
                    } catch (ProcessCanceledException cancellation) {
                        throw cancellation;
                    } catch (Exception workFailure) {
                        throw new BackgroundWorkFailure(workFailure);
                    }
                }, indicator);
            } catch (ProcessCanceledException cancellation) {
                logger.debug("{} canceled", progressText);
            } catch (BackgroundWorkFailure wrappedFailure) {
                failure = wrappedFailure.getCause() instanceof Exception cause ? cause : wrappedFailure;
            } catch (Exception unexpectedFailure) {
                failure = unexpectedFailure;
            }
            Exception finalFailure = failure;
            ApplicationManager.getApplication().invokeLater(() -> {
                runningIndicators.remove(indicator);
                updateStatusRow();
                if (finalFailure != null) {
                    logger.error(progressText + " failed", finalFailure);
                    if (!toolboxProject.handleSessionExpiration(finalFailure)) {
                        showError(progressText + " failed: " + FailureText.of(finalFailure));
                    }
                }
                if (onFinished != null) {
                    onFinished.run();
                }
            }, ModalityState.any());
        });
    }

    /**
     * Makes the same Vault call for each item in the background, then reports the whole batch at once:
     * a status message when every call succeeded, or one error dialog listing each failed item and why.
     * Stops early when the Vault session has expired, since every later call would fail too, or when the
     * user clicks Cancel. Reloads the panel afterwards. Must be called on the UI thread.
     *
     * @param items        the items to act on
     * @param nameOf       gives the name shown for an item in messages
     * @param call         the Vault call to make for each item
     * @param progressText the status line text while the calls run, such as "Ending sessions"
     * @param noun         the singular noun for an item, such as "session"
     * @param verb         the verb for the action, such as "end"
     * @param pastVerb     the past tense of the verb, such as "ended"
     * @param <I>          the type of the items
     */
    protected <I> void runOnEach(List<I> items, Function<I, String> nameOf, VaultCall<I> call, String progressText,
                                 String noun, String verb, String pastVerb) {
        if (items.isEmpty()) {
            return;
        }
        List<String> failures = new ArrayList<>();
        AtomicBoolean sessionExpired = new AtomicBoolean();
        int[] attemptedCount = {0};
        runInBackground(progressText, indicator -> {
            for (I item : items) {
                indicator.checkCanceled();
                attemptedCount[0]++;
                String itemName = nameOf.apply(item);
                try {
                    VaultResponse response = call.call(item);
                    if (toolboxProject.handleSessionExpiration(response)) {
                        sessionExpired.set(true);
                        return;
                    }
                    if (response == null || response.isFailure()) {
                        String reason = response != null ? response.getResponseMessage() : null;
                        failures.add(itemName + ": " + (reason != null && !reason.isBlank() ? reason : "Vault returned no details"));
                    }
                } catch (ProcessCanceledException cancellation) {
                    throw cancellation;
                } catch (Exception itemFailure) {
                    logger.warn("Could not " + verb + " " + itemName, itemFailure);
                    if (toolboxProject.handleSessionExpiration(itemFailure)) {
                        sessionExpired.set(true);
                        return;
                    }
                    failures.add(itemName + ": " + FailureText.of(itemFailure));
                }
            }
        }, () -> {
            if (!sessionExpired.get()) {
                int succeededCount = attemptedCount[0] - failures.size();
                if (!failures.isEmpty()) {
                    showError("Couldn't " + verb + " " + failures.size() + " of " + countOf(items.size(), noun) + ":\n"
                            + String.join("\n", failures));
                } else if (attemptedCount[0] < items.size()) {
                    showStatus("Stopped. " + countOf(succeededCount, noun) + " " + pastVerb, false);
                } else {
                    showStatus(countOf(succeededCount, noun) + " " + pastVerb, true);
                }
            }
            loadData();
        });
    }

    /**
     * Shows a short result message in the panel's status line, replacing the previous one. While work is
     * running the status line shows its progress instead, and the message comes back when the work ends.
     *
     * @param text      the message
     * @param succeeded true to show a success icon next to it
     */
    protected void showStatus(String text, boolean succeeded) {
        resultText = text;
        resultSucceeded = succeeded;
        updateStatusRow();
    }

    /**
     * Shows an error dialog over this panel, titled with the feature name. Must be called on the UI thread.
     *
     * @param message the error message
     */
    protected void showError(String message) {
        Messages.showErrorDialog(this, message, getFeatureName());
    }

    /**
     * Shows a warning dialog over this panel, titled with the feature name. Must be called on the UI thread.
     *
     * @param message the warning message
     */
    protected void showWarning(String message) {
        Messages.showWarningDialog(this, message, getFeatureName());
    }

    /**
     * Asks the user to confirm an action, with a button named after the action instead of Yes.
     *
     * @param title      the dialog title, such as "Delete Sessions from Vault"
     * @param message    the question
     * @param actionText the confirm button text, such as "Delete"
     * @return true if the user confirmed
     */
    protected boolean confirm(String title, String message, String actionText) {
        return Messages.showOkCancelDialog(this, message, title, actionText, Messages.getCancelButton(),
                Messages.getQuestionIcon()) == Messages.OK;
    }

    /**
     * Starts a new load and invalidates any load still running, so results from an older load, such as one
     * for the previously selected Vault, are never shown over newer ones.
     *
     * @return the number identifying this load, to pass to {@link #isCurrentLoad(int)}
     */
    protected int startLoad() {
        return ++loadGeneration;
    }

    /**
     * Tells whether a load is still the latest one. Must be called on the UI thread.
     *
     * @param generation the number returned by {@link #startLoad()}
     * @return true if no newer load has started since
     */
    protected boolean isCurrentLoad(int generation) {
        return generation == loadGeneration;
    }

    /**
     * Formats a count with its noun, such as "1 session" or "3 sessions".
     *
     * @param count the count
     * @param noun  the singular noun
     * @return the count and noun
     */
    protected static String countOf(int count, String noun) {
        return count + " " + (count == 1 ? noun : noun + "s");
    }

    /**
     * Shows the spinner, the latest progress text and the Cancel link while work is running, and the last
     * result message when nothing is running.
     */
    private void updateStatusRow() {
        boolean busy = !runningIndicators.isEmpty();
        cancelLink.setVisible(busy);
        if (busy) {
            statusLabel.setIcon(new AnimatedIcon.Default());
            statusLabel.setText(runningProgressText);
        } else {
            statusLabel.setIcon(resultSucceeded && !resultText.isEmpty() ? AllIcons.General.InspectionsOK : null);
            statusLabel.setText(resultText);
        }
    }

    /**
     * Cancels all work started with {@link #runInBackground}.
     */
    private void cancelBackgroundWork() {
        for (ProgressIndicator indicator : runningIndicators) {
            indicator.cancel();
        }
    }

    /**
     * Carries a checked failure out of the {@link ProgressManager#runProcess} runnable, which can't throw one.
     */
    private static final class BackgroundWorkFailure extends RuntimeException {
        /**
         * Wraps the failure.
         *
         * @param cause the failure thrown by the background work
         */
        BackgroundWorkFailure(Exception cause) {
            super(cause);
        }
    }

    /**
     * Returns the column names for the session table.
     *
     * @return An array of column names.
     */
    protected abstract String[] getColumnNames();

    /**
     * Returns the subdirectory name under the logs root for this log type (e.g. "api", "debug").
     */
    protected abstract String getLogTypeSubdir();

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
     * Downloads the logs for the selected items in the session table.
     */
    protected abstract void downloadSelectedLogs();

    /**
     * Populates a row in the table model for the given item.
     *
     * @param item The item to populate the row with.
     */
    protected abstract void populateRow(DeveloperLogItem<T> item);

    /**
     * Returns the vault ID currently selected in the vault selector, falling back to the connected vault.
     */
    protected String getSelectedVaultId() {
        String selected = (String) vaultSelector.getSelectedItem();
        return selected != null ? selected : String.valueOf(toolboxProject.getVaultId());
    }

    /**
     * Returns true when the selected vault matches the currently connected session's vault.
     */
    protected boolean isOnConnectedVault() {
        return String.valueOf(toolboxProject.getVaultId()).equals(getSelectedVaultId());
    }

    /**
     * Rescans the log type directory for vault ID subdirectories and refreshes the selector.
     * Preserves the current selection when possible; defaults to the connected vault otherwise.
     */
    public void refreshVaultSelector() {
        updatingVaultSelector = true;
        try {
            String connectedVaultId = String.valueOf(toolboxProject.getVaultId());
            String currentSelection = (String) vaultSelector.getSelectedItem();

            vaultSelector.removeAllItems();
            vaultSelector.addItem(connectedVaultId);

            File logTypeDir = new File(toolboxProject.getLogsDirectory(), getLogTypeSubdir());
            if (logTypeDir.exists()) {
                File[] subdirs = logTypeDir.listFiles(File::isDirectory);
                if (subdirs != null) {
                    for (File subdir : subdirs) {
                        String name = subdir.getName();
                        if (!name.equals(connectedVaultId)) {
                            vaultSelector.addItem(name);
                        }
                    }
                }
            }

            boolean restored = false;
            if (currentSelection != null) {
                for (int i = 0; i < vaultSelector.getItemCount(); i++) {
                    if (currentSelection.equals(vaultSelector.getItemAt(i))) {
                        vaultSelector.setSelectedItem(currentSelection);
                        restored = true;
                        break;
                    }
                }
            }
            if (!restored) {
                vaultSelector.setSelectedItem(connectedVaultId);
            }
        } finally {
            updatingVaultSelector = false;
        }
    }

    /**
     * Filters and updates the table with the current items.
     */
    protected void filterAndUpdateTable() {
        tableModel.setRowCount(0);
        for (DeveloperLogItem<T> item : allItems) {
            populateRow(item);
        }
        TableUtils.autoResizeColumns(sessionTable);
    }

    /**
     * Returns a list of items that are currently selected in the table.
     *
     * @return A list of selected DeveloperLogItems.
     */
    protected List<DeveloperLogItem<T>> getSelectedItems() {
        List<DeveloperLogItem<T>> selected = new ArrayList<>();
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
    protected Icon getVaultIcon(DeveloperLogItem<T> item) {
        return item.isInVault() ? AllIcons.Actions.Checked : null;
    }

    /**
     * Returns the icon representing the item's presence locally.
     *
     * @param item The item to check.
     * @return An Icon if the item is local, null otherwise.
     */
    protected Icon getLocalIcon(DeveloperLogItem<T> item) {
        return item.isLocal() ? AllIcons.FileTypes.Any_type : null;
    }

    /**
     * Creates an AnAction for importing log archives.
     *
     * @param logType The log type to import.
     * @return The import AnAction.
     */
    protected AnAction createImportAction(DeveloperLogsDialog.LogType logType) {
        return new AnAction("Import Logs", "Import log archive from zip", AllIcons.Actions.Upload) {
            /**
             * Asks for a log archive or single log file, validates zip archives, asks which Vault
             * the logs belong to, then imports them in the background and reloads the panel.
             *
             * @param actionEvent The action event.
             */
            @Override
            public void actionPerformed(@NotNull AnActionEvent actionEvent) {
                FileChooserDescriptor descriptor = new FileChooserDescriptor(true, false, false, false, false, false)
                        .withFileFilter(virtualFile -> {
                            String extension = virtualFile.getExtension();
                            return "zip".equalsIgnoreCase(extension) || "csv".equalsIgnoreCase(extension)
                                    || "log".equalsIgnoreCase(extension) || "txt".equalsIgnoreCase(extension);
                        });
                descriptor.setTitle("Select Log File");
                descriptor.setDescription("Select a Vault log archive (.zip) or a single log file (.csv, .log, .txt)");

                VirtualFile selectedFile = FileChooser.chooseFile(descriptor, toolboxProject.getProject(), null);
                if (selectedFile != null) {
                    File file = new File(selectedFile.getPath());
                    if ("zip".equalsIgnoreCase(selectedFile.getExtension())) {
                        String validationError = LogArchiveImporter.validateLogArchive(file);
                        if (validationError != null) {
                            Messages.showErrorDialog(toolboxProject.getProject(), validationError, "Invalid Archive");
                            return;
                        }
                    }
                    ImportLogArchiveDialog dialog = new ImportLogArchiveDialog(toolboxProject.getProject(), file, logType, toolboxProject.getLogsDirectory());
                    if (dialog.showAndGet()) {
                        String vaultId = dialog.getVaultId();
                        if (vaultId != null && !vaultId.isEmpty()) {
                            new ImportLogArchiveTask(toolboxProject.getProject(), file, vaultId, logType, () -> {
                                SwingUtilities.invokeLater(() -> {
                                    refreshVaultSelector();
                                    loadData();
                                });
                            }).queue();
                        }
                    }
                }
            }
        };
    }
}
