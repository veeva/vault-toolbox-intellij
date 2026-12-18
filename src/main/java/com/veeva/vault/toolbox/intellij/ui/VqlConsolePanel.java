package com.veeva.vault.toolbox.intellij.ui;

import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CustomShortcutSet;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.fileChooser.FileChooserFactory;
import com.intellij.openapi.fileChooser.FileSaverDescriptor;
import com.intellij.openapi.fileChooser.FileSaverDialog;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.vfs.VirtualFileWrapper;
import com.intellij.ui.JBColor;
import com.intellij.ui.JBSplitter;
import com.intellij.ui.LanguageTextField;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTabbedPane;
import com.intellij.ui.components.JBTextArea;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.intellij.util.ui.JBUI;
import com.veeva.vault.toolbox.intellij.ui.Message;
import com.veeva.vault.toolbox.intellij.metadata.MetadataService;
import com.veeva.vault.toolbox.intellij.language.vql.VqlFormatter;
import com.veeva.vault.toolbox.intellij.language.vql.VqlText;
import com.veeva.vault.toolbox.intellij.language.vql.VqlLanguage;
import com.veeva.vault.toolbox.intellij.project.ToolboxProject;
import com.veeva.vault.toolbox.intellij.settings.AppSettings;
import com.veeva.vault.toolbox.intellij.tasks.ExportVqlCsvTask;
import com.veeva.vault.toolbox.intellij.tasks.RunVqlQueryTask;
import com.veeva.vault.vapil.api.model.metadata.VaultObjectField;
import com.veeva.vault.vapil.api.model.response.QueryResponse;
import com.veeva.vault.vapil.api.model.response.VaultResponse;
import icons.ToolboxIcons;
import org.jetbrains.annotations.NotNull;

import javax.swing.*;
import java.awt.*;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * Interactive console for running VQL queries against the connected Vault and viewing the
 * results as a grid or as the raw JSON response. The editor (with VQL syntax highlighting
 * and object/field completion) sits above the results in a vertical split; pagination is
 * driven by the response's {@code nextPage}/{@code previousPage} details, and the pager
 * shows which rows of the total a page holds. Queries can be saved by name from the Saved
 * menu. VQL itself cannot change data; the only write path is Save Changes, which updates
 * edited object record fields and refuses to run on a Production Vault.
 */
public class VqlConsolePanel extends ToolboxPanel {

    private static final int MAX_HISTORY = 25;
    private static final String TEMPLATE = "SELECT id, name__v\nFROM <object__v>\nWHERE <condition>";

    private final LanguageTextField editor;
    private final ComboBox<String> historyCombo = new ComboBox<>();
    private final JButton buildQueryButton = new JButton("Build Query", ToolboxIcons.Hammer);
    private final JButton formatButton = new JButton(ToolboxIcons.Code);
    private final JButton runButton = new JButton("Run", ToolboxIcons.Terminal);
    private final JButton cancelButton = new JButton("Cancel", ToolboxIcons.Close);
    private final Component cancelStrut = Box.createHorizontalStrut(6);
    private final JButton revealSchemaButton = new JButton("Schema", ToolboxIcons.Stack);
    /** Opens the menu of named saved queries. */
    private final JButton savedButton = new JButton("Saved", ToolboxIcons.FolderStar);
    private final JButton exportButton = new JButton("Export CSV", ToolboxIcons.Download);
    private final JBLabel errorBanner = new JBLabel();

    private final JButton previousButton = new JButton("◀ Prev");
    private final JButton nextButton = new JButton("Next ▶");
    private final JButton saveButton = new JButton("Save Changes", ToolboxIcons.Upload);

    private final JPanel resultsContainer = new JPanel(new BorderLayout());
    private final VqlResultsTable resultsTable = new VqlResultsTable();
    /** Switches the results between the grid and the raw JSON response. */
    private final JBTabbedPane resultsTabs = new JBTabbedPane();
    /** Shows the current page's response as pretty-printed JSON. */
    private final JBTextArea jsonArea = new JBTextArea();
    /** Pretty-prints responses for the JSON tab. */
    private static final ObjectMapper JSON = new ObjectMapper();
    /** The most saved queries kept, so the Saved menu stays usable. */
    private static final int MAX_SAVED_QUERIES = 50;


    private final List<String> history = new ArrayList<>();
    private boolean updatingHistory = false;

    private String activeVql = "";
    /** The query target of the active results, from the query describe or else the query text. */
    private String activeTarget;
    /** The returned fields Vault described for the active query, or an empty list. */
    private List<VaultObjectField> activeFields = new ArrayList<>();
    /** The response of the current page, shown in the JSON tab. */
    private QueryResponse currentResponse;
    /** The 1-based number of the first row on the current page. */
    private int currentFirstRow = 1;
    /** The total number of matching rows, or {@code null} when Vault did not say. */
    private Integer currentTotal;
    private List<String> currentColumns = new ArrayList<>();
    private List<QueryResponse.QueryResult> currentRows = new ArrayList<>();
    private String nextPageUrl;
    private String previousPageUrl;
    private int currentPage = 1;

    private long lastElapsedMillis = -1;
    private boolean running = false;
    private RunVqlQueryTask activeTask;

    /**
     * Builds the VQL Console UI for the given toolbox project.
     *
     * @param project the toolbox project context
     */
    public VqlConsolePanel(ToolboxProject project) {
        super(project);
        editor = new LanguageTextField(VqlLanguage.INSTANCE, project.getProject(), VqlFormatter.format(initialQuery()), false);
        initUI();
        loadHistory();
        setRunning(false);
        updatePager();
        VqlConsoleService.getInstance(project.getProject()).register(this);
    }

    /**
     * Prefills the given VQL into the editor and brings the console into view (selects its tab and
     * reveals the tool window). Invoked by other surfaces such as the Schema Explorer. The query is
     * not auto-run — the user reviews and runs it.
     *
     * @param vql the query to place in the editor; ignored when {@code null} or blank
     */
    public void openWithQuery(String vql) {
        if (vql != null && !vql.isBlank()) {
            editor.setText(VqlFormatter.format(vql));
        }
        JTabbedPane tabs = (JTabbedPane) SwingUtilities.getAncestorOfClass(JTabbedPane.class, this);
        if (tabs != null) {
            tabs.setSelectedComponent(this);
        }
        if (toolboxProject.getToolWindow() != null) {
            toolboxProject.getToolWindow().activate(null);
        }
    }

    /**
     * Reveals the object the user is working with in the Schema Explorer: the selected text if it
     * names an object/picklist, otherwise the object in the query's {@code FROM} clause. The Schema
     * Explorer decides whether the name resolves and surfaces a hint if it does not.
     */
    private void revealInSchema() {
        if (!toolboxProject.isConnected() && !toolboxProject.connectWithDialog()) {
            return;
        }

        Editor activeEditor = editor.getEditor();
        String selected = activeEditor != null && activeEditor.getSelectionModel().getSelectedText() != null
                ? activeEditor.getSelectionModel().getSelectedText().trim() : null;
        String target = selected != null && !selected.isBlank() ? selected : VqlText.objectInFrom(editor.getText());
        if (target == null || target.isBlank()) {
            Messages.showInfoMessage(toolboxProject.getProject(),
                    "Select an object/picklist name, or include a FROM clause, to reveal it in the Schema Explorer.",
                    "Reveal in Schema");
            return;
        }
        SchemaExplorerService.getInstance(toolboxProject.getProject()).reveal(target);
    }

    /**
     * Lays out the console: the toolbar on top, the editor and results in a vertical split, and the pager below.
     */
    private void initUI() {
        setLayout(new BorderLayout());

        JBSplitter splitter = new JBSplitter(true, 0.4f);
        splitter.setFirstComponent(buildEditorPanel());
        splitter.setSecondComponent(buildResultsPanel());

        add(buildToolbar(), BorderLayout.NORTH);
        add(splitter, BorderLayout.CENTER);
        add(buildPager(), BorderLayout.SOUTH);
    }

    /**
     * Builds the toolbar with the query history dropdown and the Build Query, Run, Cancel, and
     * Schema buttons. Picking a history entry loads it into the editor.
     *
     * @return the toolbar component
     */
    private JComponent buildToolbar() {
        historyCombo.setToolTipText("Recent queries");

        historyCombo.setRenderer(new DefaultListCellRenderer() {
            /**
             * Renders a history entry as a single-line preview with the full query in its tooltip.
             *
             * @param list the history dropdown list
             * @param value the history entry being rendered
             * @param index the row index of the entry
             * @param isSelected whether the entry is selected
             * @param cellHasFocus whether the entry has focus
             * @return this renderer, configured for the entry
             */
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                          boolean isSelected, boolean cellHasFocus) {
                super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                if (value instanceof String query) {
                    setText(previewText(query));
                    setToolTipText(tooltipHtml(query));
                }
                return this;
            }
        });
        historyCombo.addActionListener(event -> {
            if (updatingHistory) {
                return;
            }
            Object selected = historyCombo.getSelectedItem();
            if (selected instanceof String && !((String) selected).isEmpty()) {
                editor.setText(VqlFormatter.format((String) selected));
            }
        });

        buildQueryButton.setToolTipText("Build a query visually");
        buildQueryButton.addActionListener(event -> openQueryBuilder());

        runButton.setToolTipText("Run query, or the selected text (" + shortcutText() + ")");
        runButton.addActionListener(event -> runQuery(null));
        cancelButton.addActionListener(event -> {
            if (activeTask != null) {
                activeTask.requestCancel();
            }
        });
        revealSchemaButton.setToolTipText("Reveal the selected or queried object in the Schema Explorer");
        revealSchemaButton.addActionListener(event -> revealInSchema());
        savedButton.setToolTipText("Save the query by name, or open a saved query");
        savedButton.addActionListener(event -> showSavedQueriesMenu());

        JPanel historyRow = new JPanel(new BorderLayout(6, 0));
        historyRow.add(new JBLabel("History:"), BorderLayout.WEST);
        historyRow.add(historyCombo, BorderLayout.CENTER);

        JPanel buttonRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        buttonRow.add(buildQueryButton);
        buttonRow.add(Box.createHorizontalStrut(6));
        buttonRow.add(runButton);
        buttonRow.add(cancelStrut);
        buttonRow.add(cancelButton);
        buttonRow.add(Box.createHorizontalStrut(6));
        buttonRow.add(revealSchemaButton);
        buttonRow.add(Box.createHorizontalStrut(6));
        buttonRow.add(savedButton);

        JPanel toolbar = new JPanel(new BorderLayout(0, 4));
        toolbar.setBorder(JBUI.Borders.empty(2, 4));
        toolbar.add(historyRow, BorderLayout.NORTH);
        toolbar.add(buttonRow, BorderLayout.CENTER);
        return toolbar;
    }

    /**
     * Opens the visual query builder after connecting to Vault if needed. When the metadata index
     * is not ready yet, loads it in a modal task first and warns the user if no objects could be loaded.
     * When the index was fetched before the last deploy or drop from this plugin, reloads it in a
     * modal task first, so newly deployed objects are listed even if the background reload started
     * by the deploy has not finished.
     */
    private void openQueryBuilder() {
        if (!toolboxProject.isConnected() && !toolboxProject.connectWithDialog()) {
            return;
        }
        MetadataService service = MetadataService.getInstance(toolboxProject.getProject());
        boolean outdated = service.isOutdated();
        if (service.getIndex().isReady() && !service.getIndex().objectNames().isEmpty() && !outdated) {
            showQueryBuilder();
            return;
        }

        new Task.Modal(toolboxProject.getProject(), outdated ? "Reloading Vault Objects" : "Loading Vault Objects", true) {
            /**
             * Reloads the metadata index from Vault when it predates the last deploy. Otherwise
             * starts a metadata refresh and waits up to one minute for the index to become ready.
             *
             * @param indicator the progress indicator that lets the user cancel the wait
             */
            @Override
            public void run(@NotNull ProgressIndicator indicator) {
                indicator.setIndeterminate(true);
                if (outdated) {
                    service.reloadNow(indicator);
                    return;
                }
                service.refreshAsync(false);
                long deadline = System.currentTimeMillis() + 60_000;
                while (!service.getIndex().isReady()) {
                    indicator.checkCanceled();
                    try {
                        Thread.sleep(150);
                    } catch (InterruptedException interruption) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                    if (System.currentTimeMillis() > deadline) {
                        return;
                    }
                }
            }

            /**
             * Opens the query builder, or warns the user when no Vault objects were loaded.
             */
            @Override
            public void onSuccess() {
                if (service.getIndex().objectNames().isEmpty()) {
                    Messages.showWarningDialog(toolboxProject.getProject(),
                            "Could not load Vault objects. Please try again.", "Build Query");
                } else {
                    showQueryBuilder();
                }
            }
        }.queue();
    }

    /**
     * Shows the query builder dialog and places the built query, formatted, in the editor when the user confirms it.
     */
    private void showQueryBuilder() {
        QueryBuilderDialog dialog = new QueryBuilderDialog(toolboxProject);
        if (dialog.showAndGet()) {
            String vql = dialog.getQuery();
            if (vql != null && !vql.isBlank()) {
                editor.setText(VqlFormatter.format(vql));
            }
        }
    }

    /**
     * Builds the editor panel component.
     *
     * @return the editor panel component
     */
    private JComponent buildEditorPanel() {
        editor.setOneLineMode(false);
        editor.setPreferredSize(new Dimension(600, 120));

        editor.addSettingsProvider(underlyingEditor -> {
            underlyingEditor.setVerticalScrollbarVisible(true);
            underlyingEditor.setHorizontalScrollbarVisible(true);
        });

        int menuMask = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        new AnAction() {
            /**
             * Runs the query when the user presses the run shortcut in the editor.
             *
             * @param event the event that triggered the shortcut
             */
            @Override
            public void actionPerformed(@NotNull AnActionEvent event) {
                runQuery(null);
            }
        }.registerCustomShortcutSet(
                new CustomShortcutSet(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, menuMask)), editor);


        formatButton.setText(null);
        formatButton.setToolTipText("Format");
        formatButton.setFocusable(false);
        formatButton.setMargin(JBUI.insets(2));
        formatButton.putClientProperty("JButton.buttonType", "square");
        formatButton.setPreferredSize(new Dimension(28, 28));
        formatButton.addActionListener(event -> {
            editor.setText(VqlFormatter.format(editor.getText()));
        });


        JPanel panel = new JPanel(null) {
            /**
             * Turns off optimized drawing because the format button overlaps the editor.
             *
             * @return {@code false}, so overlapping children paint correctly
             */
            @Override
            public boolean isOptimizedDrawingEnabled() {
                return false;
            }

            /**
             * Stretches the editor over the whole panel and pins the format button to its top-right corner.
             */
            @Override
            public void doLayout() {
                editor.setBounds(0, 0, getWidth(), getHeight());
                Dimension preferredSize = formatButton.getPreferredSize();
                formatButton.setBounds(getWidth() - preferredSize.width - JBUI.scale(25), JBUI.scale(4),
                        preferredSize.width, preferredSize.height);
            }

            /**
             * Uses the editor's preferred size as the panel's preferred size.
             *
             * @return the editor's preferred size
             */
            @Override
            public Dimension getPreferredSize() {
                return editor.getPreferredSize();
            }
        };
        panel.add(formatButton);
        panel.add(editor);
        panel.setComponentZOrder(formatButton, 0);
        return panel;
    }

    /**
     * Builds the results area: an error banner above a container that shows a placeholder until a query runs.
     *
     * @return the results panel component
     */
    private JComponent buildResultsPanel() {
        jsonArea.setEditable(false);
        jsonArea.setFont(com.intellij.openapi.editor.colors.EditorColorsManager.getInstance().getGlobalScheme()
                .getFont(com.intellij.openapi.editor.colors.EditorFontType.PLAIN));
        resultsTabs.addChangeListener(event -> showJsonIfSelected());
        errorBanner.setForeground(JBColor.RED);
        errorBanner.setBorder(JBUI.Borders.empty(4, 6));
        errorBanner.setVisible(false);

        JLabel placeholder = new JLabel("Run a query to see results (" + shortcutText() + ")", SwingConstants.CENTER);
        placeholder.setForeground(JBColor.GRAY);
        resultsContainer.add(placeholder, BorderLayout.CENTER);

        JPanel panel = new JPanel(new BorderLayout());
        panel.add(errorBanner, BorderLayout.NORTH);
        panel.add(resultsContainer, BorderLayout.CENTER);
        return panel;
    }

    /**
     * Builds the pager component.
     *
     * @return the pager component
     */
    private JComponent buildPager() {
        JPanel pager = new JPanel(new BorderLayout());
        pager.setBorder(JBUI.Borders.empty(2, 6));

        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        previousButton.addActionListener(event -> {
            if (previousPageUrl != null) {
                loadPage(previousPageUrl, currentPage - 1);
            }
        });
        nextButton.addActionListener(event -> {
            if (nextPageUrl != null) {
                loadPage(nextPageUrl, currentPage + 1);
            }
        });
        left.add(previousButton);
        left.add(nextButton);

        exportButton.setToolTipText("Export results to CSV");
        exportButton.addActionListener(event -> exportCsv());
        
        saveButton.setToolTipText("Save edited cells to Vault");
        saveButton.setEnabled(false);
        saveButton.addActionListener(event -> saveChanges());
        
        resultsTable.setOnDirtyStateChanged(dirty -> saveButton.setEnabled(dirty));
        resultsTable.setPageLoader(pageUrl -> {
            com.veeva.vault.vapil.api.client.VaultClient client = toolboxProject.getVaultClient();
            return client == null ? null
                    : client.newRequest(com.veeva.vault.vapil.api.request.QueryRequest.class).queryByPage(pageUrl);
        });

        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        right.add(saveButton);
        right.add(exportButton);

        pager.add(left, BorderLayout.WEST);
        pager.add(right, BorderLayout.EAST);
        return pager;
    }

    /**
     * Saves the edited result cells to Vault as record updates on the queried object.
     * Refuses to run against a Production Vault or a target that is not a Vault object, and
     * requires the {@code id} column. Each record carries only the fields edited in its row,
     * so values the user did not touch are never written back, and the grid keeps the new
     * values once the update succeeds.
     */
    private void saveChanges() {
        if (toolboxProject.isProductionVault()) {
            Message message = toolboxProject.newMessage();
            message.append("This tool cannot be run in a Production domain.");
            message.showError();
            return;
        }

        resultsTable.stopCellEditing();
        if (!resultsTable.hasPendingEdits()) return;
        
        String objectName = activeTarget;
        if (!VqlText.isVaultObject(objectName)) {
            showError("Only Vault object records can be saved; this query reads from "
                    + (objectName == null ? "an unknown target" : objectName) + ".");
            return;
        }

        java.util.Map<Integer, java.util.Map<String, String>> edits = resultsTable.getPendingEdits();
        if (currentColumns.indexOf("id") < 0) {
            showError("Query must include the 'id' column to update records.");
            return;
        }
        List<java.util.Map<String, String>> recordsToUpdate = recordUpdates(edits, currentRows);

        setRunning(true);
        new com.veeva.vault.toolbox.intellij.tasks.UpdateRecordsTask(toolboxProject.getProject(), objectName, recordsToUpdate,
            successMessage -> {
                for (java.util.Map.Entry<Integer, java.util.Map<String, String>> rowEdit : edits.entrySet()) {
                    int modelRow = rowEdit.getKey();
                    if (modelRow >= 0 && modelRow < currentRows.size()) {
                        QueryResponse.QueryResult row = currentRows.get(modelRow);
                        for (java.util.Map.Entry<String, String> columnEdit : rowEdit.getValue().entrySet()) {
                            row.set(columnEdit.getKey(), columnEdit.getValue());
                        }
                    }
                }
                resultsTable.commitPendingEdits();
                ToolboxNotifications.info(toolboxProject.getProject(), "VQL Console", successMessage);
            },
            errorMessage -> {
                showError(errorMessage);
            },
            () -> setRunning(false)
        ).queue();
    }



    /**
     * Turns the grid's pending edits into record updates: each record holds its {@code id}
     * and only the fields edited in that row.
     *
     * @param edits the edited values by model row, then by column name
     * @param rows  the result rows of the current page
     * @return one update per edited row
     */
    static List<java.util.Map<String, String>> recordUpdates(java.util.Map<Integer, java.util.Map<String, String>> edits,
                                                             List<QueryResponse.QueryResult> rows) {
        List<java.util.Map<String, String>> updates = new ArrayList<>();
        for (java.util.Map.Entry<Integer, java.util.Map<String, String>> rowEdit : edits.entrySet()) {
            int modelRow = rowEdit.getKey();
            if (modelRow < 0 || modelRow >= rows.size() || rowEdit.getValue().isEmpty()) {
                continue;
            }
            java.util.Map<String, String> update = new java.util.LinkedHashMap<>();
            update.put("id", ExportVqlCsvTask.cellString(rows.get(modelRow).get("id")));
            update.putAll(rowEdit.getValue());
            updates.add(update);
        }
        return updates;
    }

    /**
     * Runs a query from the first page, adds it to the history, and shows the results. Does
     * nothing while a query is running or when the query is empty. The query becomes the
     * active query only when it succeeds, so a failed query leaves the pager and Export CSV
     * working on the previous results.
     *
     * @param vqlOverride the query to run, or {@code null} to run the editor's selected text or whole query
     */
    private void runQuery(String vqlOverride) {
        if (running) {
            return;
        }
        String vql = vqlOverride != null ? vqlOverride : currentQueryText();
        if (vql.isEmpty()) {
            return;
        }
        if (!toolboxProject.isConnected() && !toolboxProject.connectWithDialog()) {
            return;
        }

        addToHistory(vql);
        clearError();
        setRunning(true);

        activeTask = new RunVqlQueryTask(
                toolboxProject.getProject(), vql, null,
                (response, elapsed) -> showFirstPage(vql, response, elapsed),
                this::showError,
                () -> setRunning(false));
        activeTask.queue();
    }

    /**
     * Returns the query to run from the editor.
     *
     * @return the selected text in the editor if there is a selection, otherwise the whole query
     */
    private String currentQueryText() {
        Editor activeEditor = editor.getEditor();
        if (activeEditor != null) {
            String selected = activeEditor.getSelectionModel().getSelectedText();
            if (selected != null && !selected.isBlank()) {
                return selected.trim();
            }
        }
        return editor.getText().trim();
    }

    /**
     * Loads another page of the active query's results from a pagination URL.
     *
     * @param pageUrl the next or previous page URL returned by Vault
     * @param pageNumber the page number to show for the loaded page
     */
    private void loadPage(String pageUrl, int pageNumber) {
        if (running || pageUrl == null) {
            return;
        }
        clearError();
        setRunning(true);

        activeTask = new RunVqlQueryTask(
                toolboxProject.getProject(), null, pageUrl,
                (response, elapsed) -> showResults(response, pageNumber, elapsed),
                this::showError,
                () -> setRunning(false));
        activeTask.queue();
    }

    /**
     * Makes a query that succeeded the active query and shows its first page of results.
     *
     * @param vql the query that ran
     * @param response the query response from Vault
     * @param elapsedMillis how long the query took, in milliseconds
     */
    private void showFirstPage(String vql, QueryResponse response, long elapsedMillis) {
        activeVql = vql;
        showResults(response, 1, elapsedMillis);
    }

    /**
     * Stores a query response as the current page, including its pagination URLs, and redraws the grid and pager.
     *
     * @param response the query response from Vault
     * @param pageNumber the page number of the response
     * @param elapsedMillis how long the query took, in milliseconds
     */
    private void showResults(QueryResponse response, int pageNumber, long elapsedMillis) {
        lastElapsedMillis = elapsedMillis;
        currentResponse = response;
        currentRows = response.getData() != null ? response.getData() : new ArrayList<>();
        currentColumns = deriveColumns(activeVql, currentRows);
        currentPage = pageNumber;

        QueryResponse.QueryDescribe describe = response.getQueryDescribe();
        if (describe != null) {
            activeFields = describe.getFields() != null ? describe.getFields() : new ArrayList<>();
            QueryResponse.QueryDescribe.QueryObject queryObject = describe.getQueryObject();
            activeTarget = queryObject != null && queryObject.getName() != null
                    ? queryObject.getName() : VqlText.objectInFrom(activeVql);
        } else if (pageNumber == 1) {
            activeFields = new ArrayList<>();
            activeTarget = VqlText.objectInFrom(activeVql);
        }

        QueryResponse.ResponseDetails details = response.getResponseDetails();
        nextPageUrl = details != null ? details.getNextPage() : null;
        previousPageUrl = details != null ? details.getPreviousPage() : null;
        currentFirstRow = details != null && details.getPageOffset() != null ? details.getPageOffset() + 1 : 1;
        currentTotal = details != null ? details.getTotal() : null;

        String warnings = warningText(response);
        if (warnings != null) {
            showWarning(warnings);
        }

        renderGrid();
        updatePager();
    }

    /**
     * Joins the warnings Vault returned with a query, such as a duplicate or unfiltered
     * query warning, into one line.
     *
     * @param response the query response
     * @return the warning text, or {@code null} when there are no warnings
     */
    static String warningText(VaultResponse response) {
        if (response == null || response.getWarnings() == null || response.getWarnings().isEmpty()) {
            return null;
        }
        List<String> messages = new ArrayList<>();
        for (VaultResponse.APIResponseWarning warning : response.getWarnings()) {
            if (warning.getMessage() != null && !warning.getMessage().isEmpty()) {
                messages.add(warning.getMessage());
            } else if (warning.getType() != null) {
                messages.add(warning.getType());
            }
        }
        return messages.isEmpty() ? null : String.join(" ", messages);
    }

    /**
     * Redraws the results area: a Table tab with the current rows, or a message when the
     * page is empty, and a JSON tab with the raw response. A page can be empty while the
     * query matched rows, as with {@code PAGESIZE 0}, so the message then gives the total.
     * Enables Export CSV only when there are rows.
     */
    private void renderGrid() {
        JComponent tableView;
        if (currentRows.isEmpty()) {
            JLabel empty = new JLabel(emptyResultsText(currentTotal), SwingConstants.CENTER);
            empty.setForeground(JBColor.GRAY);
            tableView = empty;
        } else {
            List<String[]> rows = new ArrayList<>(currentRows.size());
            for (QueryResponse.QueryResult row : currentRows) {
                String[] cells = new String[currentColumns.size()];
                for (int i = 0; i < currentColumns.size(); i++) {
                    cells[i] = ExportVqlCsvTask.cellString(row.get(currentColumns.get(i)));
                }
                rows.add(cells);
            }
            String dns = toolboxProject.getVaultDNS();
            String baseUrl = (dns != null && !dns.isEmpty()) ? "https://" + dns : null;
            resultsTable.setData(currentColumns, rows, currentRows, activeTarget, baseUrl, activeFields,
                    currentFirstRow, currentTotal);
            resultsTable.setQueryTime(lastElapsedMillis);
            tableView = resultsTable;
        }
        int selectedTab = Math.max(resultsTabs.getSelectedIndex(), 0);
        resultsTabs.removeAll();
        resultsTabs.addTab("Table", tableView);
        resultsTabs.addTab("JSON", new JBScrollPane(jsonArea));
        jsonArea.setText("");
        resultsTabs.setSelectedIndex(selectedTab);
        showJsonIfSelected();

        resultsContainer.removeAll();
        resultsContainer.add(resultsTabs, BorderLayout.CENTER);
        resultsContainer.revalidate();
        resultsContainer.repaint();
        exportButton.setEnabled(!currentRows.isEmpty());
    }

    /**
     * Fills the JSON tab with the current response when that tab is showing. The text is
     * built only when needed, since a full page can be large.
     */
    private void showJsonIfSelected() {
        if (resultsTabs.getSelectedIndex() != 1 || currentResponse == null || !jsonArea.getText().isEmpty()) {
            return;
        }
        jsonArea.setText(responseJson(currentResponse));
        jsonArea.setCaretPosition(0);
    }

    /**
     * Pretty-prints a response as Vault returned it.
     *
     * @param response the query response
     * @return the indented JSON, or the raw response text when it cannot be parsed
     */
    private static String responseJson(QueryResponse response) {
        try {
            if (response.getResponseJSON() != null) {
                return JSON.writerWithDefaultPrettyPrinter().writeValueAsString(response.getResponseJSON());
            }
        } catch (com.fasterxml.jackson.core.JsonProcessingException serializationFailure) {
            return response.getResponse() != null ? response.getResponse() : "";
        }
        return response.getResponse() != null ? response.getResponse() : "";
    }

    /**
     * Describes an empty page of results.
     *
     * @param totalRows the total number of matching rows, or {@code null} when unknown
     * @return "No rows returned", or the total when the query matched rows on other pages
     *         or was only counting them
     */
    static String emptyResultsText(Integer totalRows) {
        if (totalRows == null || totalRows <= 0) {
            return "No rows returned";
        }
        return String.format("No rows on this page, %,d %s in total", totalRows, totalRows == 1 ? "row" : "rows");
    }

    /**
     * Enables the previous and next buttons when a page exists in that direction and no query is running.
     */
    private void updatePager() {
        previousButton.setEnabled(!running && previousPageUrl != null);
        nextButton.setEnabled(!running && nextPageUrl != null);
    }



    /**
     * Switches the controls between the running and idle states: disables input and shows Cancel while a query runs.
     *
     * @param isRunning whether a query or task is running
     */
    private void setRunning(boolean isRunning) {
        this.running = isRunning;
        runButton.setEnabled(!isRunning);
        cancelButton.setVisible(isRunning);
        cancelStrut.setVisible(isRunning);
        editor.setEnabled(!isRunning);
        historyCombo.setEnabled(!isRunning);
        buildQueryButton.setEnabled(!isRunning);
        savedButton.setEnabled(!isRunning);
        exportButton.setEnabled(!isRunning && !currentRows.isEmpty());
        previousButton.setEnabled(!isRunning && previousPageUrl != null);
        nextButton.setEnabled(!isRunning && nextPageUrl != null);
    }

    /**
     * Displays an error message in the console.
     *
     * @param message the error message to display
     */
    private void showError(String message) {
        errorBanner.setForeground(JBColor.RED);
        String safeMessage = message != null ? message.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\n", " ") : "Unknown Error";
        errorBanner.setText("<html>" + safeMessage.trim() + "</html>");
        errorBanner.setToolTipText(message);
        errorBanner.setVisible(true);
    }

    /**
     * Shows a warning Vault returned with the results in the banner, in the warning color,
     * while the results still show below it.
     *
     * @param message the warning text
     */
    private void showWarning(String message) {
        errorBanner.setForeground(JBColor.namedColor("Label.warningForeground", new JBColor(new Color(0xA35200), new Color(0xE0A050))));
        String safeMessage = message.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\n", " ");
        errorBanner.setText("<html>Vault warning: " + safeMessage.trim() + "</html>");
        errorBanner.setToolTipText(message);
        errorBanner.setVisible(true);
    }

    /**
     * Hides and clears the error banner.
     */
    private void clearError() {
        errorBanner.setVisible(false);
        errorBanner.setText("");
    }



    /**
     * Picks the query the editor starts with: the saved query marked to open on start, or
     * else the placeholder template.
     *
     * @return the query text
     */
    private static String initialQuery() {
        for (AppSettings.SavedVqlQuery saved : savedQueries()) {
            if (saved.openOnStart && saved.query != null && !saved.query.isBlank()) {
                return saved.query;
            }
        }
        return TEMPLATE;
    }

    /**
     * Reads the saved queries from the application settings.
     *
     * @return the live list of saved queries, created when missing
     */
    private static List<AppSettings.SavedVqlQuery> savedQueries() {
        AppSettings.AppState state = AppSettings.getInstance().getState();
        if (state.vqlSavedQueries == null) {
            state.vqlSavedQueries = new ArrayList<>();
        }
        return state.vqlSavedQueries;
    }

    /**
     * Finds a saved query by name, ignoring case.
     *
     * @param queries the saved queries
     * @param name    the name to look for
     * @return the saved query, or {@code null} when none has that name
     */
    static AppSettings.SavedVqlQuery findSavedQuery(List<AppSettings.SavedVqlQuery> queries, String name) {
        for (AppSettings.SavedVqlQuery saved : queries) {
            if (saved.name != null && saved.name.equalsIgnoreCase(name.trim())) {
                return saved;
            }
        }
        return null;
    }

    /**
     * Marks one saved query to open when the console starts and clears the mark from the
     * others, or clears it from all of them.
     *
     * @param queries the saved queries
     * @param name    the query to open on start, or {@code null} for none
     */
    static void setOpenOnStart(List<AppSettings.SavedVqlQuery> queries, String name) {
        for (AppSettings.SavedVqlQuery saved : queries) {
            saved.openOnStart = name != null && saved.name != null && saved.name.equalsIgnoreCase(name);
        }
    }

    /**
     * Shows the Saved menu under its button: Save Query, then each saved query to open it,
     * then submenus to choose the query that opens on start and to delete a saved query.
     */
    private void showSavedQueriesMenu() {
        List<AppSettings.SavedVqlQuery> queries = savedQueries();
        JPopupMenu menu = new JPopupMenu();
        JMenuItem save = new JMenuItem("Save Query");
        save.setEnabled(!editor.getText().isBlank());
        save.addActionListener(event -> saveCurrentQuery());
        menu.add(save);
        menu.addSeparator();
        if (queries.isEmpty()) {
            JMenuItem none = new JMenuItem("No saved queries");
            none.setEnabled(false);
            menu.add(none);
        }
        for (AppSettings.SavedVqlQuery saved : queries) {
            JMenuItem open = new JMenuItem(saved.name);
            open.setToolTipText(tooltipHtml(saved.query));
            open.addActionListener(event -> editor.setText(VqlFormatter.format(saved.query)));
            menu.add(open);
        }
        if (!queries.isEmpty()) {
            menu.addSeparator();
            JMenu openOnStart = new JMenu("Open on Start");
            JCheckBoxMenuItem noDefault = new JCheckBoxMenuItem("None", queries.stream().noneMatch(saved -> saved.openOnStart));
            noDefault.addActionListener(event -> setOpenOnStart(queries, null));
            openOnStart.add(noDefault);
            for (AppSettings.SavedVqlQuery saved : queries) {
                JCheckBoxMenuItem item = new JCheckBoxMenuItem(saved.name, saved.openOnStart);
                item.addActionListener(event -> setOpenOnStart(queries, saved.name));
                openOnStart.add(item);
            }
            menu.add(openOnStart);
            JMenu delete = new JMenu("Delete");
            for (AppSettings.SavedVqlQuery saved : queries) {
                JMenuItem item = new JMenuItem(saved.name);
                item.addActionListener(event -> deleteSavedQuery(saved));
                delete.add(item);
            }
            menu.add(delete);
        }
        menu.show(savedButton, 0, savedButton.getHeight());
    }

    /**
     * Asks for a name and saves the editor's query under it. Saving under an existing name
     * replaces that query after the user confirms.
     */
    private void saveCurrentQuery() {
        String query = editor.getText().trim();
        if (query.isEmpty()) {
            return;
        }
        List<AppSettings.SavedVqlQuery> queries = savedQueries();
        String name = Messages.showInputDialog(toolboxProject.getProject(), "Name:", "Save Query", null, "",
                new com.intellij.openapi.ui.InputValidator() {
                    /**
                     * Accepts any name with visible text.
                     *
                     * @param inputString the typed name
                     * @return {@code true} when the name is not blank
                     */
                    @Override
                    public boolean checkInput(String inputString) {
                        return inputString != null && !inputString.isBlank();
                    }

                    /**
                     * Allows closing with a valid name.
                     *
                     * @param inputString the typed name
                     * @return {@code true} when the name is not blank
                     */
                    @Override
                    public boolean canClose(String inputString) {
                        return checkInput(inputString);
                    }
                });
        if (name == null || name.isBlank()) {
            return;
        }
        AppSettings.SavedVqlQuery existing = findSavedQuery(queries, name);
        if (existing != null) {
            int choice = Messages.showYesNoDialog(toolboxProject.getProject(),
                    "Replace the saved query \"" + existing.name + "\"?", "Save Query", null);
            if (choice != Messages.YES) {
                return;
            }
            existing.query = query;
            return;
        }
        if (queries.size() >= MAX_SAVED_QUERIES) {
            Messages.showWarningDialog(toolboxProject.getProject(),
                    "You can save up to " + MAX_SAVED_QUERIES + " queries. Delete one to save another.", "Save Query");
            return;
        }
        queries.add(new AppSettings.SavedVqlQuery(name.trim(), query));
    }

    /**
     * Deletes a saved query after the user confirms.
     *
     * @param saved the saved query to delete
     */
    private void deleteSavedQuery(AppSettings.SavedVqlQuery saved) {
        int choice = Messages.showYesNoDialog(toolboxProject.getProject(),
                "Delete the saved query \"" + saved.name + "\"?", "Delete Saved Query", null);
        if (choice == Messages.YES) {
            savedQueries().remove(saved);
        }
    }

    /**
     * Loads the saved query history from the application settings into the history dropdown.
     */
    private void loadHistory() {
        List<String> saved = AppSettings.getInstance().getState().vqlHistory;
        if (saved != null) {
            history.addAll(saved);
        }
        rebuildHistoryCombo(null);
    }

    /**
     * Adds a VQL query to the history.
     *
     * @param vql the VQL query to add
     */
    private void addToHistory(String vql) {
        history.remove(vql);
        history.add(0, vql);
        while (history.size() > MAX_HISTORY) {
            history.remove(history.size() - 1);
        }
        AppSettings.getInstance().getState().vqlHistory = new ArrayList<>(history);
        rebuildHistoryCombo(vql);
    }

    /**
     * Refills the history dropdown from the history list without loading an entry into the editor.
     *
     * @param selected the entry to select, or {@code null} to leave nothing selected
     */
    private void rebuildHistoryCombo(String selected) {
        updatingHistory = true;
        historyCombo.removeAllItems();
        for (String item : history) {
            historyCombo.addItem(item);
        }
        if (selected != null) {
            historyCombo.setSelectedItem(selected);
        } else {
            historyCombo.setSelectedIndex(-1);
        }
        updatingHistory = false;
    }



    /**
     * Asks for a CSV file and exports the active query's results to it, up to the configured
     * maximum row count, then reports how many rows were written.
     */
    private void exportCsv() {
        if (running || currentRows.isEmpty()) {
            return;
        }
        FileSaverDescriptor descriptor = new FileSaverDescriptor("Export VQL Results", "Save results to a CSV file", "csv");
        FileSaverDialog dialog = FileChooserFactory.getInstance().createSaveFileDialog(descriptor, toolboxProject.getProject());
        VirtualFileWrapper wrapper = dialog.save((com.intellij.openapi.vfs.VirtualFile) null, "vql_results.csv");
        if (wrapper == null) {
            return;
        }
        File file = wrapper.getFile();
        int maxRows = AppSettings.getInstance().getState().vqlMaxExportRows;
        List<String> columns = new ArrayList<>(currentColumns);

        clearError();
        setRunning(true);
        ExportVqlCsvTask[] export = new ExportVqlCsvTask[1];
        export[0] = new ExportVqlCsvTask(
                toolboxProject.getProject(), activeVql, columns, file, maxRows,
                count -> ToolboxNotifications.info(toolboxProject.getProject(), "VQL Console",
                        String.format("Exported %,d rows to %s", count, file.getName())
                                + (export[0].isTruncated()
                                ? String.format(". The export stops at %,d rows, so later rows were left out.", maxRows)
                                : "")),
                this::showError,
                () -> setRunning(false));
        export[0].queue();
    }



    /**
     * Derives the result columns in {@code SELECT}-clause order. Falls back to the
     * union of field names across the returned rows when the clause cannot be parsed
     * reliably (e.g. {@code SELECT *} or functions), since the underlying model is
     * map-backed and does not preserve column order on its own. A parsed column is
     * matched to the key Vault returned regardless of case, so {@code SELECT ID} still
     * shows the {@code id} values.
     *
     * @param vql the query that produced the rows
     * @param rows the returned rows
     * @return the column names in display order
     */
    static List<String> deriveColumns(String vql, List<? extends QueryResponse.QueryResult> rows) {
        LinkedHashSet<String> keys = new LinkedHashSet<>();
        for (QueryResponse.QueryResult row : rows) {
            keys.addAll(row.getFieldNames());
        }
        List<String> parsed = parseSelectColumns(vql);
        if (parsed == null || parsed.isEmpty()) {
            return new ArrayList<>(keys);
        }
        java.util.Map<String, String> keysByLowerCase = new java.util.HashMap<>();
        for (String key : keys) {
            keysByLowerCase.putIfAbsent(key.toLowerCase(), key);
        }
        List<String> columns = new ArrayList<>(parsed.size());
        for (String column : parsed) {
            columns.add(keys.contains(column) ? column : keysByLowerCase.getOrDefault(column.toLowerCase(), column));
        }
        return columns;
    }

    /**
     * Parses the top-level field list between {@code SELECT} and the matching
     * {@code FROM}, skipping the {@code FROM} of any subquery and anything inside string
     * literals, and the {@code LATESTVERSION} option of a document version query. Returns
     * {@code null} to signal that the caller should fall back to row-key derivation.
     *
     * @param vql the query to parse
     * @return the selected column names, or {@code null} when the field list cannot be parsed
     */
    static List<String> parseSelectColumns(String vql) {
        if (vql == null) {
            return null;
        }
        String lower = vql.toLowerCase();
        int select = indexOfWord(lower, "select", 0);
        if (select < 0) {
            return null;
        }
        int start = select + "select".length();

        int fromIndex = VqlText.indexOfTopLevelWord(vql, "from", start);
        if (fromIndex < 0) {
            return null;
        }

        String fieldPart = vql.substring(start, fromIndex).trim();
        if (VqlText.isWordAt(fieldPart.toLowerCase(), "latestversion", 0)) {
            fieldPart = fieldPart.substring("latestversion".length()).trim();
        }
        if (fieldPart.isEmpty() || fieldPart.equals("*")) {
            return null;
        }

        List<String> columns = new ArrayList<>();
        for (String token : VqlText.splitTopLevel(fieldPart, ',')) {
            String column = columnNameFromToken(token.trim());
            if (column == null) {
                return null;
            }
            columns.add(column);
        }
        return columns.isEmpty() ? null : columns;
    }

    /**
     * Extracts the output column name from a single SELECT token. A subquery such as
     * {@code (SELECT id FROM approved_countries__cr)} is named after its relationship,
     * which is the key Vault nests its results under. A relationship lookup such as
     * {@code country__cr.name__v} keeps its dotted name, as Vault returns it. Handles a
     * trailing {@code AS alias}; otherwise accepts only a simple identifier. Anything
     * more complex (functions) yields {@code null} so the whole query falls back to
     * row-key derivation.
     *
     * @param token one comma-separated entry of the SELECT field list
     * @return the column name, or {@code null} when the token is not a field, lookup, subquery, or alias
     */
    private static String columnNameFromToken(String token) {
        if (token.isEmpty()) {
            return null;
        }
        if (token.startsWith("(") && token.endsWith(")")) {
            String inner = token.substring(1, token.length() - 1).trim();
            return VqlText.startsWithSelect(inner) ? VqlText.objectInFrom(inner) : null;
        }
        if (token.matches("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+")) {
            return token;
        }
        int as = indexOfWord(token.toLowerCase(), "as", 0);
        if (as >= 0) {
            String alias = stripQuotes(token.substring(as + "as".length()).trim());
            return alias.isEmpty() ? null : alias;
        }
        return token.matches("[A-Za-z_][A-Za-z0-9_]*") ? token : null;
    }

    /**
     * Removes one pair of matching single or double quotes around a value.
     *
     * @param value the value to unquote
     * @return the value without its surrounding quotes, or unchanged when it is not quoted
     */
    private static String stripQuotes(String value) {
        if (value.length() >= 2
                && ((value.startsWith("'") && value.endsWith("'"))
                || (value.startsWith("\"") && value.endsWith("\"")))) {
            return value.substring(1, value.length() - 1);
        }
        return value;
    }

    /**
     * Finds the index of {@code word} as a whole word in {@code lower} at or after {@code from}.
     *
     * @param lower the lower-cased text to search
     * @param word the lower-cased word to find
     * @param from the index to start searching at
     * @return the index of the word, or {@code -1} when it does not occur as a whole word
     */
    private static int indexOfWord(String lower, String word, int from) {
        int index = lower.indexOf(word, from);
        while (index >= 0) {
            if (VqlText.isWordAt(lower, word, index)) {
                return index;
            }
            index = lower.indexOf(word, index + 1);
        }
        return -1;
    }

    /**
     * Collapses a (possibly multi-line) query into a single trimmed preview line.
     *
     * @param query the query to preview
     * @return the query on one line with runs of whitespace collapsed to single spaces
     */
    private static String previewText(String query) {
        return query.replaceAll("\\s+", " ").trim();
    }

    /**
     * Renders the full query as an HTML tooltip, preserving line breaks.
     *
     * @param query the query to render
     * @return the HTML tooltip text
     */
    private static String tooltipHtml(String query) {
        String escaped = query
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\n", "<br>");
        return "<html><body style='font-family:monospace'>" + escaped + "</body></html>";
    }

    /**
     * Describes the run shortcut for the current platform.
     *
     * @return {@code ⌘+↵} on macOS, otherwise {@code Ctrl+↵}
     */
    private static String shortcutText() {
        int menuMask = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        return (menuMask == InputEvent.META_DOWN_MASK ? "⌘" : "Ctrl") + "+↵";
    }
}