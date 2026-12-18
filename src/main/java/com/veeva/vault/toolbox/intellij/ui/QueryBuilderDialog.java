package com.veeva.vault.toolbox.intellij.ui;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.ValidationInfo;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.ui.CheckBoxList;
import com.intellij.ui.DocumentAdapter;
import com.intellij.ui.IdeBorderFactory;
import com.intellij.ui.JBSplitter;
import com.intellij.ui.ToolbarDecorator;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextArea;
import com.intellij.ui.table.JBTable;
import com.intellij.util.ui.JBUI;
import com.veeva.vault.toolbox.intellij.language.vql.VqlText;
import com.veeva.vault.toolbox.intellij.metadata.MetadataIndex;
import com.veeva.vault.toolbox.intellij.metadata.MetadataService;
import com.veeva.vault.toolbox.intellij.metadata.RelationshipDirection;
import com.veeva.vault.toolbox.intellij.metadata.model.FieldMeta;
import com.veeva.vault.toolbox.intellij.metadata.model.RelationshipMeta;
import com.veeva.vault.toolbox.intellij.project.ToolboxProject;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Visual VQL query builder: pick an object, choose the fields to select, add filter
 * conditions, and optionally order the results — with a live VQL preview. Object and
 * field metadata come from the shared {@link MetadataService} cache (fields are lazily
 * loaded and the dialog repopulates when they arrive).
 */
public class QueryBuilderDialog extends DialogWrapper {

    /**
     * The comparison operators offered in the conditions table, written as VQL writes them.
     * VQL checks for a missing value with {@code = null} and {@code != null}; it has no
     * {@code IS NULL}. {@code CONTAINS} matches a list of values and {@code IN} takes a
     * subquery.
     */
    private static final String[] OPERATORS =
            {"=", "!=", "<", ">", "<=", ">=", "LIKE", "CONTAINS", "IN", "BETWEEN", "= null", "!= null"};

    /** The operator that checks a field has no value. */
    private static final String IS_NULL_OPERATOR = "= null";
    /** The operator that checks a field has a value. */
    private static final String IS_NOT_NULL_OPERATOR = "!= null";
    /** The most relationships, counting subqueries and lookups, that one VQL query can use. */
    static final int MAX_RELATIONSHIPS_PER_QUERY = 10;

    /** Conditions table column holding the AND/OR connector to the previous condition. */
    private static final int CONNECTOR_COLUMN = 0;
    /** Conditions table column holding the parentheses that open groups before the condition. */
    private static final int OPEN_GROUP_COLUMN = 1;
    /** Conditions table column holding the field the condition tests. */
    private static final int FIELD_COLUMN = 2;
    /** Conditions table column holding the comparison operator. */
    private static final int OPERATOR_COLUMN = 3;
    /** Conditions table column holding the value to compare with. */
    private static final int VALUE_COLUMN = 4;
    /** Conditions table column holding the parentheses that close groups after the condition. */
    private static final int CLOSE_GROUP_COLUMN = 5;

    /**
     * Fields a subquery selects from each related record. Every Vault object and document
     * has both, so the subquery is valid for any inbound relationship.
     */
    private static final String SUBQUERY_FIELDS = "id, name__v";

    private final ToolboxProject toolboxProject;
    private final MetadataService metadataService;
    private final Runnable metadataListener = this::onMetadataChanged;

    private final ComboBox<String> objectCombo = new ComboBox<>();
    private final JButton reloadObjectsButton = new JButton("Reload", AllIcons.Actions.Refresh);
    private JTextField objectEditorField;
    private final JCheckBox selectAllCheckbox = new JCheckBox("Select all");
    private final JCheckBox includeRelatedCheckbox = new JCheckBox("Include related fields");
    private final CheckBoxList<String> fieldList = new CheckBoxList<>();
    private final CheckBoxList<String> subqueryList = new CheckBoxList<>();
    private final DefaultTableModel conditionsModel =
            new DefaultTableModel(new Object[]{"And/Or", "(", "Field", "Operator", "Value", ")"}, 0);
    private final JBTable conditionsTable = new JBTable(conditionsModel);
    private final ComboBox<String> fieldEditorCombo = new ComboBox<>();
    private final ComboBox<String> orderByCombo = new ComboBox<>();
    private final ComboBox<String> orderDirectionCombo = new ComboBox<>(new String[]{"ASC", "DESC"});
    private final JBTextArea preview = new JBTextArea(5, 60);

    /** All object names available to query, used to filter the object picker. */
    private final List<String> allObjects = new ArrayList<>();
    /** Field names currently shown in {@link #fieldList}, in display order. */
    private final List<String> currentFields = new ArrayList<>();
    /** Field name → data type for the current object, used to decide value quoting. */
    private final Map<String, String> fieldTypes = new LinkedHashMap<>();
    /** Inbound relationship names currently shown in {@link #subqueryList}, in display order. */
    private final List<String> currentSubqueries = new ArrayList<>();
    /** Inbound relationships the user checked, kept while the field list is repopulated. */
    private final Set<String> checkedSubqueries = new HashSet<>();
    /**
     * The object whose fields the field list last showed, used to keep checked fields across
     * a repopulation. Set only once the fields are listed, so an object whose fields are still
     * loading gets the default selection when they arrive.
     */
    private String loadedFieldsObject;

    private boolean populating = false;
    private boolean comboMutating = false;
    private String resultVql;

    /**
     * Creates the dialog, wires the object picker, field list, conditions table, and
     * ordering controls to the live preview, and subscribes to metadata changes. An
     * in-progress cell edit in the conditions table is committed when focus leaves the
     * table, so clicking OK or reading the preview includes the condition being typed.
     * If the metadata index is not ready yet, a background refresh is started; otherwise
     * Vault is checked in the background for objects added or removed since the index was
     * loaded.
     *
     * @param toolboxProject the project whose connected Vault metadata drives the dialog
     */
    public QueryBuilderDialog(ToolboxProject toolboxProject) {
        super(toolboxProject.getProject(), false);
        this.toolboxProject = toolboxProject;
        this.metadataService = MetadataService.getInstance(toolboxProject.getProject());
        setTitle("Build VQL Query");

        objectCombo.setEditable(true);
        objectCombo.addActionListener(event -> {
            if (!populating && !comboMutating) {
                onObjectChanged();
            }
        });
        if (objectCombo.getEditor().getEditorComponent() instanceof JTextField textField) {
            objectEditorField = textField;
            textField.getDocument().addDocumentListener(new DocumentAdapter() {
                /**
                 * Re-filters the object dropdown to the typed text on the next UI cycle,
                 * unless the dialog itself is changing the combo.
                 *
                 * @param event the document change in the object editor field
                 */
                @Override
                protected void textChanged(@NotNull DocumentEvent event) {
                    if (!populating && !comboMutating) {
                        SwingUtilities.invokeLater(() -> applyObjectFilter(textField.getText()));
                    }
                }
            });
        }
        fieldList.setCheckBoxListListener((index, value) -> {
            updatePreview();
            updateSelectAllState();
        });
        subqueryList.setCheckBoxListListener((index, value) -> {
            if (index >= 0 && index < currentSubqueries.size()) {
                if (value) {
                    checkedSubqueries.add(currentSubqueries.get(index));
                } else {
                    checkedSubqueries.remove(currentSubqueries.get(index));
                }
            }
            updatePreview();
        });
        subqueryList.getEmptyText().setText("No related records");
        reloadObjectsButton.setToolTipText("Reload objects and fields from Vault");
        reloadObjectsButton.addActionListener(event -> reloadFromVault());
        selectAllCheckbox.addActionListener(event -> setAllFieldsSelected(selectAllCheckbox.isSelected()));
        updateSelectAllState();
        conditionsModel.addTableModelListener(event -> updatePreview());
        orderByCombo.addActionListener(event -> updatePreview());
        orderDirectionCombo.addActionListener(event -> updatePreview());
        includeRelatedCheckbox.addActionListener(event -> {
            loadFields();
            updatePreview();
        });

        conditionsTable.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
        conditionsTable.getColumnModel().getColumn(CONNECTOR_COLUMN).setCellEditor(new DefaultCellEditor(new ComboBox<>(new String[]{"AND", "OR"})));
        conditionsTable.getColumnModel().getColumn(CONNECTOR_COLUMN).setMaxWidth(80);
        conditionsTable.getColumnModel().getColumn(OPEN_GROUP_COLUMN).setCellEditor(new DefaultCellEditor(new ComboBox<>(new String[]{"", "(", "((", "((("})));
        conditionsTable.getColumnModel().getColumn(OPEN_GROUP_COLUMN).setMaxWidth(56);
        conditionsTable.getColumnModel().getColumn(FIELD_COLUMN).setCellEditor(new DefaultCellEditor(fieldEditorCombo));
        conditionsTable.getColumnModel().getColumn(OPERATOR_COLUMN).setCellEditor(new DefaultCellEditor(new ComboBox<>(OPERATORS)));
        conditionsTable.getColumnModel().getColumn(CLOSE_GROUP_COLUMN).setCellEditor(new DefaultCellEditor(new ComboBox<>(new String[]{"", ")", "))", ")))"})));
        conditionsTable.getColumnModel().getColumn(CLOSE_GROUP_COLUMN).setMaxWidth(56);

        preview.setEditable(false);
        preview.setLineWrap(true);
        preview.setWrapStyleWord(true);
        preview.setFont(new Font(Font.MONOSPACED, Font.PLAIN, preview.getFont().getSize()));

        metadataService.addChangeListener(metadataListener);
        if (!metadataService.getIndex().isReady()) {
            metadataService.refreshAsync(false);
        }
        populateObjects();
        init();
        onObjectChanged();
        checkForChangedObjects();
    }

    /**
     * Lays out the object picker and its reload button on top; the field list above the
     * subquery list on the left and the filters table on the right; and the VQL preview at
     * the bottom. The filters toolbar has a Group button, and a hint under the table explains
     * grouping and subqueries in {@code IN}. The order-by combo uses a fixed prototype width
     * so long related-field names do not resize or wrap the row.
     *
     * @return the dialog's main content panel
     */
    @Override
    protected JComponent createCenterPanel() {
        JPanel objectRow = new JPanel(new BorderLayout(8, 0));
        objectRow.add(new JBLabel("Object:"), BorderLayout.WEST);
        objectRow.add(objectCombo, BorderLayout.CENTER);
        objectRow.add(reloadObjectsButton, BorderLayout.EAST);
        objectRow.setBorder(JBUI.Borders.emptyBottom(8));

        JPanel listWithToggle = new JPanel(new BorderLayout());
        listWithToggle.add(selectAllCheckbox, BorderLayout.NORTH);
        listWithToggle.add(new JBScrollPane(fieldList), BorderLayout.CENTER);

        JPanel fieldsPanel = new JPanel(new BorderLayout());
        fieldsPanel.setBorder(IdeBorderFactory.createTitledBorder("Fields to select", false));
        fieldsPanel.add(includeRelatedCheckbox, BorderLayout.NORTH);
        fieldsPanel.add(listWithToggle, BorderLayout.CENTER);

        JPanel subqueriesPanel = new JPanel(new BorderLayout());
        subqueriesPanel.setBorder(IdeBorderFactory.createTitledBorder("Related records (subqueries)", false));
        subqueriesPanel.add(new JBScrollPane(subqueryList), BorderLayout.CENTER);

        JBSplitter selectionSplitter = new JBSplitter(true, 0.65f);
        selectionSplitter.setFirstComponent(fieldsPanel);
        selectionSplitter.setSecondComponent(subqueriesPanel);

        JPanel filtersPanel = new JPanel(new BorderLayout());
        filtersPanel.setBorder(IdeBorderFactory.createTitledBorder("Filters", false));
        filtersPanel.add(ToolbarDecorator.createDecorator(conditionsTable)
                .setAddAction(button -> conditionsModel.addRow(new Object[]{"AND", "", firstField(), "=", "", ""}))
                .setRemoveAction(button -> removeSelectedCondition())
                .addExtraAction(new AnAction("Group Selected", "Wrap the selected conditions in parentheses", AllIcons.Actions.GroupBy) {
                    /**
                     * Wraps the selected condition rows in one pair of parentheses.
                     *
                     * @param event the action event
                     */
                    @Override
                    public void actionPerformed(@NotNull AnActionEvent event) {
                        groupSelectedConditions();
                    }
                })
                .createPanel(), BorderLayout.CENTER);

        orderByCombo.setPrototypeDisplayValue("wwwwwwwwwwwwwwwwwwwwww");
        JPanel orderRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        orderRow.add(new JBLabel("Order by:"));
        orderRow.add(orderByCombo);
        orderRow.add(orderDirectionCombo);
        JBLabel filtersHint = new JBLabel("Group with ( and ). CONTAINS takes a list, IN a subquery.");
        filtersHint.setComponentStyle(com.intellij.util.ui.UIUtil.ComponentStyle.SMALL);
        filtersHint.setForeground(com.intellij.util.ui.UIUtil.getContextHelpForeground());
        filtersHint.setToolTipText("<html>CONTAINS: a__c, b__c<br>IN: SELECT id FROM approved_countries__cr<br>BETWEEN: 1, 10</html>");
        JPanel filtersFooter = new JPanel(new BorderLayout());
        filtersFooter.add(filtersHint, BorderLayout.NORTH);
        filtersFooter.add(orderRow, BorderLayout.CENTER);
        filtersPanel.add(filtersFooter, BorderLayout.SOUTH);

        JBSplitter center = new JBSplitter(false, 0.4f);
        center.setFirstComponent(selectionSplitter);
        center.setSecondComponent(filtersPanel);

        JBScrollPane previewScrollPane = new JBScrollPane(preview);
        previewScrollPane.setPreferredSize(new Dimension(700, 120));
        JPanel previewPanel = new JPanel(new BorderLayout());
        previewPanel.setBorder(IdeBorderFactory.createTitledBorder("Preview", false));
        previewPanel.add(previewScrollPane, BorderLayout.CENTER);

        JPanel root = new JPanel(new BorderLayout());
        root.add(objectRow, BorderLayout.NORTH);
        root.add(center, BorderLayout.CENTER);
        root.add(previewPanel, BorderLayout.SOUTH);
        root.setPreferredSize(new Dimension(760, 580));
        return root;
    }

    /**
     * Blocks OK for queries Vault is documented to reject: no object, unbalanced filter
     * groups, a {@code LIKE} value starting with {@code %}, a {@code BETWEEN} without two
     * values, or more than {@value #MAX_RELATIONSHIPS_PER_QUERY} relationships.
     *
     * @return a validation error pointing at the invalid control, or {@code null} when valid
     */
    @Override
    protected @Nullable ValidationInfo doValidate() {
        if (selectedObjectName() == null) {
            return new ValidationInfo("Select an object to query.", objectCombo);
        }
        List<String> openGroups = new ArrayList<>();
        List<String> closeGroups = new ArrayList<>();
        List<String> relationshipFields = new ArrayList<>(selectedFields());
        for (int row = 0; row < conditionsModel.getRowCount(); row++) {
            if (!isCompleteCondition(row)) {
                continue;
            }
            openGroups.add(asString(conditionsModel.getValueAt(row, OPEN_GROUP_COLUMN)));
            closeGroups.add(asString(conditionsModel.getValueAt(row, CLOSE_GROUP_COLUMN)));
            relationshipFields.add(asString(conditionsModel.getValueAt(row, FIELD_COLUMN)));
            String operator = asString(conditionsModel.getValueAt(row, OPERATOR_COLUMN));
            String value = asString(conditionsModel.getValueAt(row, VALUE_COLUMN));
            if ("LIKE".equals(operator) && startsWithWildcard(value)) {
                return new ValidationInfo("A LIKE value can't start with %.", conditionsTable);
            }
            if ("BETWEEN".equals(operator) && betweenBounds(value) == null) {
                return new ValidationInfo("BETWEEN needs two values, such as 1, 10.", conditionsTable);
            }
        }
        if (!groupsBalanced(openGroups, closeGroups)) {
            return new ValidationInfo("Every ( in the filters needs a matching ).", conditionsTable);
        }
        if (orderByCombo.getSelectedItem() instanceof String orderField) {
            relationshipFields.add(orderField);
        }
        List<String> subqueries = new ArrayList<>();
        for (String relationship : currentSubqueries) {
            if (checkedSubqueries.contains(relationship)) {
                subqueries.add(relationship);
            }
        }
        if (relationshipCount(relationshipFields, subqueries) > MAX_RELATIONSHIPS_PER_QUERY) {
            return new ValidationInfo("A query can use at most " + MAX_RELATIONSHIPS_PER_QUERY
                    + " relationships, counting subqueries and lookups.", fieldList);
        }
        return null;
    }

    /**
     * Counts the distinct relationships a query uses: each subquery, and the relationship
     * in front of each lookup such as {@code country__cr.name__v}.
     *
     * @param fields     the selected, filtered, and ordered field names
     * @param subqueries the relationships read with a subquery
     * @return the number of distinct relationships
     */
    static int relationshipCount(Collection<String> fields, Collection<String> subqueries) {
        Set<String> relationships = new HashSet<>(subqueries);
        for (String field : fields) {
            int dot = field == null ? -1 : field.indexOf('.');
            if (dot > 0) {
                relationships.add(field.substring(0, dot));
            }
        }
        return relationships.size();
    }

    /**
     * Tells whether a {@code LIKE} value starts with the {@code %} wildcard, which Vault
     * rejects in a {@code SELECT}. An escaped {@code \%} is a literal percent sign and is fine.
     *
     * @param value the value typed in the conditions table
     * @return {@code true} when the value, without its opening quote, starts with {@code %}
     */
    static boolean startsWithWildcard(String value) {
        String trimmed = value.trim();
        if (trimmed.startsWith("'")) {
            trimmed = trimmed.substring(1);
        }
        return trimmed.startsWith("%");
    }

    /**
     * Commits any in-progress condition edit, stores the generated VQL as the dialog
     * result, and closes the dialog.
     */
    @Override
    protected void doOKAction() {
        if (conditionsTable.isEditing()) {
            conditionsTable.getCellEditor().stopCellEditing();
        }
        resultVql = generateVql();
        super.doOKAction();
    }

    /**
     * Unsubscribes from metadata change notifications and releases the dialog.
     */
    @Override
    protected void dispose() {
        metadataService.removeChangeListener(metadataListener);
        super.dispose();
    }

    /** @return the built VQL, or {@code null} if the dialog was cancelled. */
    public String getQuery() {
        return resultVql;
    }

    /**
     * Asks the metadata service to compare Vault's object list with the cached one, so objects
     * deployed since the index was loaded, including from outside this plugin, appear while
     * the dialog is open. When the service rebuilt the index, the dialog is repopulated.
     * The service's own change notification cannot do this, because it is queued outside the
     * dialog's modality and only runs once the dialog closes.
     */
    private void checkForChangedObjects() {
        if (!metadataService.getIndex().isReady()) {
            return;
        }
        metadataService.reloadIfObjectsChangedAsync().thenAccept(reloaded -> {
            if (reloaded) {
                ApplicationManager.getApplication().invokeLater(this::repopulateWhenDialogIsActive, ModalityState.any());
            }
        });
    }

    /**
     * Schedules a repopulation from the rebuilt index for when the dialog is the active
     * modal window. Runs on the EDT, where the dialog's modality can be read now that the
     * dialog is showing, and does nothing once the dialog is closed.
     */
    private void repopulateWhenDialogIsActive() {
        if (isDisposed()) {
            return;
        }
        ApplicationManager.getApplication().invokeLater(() -> {
            if (!isDisposed()) {
                onMetadataChanged();
            }
        }, ModalityState.stateForComponent(getContentPanel()));
    }

    /**
     * Reloads the object list and fields from Vault under a cancellable modal progress
     * dialog, then repopulates the dialog. Lets the user pick up objects and fields that
     * were deployed outside this plugin, such as from Vault Admin, without waiting for the
     * metadata cache to expire. Fields of the selected object are fetched again because the
     * reload replaces every cached field list.
     */
    private void reloadFromVault() {
        ProgressManager.getInstance().run(new Task.Modal(toolboxProject.getProject(), "Reloading Vault Objects", true) {
            /**
             * Rebuilds the metadata index from Vault on the progress thread.
             *
             * @param indicator the progress indicator that lets the user cancel the reload
             */
            @Override
            public void run(@NotNull ProgressIndicator indicator) {
                indicator.setIndeterminate(true);
                metadataService.reloadNow(indicator);
            }

            /**
             * Repopulates the dialog from the reloaded index, or from the previous index
             * when the reload was cancelled or failed.
             */
            @Override
            public void onFinished() {
                onMetadataChanged();
            }
        });
    }

    /**
     * Reloads the object list and the current object's fields after the metadata cache
     * changes, then refreshes the preview.
     */
    private void onMetadataChanged() {
        populateObjects();
        loadFields();
        updatePreview();
    }

    /**
     * Replaces the object dropdown with the sorted object names from the metadata index,
     * keeping the text in the object field and otherwise selecting the first object. The
     * text is kept even when it is not a known object yet, so a name typed before a reload
     * resolves to the newly deployed object once the reload lists it.
     */
    private void populateObjects() {
        populating = true;
        comboMutating = true;
        try {
            String typed = objectEditorField != null ? objectEditorField.getText().trim() : "";
            String previous = typed.isEmpty() ? null : typed;
            allObjects.clear();
            allObjects.addAll(metadataService.getIndex().objectNames());
            Collections.sort(allObjects);
            objectCombo.setModel(new DefaultComboBoxModel<>(allObjects.toArray(new String[0])));
            String toSelect = previous != null ? previous : (allObjects.isEmpty() ? "" : allObjects.get(0));
            if (objectEditorField != null) {
                objectEditorField.setText(toSelect);
            }
            objectCombo.setSelectedItem(allObjects.contains(toSelect) ? toSelect : null);
            objectCombo.setPopupVisible(false);
        } finally {
            comboMutating = false;
            populating = false;
        }
    }

    /** Filters the object dropdown to names containing the typed text, keeping the typed text intact. */
    private void applyObjectFilter(String text) {
        if (objectEditorField == null) {
            return;
        }
        comboMutating = true;
        boolean exact = false;
        try {
            String query = text == null ? "" : text;
            String lower = query.toLowerCase().trim();
            List<String> matches = new ArrayList<>();
            for (String name : allObjects) {
                if (name.toLowerCase().contains(lower)) {
                    matches.add(name);
                }
            }
            int caret = objectEditorField.getCaretPosition();
            DefaultComboBoxModel<String> model = new DefaultComboBoxModel<>(matches.toArray(new String[0]));
            model.setSelectedItem(query);
            objectCombo.setModel(model);
            objectEditorField.setText(query);
            objectEditorField.setCaretPosition(Math.min(caret, query.length()));
            exact = allObjects.contains(query.trim());
            objectCombo.setPopupVisible(!matches.isEmpty() && !exact && objectEditorField.hasFocus());
        } finally {
            comboMutating = false;
        }
        if (exact) {
            onObjectChanged();
        }
    }

    /** @return the typed/selected object name if it is a real object, else {@code null}. */
    private String selectedObjectName() {
        String text = objectEditorField != null ? objectEditorField.getText().trim() : "";
        return allObjects.contains(text) ? text : null;
    }

    /**
     * Reloads the field list for the newly selected object and refreshes the preview.
     */
    private void onObjectChanged() {
        loadFields();
        updatePreview();
    }

    /**
     * Fills the field list with the selected object's fields, sorted by name, plus related
     * fields when that option is checked, and the subquery list with the object's inbound
     * relationships. When the list is repopulated for the same object, for example after a
     * metadata reload, the fields and subqueries the user checked stay checked; for a newly
     * selected object, {@code id} and {@code name__v} are preselected. If the object's
     * fields are not cached yet, they are fetched under a modal progress dialog and the list
     * is repopulated by {@link #onMetadataChanged()} once they arrive.
     */
    private void loadFields() {
        try {
            String object = selectedObjectName();
            boolean sameObject = object != null && object.equals(loadedFieldsObject);
            Set<String> previouslyChecked = sameObject ? new HashSet<>(selectedFields()) : Set.of();
            if (!sameObject) {
                checkedSubqueries.clear();
            }
            fieldList.clear();
            currentFields.clear();
            fieldTypes.clear();
            subqueryList.clear();
            currentSubqueries.clear();
            if (object == null) {
                loadedFieldsObject = null;
                refreshFieldDependentCombos();
                return;
            }

            MetadataIndex index = metadataService.getIndex();
            if (!index.fieldsLoaded(object)) {
                com.intellij.openapi.progress.ProgressManager.getInstance().run(
                    new com.intellij.openapi.progress.Task.Modal(toolboxProject.getProject(), "Loading Metadata", false) {
                        /**
                         * Fetches the selected object's fields from Vault while showing an
                         * indeterminate progress indicator.
                         *
                         * @param indicator the progress indicator for the modal task
                         */
                        @Override
                        public void run(@org.jetbrains.annotations.NotNull com.intellij.openapi.progress.ProgressIndicator indicator) {
                            indicator.setIndeterminate(true);
                            indicator.setText("Retrieving metadata for " + object);
                            metadataService.ensureObjectFieldsLoadedSync(object);
                        }
                    }
                );
                refreshFieldDependentCombos();
                return;
            }

            List<FieldMeta> fields = new ArrayList<>(index.fieldsFor(object));
            fields.sort((first, second) -> first.getName().compareToIgnoreCase(second.getName()));
            for (FieldMeta field : fields) {
                String name = field.getName();
                String type = field.getType() != null ? field.getType() : "";
                currentFields.add(name);
                fieldTypes.put(name, type);
                String label = type.isEmpty() ? name : name + "  (" + type + ")";
                boolean checked = sameObject ? previouslyChecked.contains(name) : name.equals("id") || name.equals("name__v");
                fieldList.addItem(name, label, checked);
            }

            if (includeRelatedCheckbox.isSelected()) {
                addRelatedFields(index, object, previouslyChecked);
            }
            addSubqueries(index, object);
            loadedFieldsObject = object;
            refreshFieldDependentCombos();
        } finally {

            fieldList.setModel(fieldList.getModel());
            fieldList.revalidate();
            fieldList.repaint();
            subqueryList.setModel(subqueryList.getModel());
            subqueryList.revalidate();
            subqueryList.repaint();
        }
    }

    /**
     * Adds one level of {@code relationship.field} lookups for the object's outbound
     * relationships, which point to a single record. Inbound relationships point to many
     * records and are offered as subqueries instead, because Vault rejects a lookup on them.
     * Referenced-object fields are lazily fetched; entries appear once they load (the
     * dialog repopulates via the metadata change listener).
     *
     * @param index             the metadata index to read relationships and fields from
     * @param object            the name of the object whose relationships are expanded
     * @param previouslyChecked the field names to keep checked
     */
    private void addRelatedFields(MetadataIndex index, String object, Set<String> previouslyChecked) {
        List<RelationshipMeta> relationships = new ArrayList<>(index.relationshipsFor(object));
        relationships.sort((first, second) -> first.getName().compareToIgnoreCase(second.getName()));
        for (RelationshipMeta relationship : relationships) {
            String referenced = relationship.getReferencedObject();
            if (referenced == null || referenced.isEmpty() || !RelationshipDirection.isOutbound(relationship)) {
                continue;
            }
            if (!index.fieldsLoaded(referenced)) {
                metadataService.ensureObjectFieldsLoaded(referenced);
                continue;
            }
            List<FieldMeta> relatedFields = new ArrayList<>(index.fieldsFor(referenced));
            relatedFields.sort((first, second) -> first.getName().compareToIgnoreCase(second.getName()));
            for (FieldMeta field : relatedFields) {
                String dotted = relationship.getName() + "." + field.getName();
                String type = field.getType() != null ? field.getType() : "";
                currentFields.add(dotted);
                fieldTypes.put(dotted, type);
                fieldList.addItem(dotted, dotted + (type.isEmpty() ? "" : "  (" + type + ")"), previouslyChecked.contains(dotted));
            }
        }
    }

    /**
     * Lists the object's inbound relationships in the subquery list, sorted by name and
     * labelled with their relationship labels, keeping the ones the user checked.
     *
     * @param index  the metadata index to read relationships from
     * @param object the name of the queried object
     */
    private void addSubqueries(MetadataIndex index, String object) {
        List<RelationshipMeta> relationships = new ArrayList<>(index.relationshipsFor(object));
        relationships.sort((first, second) -> first.getName().compareToIgnoreCase(second.getName()));
        for (RelationshipMeta relationship : relationships) {
            if (!RelationshipDirection.isInbound(relationship)) {
                continue;
            }
            String name = relationship.getName();
            String label = relationship.getLabel();
            currentSubqueries.add(name);
            subqueryList.addItem(name, label == null || label.isEmpty() ? name : name + "  (" + label + ")",
                    checkedSubqueries.contains(name));
        }
        checkedSubqueries.retainAll(currentSubqueries);
    }

    /**
     * Updates the conditions field editor and the order-by dropdown to the current
     * fields. The order-by dropdown starts with an empty entry meaning no ordering.
     */
    private void refreshFieldDependentCombos() {
        fieldEditorCombo.setModel(new DefaultComboBoxModel<>(currentFields.toArray(new String[0])));

        List<String> orderOptions = new ArrayList<>();
        orderOptions.add("");
        orderOptions.addAll(currentFields);
        orderByCombo.setModel(new DefaultComboBoxModel<>(orderOptions.toArray(new String[0])));

        updateSelectAllState();
    }

    /**
     * Checks or unchecks every field in the list and refreshes the preview.
     *
     * @param selected {@code true} to check every field, {@code false} to uncheck them
     */
    private void setAllFieldsSelected(boolean selected) {
        for (int i = 0; i < currentFields.size(); i++) {
            fieldList.setItemSelected(fieldList.getItemAt(i), selected);
        }
        fieldList.repaint();
        updatePreview();
        updateSelectAllState();
    }

    /**
     * Reports whether every field in the list is checked.
     *
     * @return {@code true} when the list is non-empty and every field is checked
     */
    private boolean allFieldsSelected() {
        if (currentFields.isEmpty()) {
            return false;
        }
        for (int i = 0; i < currentFields.size(); i++) {
            if (!fieldList.isItemSelected(i)) {
                return false;
            }
        }
        return true;
    }

    /** Syncs the select-all checkbox state/label with the current field selection. */
    private void updateSelectAllState() {
        boolean all = allFieldsSelected();
        selectAllCheckbox.setEnabled(!currentFields.isEmpty());
        selectAllCheckbox.setSelected(all);
        selectAllCheckbox.setText(all ? "Deselect all" : "Select all");
    }

    /**
     * Returns the default field for a newly added condition row.
     *
     * @return the first field in the list, or an empty string when there are none
     */
    private String firstField() {
        return currentFields.isEmpty() ? "" : currentFields.get(0);
    }

    /**
     * Wraps the selected condition rows in parentheses by adding an opening parenthesis to
     * the first selected row and a closing one to the last, up to three levels deep. Commits
     * any in-progress edit first and does nothing when no row is selected.
     */
    private void groupSelectedConditions() {
        if (conditionsTable.isEditing()) {
            conditionsTable.getCellEditor().stopCellEditing();
        }
        int[] selectedRows = conditionsTable.getSelectedRows();
        if (selectedRows.length == 0) {
            return;
        }
        int firstRow = Integer.MAX_VALUE;
        int lastRow = -1;
        for (int viewRow : selectedRows) {
            int modelRow = conditionsTable.convertRowIndexToModel(viewRow);
            firstRow = Math.min(firstRow, modelRow);
            lastRow = Math.max(lastRow, modelRow);
        }
        String opening = asString(conditionsModel.getValueAt(firstRow, OPEN_GROUP_COLUMN));
        String closing = asString(conditionsModel.getValueAt(lastRow, CLOSE_GROUP_COLUMN));
        if (opening.length() >= 3 || closing.length() >= 3) {
            return;
        }
        conditionsModel.setValueAt(opening + "(", firstRow, OPEN_GROUP_COLUMN);
        conditionsModel.setValueAt(closing + ")", lastRow, CLOSE_GROUP_COLUMN);
    }

    /**
     * Removes the selected condition row, committing any in-progress edit first.
     */
    private void removeSelectedCondition() {
        int row = conditionsTable.getSelectedRow();
        if (row < 0) {
            return;
        }
        if (conditionsTable.isEditing()) {
            conditionsTable.getCellEditor().stopCellEditing();
        }
        conditionsModel.removeRow(conditionsTable.convertRowIndexToModel(row));
    }

    /**
     * Regenerates the VQL and shows it in the preview area.
     */
    private void updatePreview() {
        preview.setText(generateVql());
    }

    /**
     * Builds the VQL statement from the selected object, checked fields (defaulting to
     * {@code id}), checked subqueries, filter conditions with their groups, and ordering.
     *
     * @return the VQL statement, or an empty string when no valid object is selected
     */
    private String generateVql() {
        String object = selectedObjectName();
        if (object == null) {
            return "";
        }

        List<String> selected = selectedFields();
        if (selected.isEmpty()) {
            selected.add("id");
        }
        for (String relationship : currentSubqueries) {
            if (checkedSubqueries.contains(relationship)) {
                selected.add("(SELECT " + SUBQUERY_FIELDS + " FROM " + relationship + ")");
            }
        }

        StringBuilder query = new StringBuilder("SELECT ");
        query.append(String.join(", ", selected)).append(" FROM ").append(object);

        String where = whereExpression();
        if (!where.isEmpty()) {
            query.append(" WHERE ").append(where);
        }

        Object orderField = orderByCombo.getSelectedItem();
        if (orderField instanceof String orderFieldName && !orderFieldName.isEmpty()) {
            query.append(" ORDER BY ").append(orderFieldName).append(' ').append(orderDirectionCombo.getSelectedItem());
        }
        return query.toString();
    }

    /**
     * Collects the checked fields in display order.
     *
     * @return a new mutable list of the checked field names
     */
    private List<String> selectedFields() {
        List<String> selected = new ArrayList<>();
        for (int i = 0; i < currentFields.size(); i++) {
            if (fieldList.isItemSelected(i)) {
                selected.add(currentFields.get(i));
            }
        }
        return selected;
    }

    /**
     * Tells whether a conditions row has both a field and an operator, so it becomes part of
     * the {@code WHERE} clause.
     *
     * @param row the model row
     * @return {@code true} when the row is used in the query
     */
    private boolean isCompleteCondition(int row) {
        return !asString(conditionsModel.getValueAt(row, FIELD_COLUMN)).isEmpty()
                && !asString(conditionsModel.getValueAt(row, OPERATOR_COLUMN)).isEmpty();
    }

    /**
     * Tells whether the group parentheses of the used conditions match: no group closes
     * before it opens, and every opened group is closed by the last condition.
     *
     * @param openGroups  the opening parentheses of each used condition, in order
     * @param closeGroups the closing parentheses of each used condition, in order
     * @return {@code true} when the parentheses are balanced
     */
    static boolean groupsBalanced(List<String> openGroups, List<String> closeGroups) {
        int depth = 0;
        for (int row = 0; row < openGroups.size(); row++) {
            depth += countParentheses(openGroups.get(row), '(');
            depth -= countParentheses(closeGroups.get(row), ')');
            if (depth < 0) {
                return false;
            }
        }
        return depth == 0;
    }

    /**
     * Counts one kind of parenthesis in a group cell.
     *
     * @param groupCell   the text of an opening or closing group cell, may be {@code null}
     * @param parenthesis the parenthesis character to count
     * @return how many times the parenthesis occurs
     */
    private static int countParentheses(String groupCell, char parenthesis) {
        if (groupCell == null) {
            return 0;
        }
        int count = 0;
        for (int index = 0; index < groupCell.length(); index++) {
            if (groupCell.charAt(index) == parenthesis) {
                count++;
            }
        }
        return count;
    }

    /**
     * Builds the {@code WHERE} expression, joining conditions with each row's AND/OR
     * connector and wrapping them in the row's opening and closing group parentheses, so
     * {@code A AND (B OR C)} keeps its grouping.
     *
     * @return the combined condition expression, or an empty string when there are no conditions
     */
    private String whereExpression() {
        StringBuilder where = new StringBuilder();
        boolean first = true;
        for (int r = 0; r < conditionsModel.getRowCount(); r++) {
            String connector = asString(conditionsModel.getValueAt(r, CONNECTOR_COLUMN));
            String field = asString(conditionsModel.getValueAt(r, FIELD_COLUMN));
            String operator = asString(conditionsModel.getValueAt(r, OPERATOR_COLUMN));
            String value = asString(conditionsModel.getValueAt(r, VALUE_COLUMN));
            if (field.isEmpty() || operator.isEmpty()) {
                continue;
            }
            String clause = asString(conditionsModel.getValueAt(r, OPEN_GROUP_COLUMN))
                    + buildClause(field, operator, value)
                    + asString(conditionsModel.getValueAt(r, CLOSE_GROUP_COLUMN));
            if (first) {
                where.append(clause);
                first = false;
            } else {
                where.append(' ').append(connector.isEmpty() ? "AND" : connector).append(' ').append(clause);
            }
        }
        return where.toString();
    }

    /**
     * Builds one condition, quoting the value according to the field's data type. Null
     * checks take no value, {@code IN} and {@code CONTAINS} take a comma-separated list or
     * a subquery (see {@link #membershipCondition}), {@code BETWEEN} takes two values, and
     * {@code LIKE} always quotes its value as a string.
     *
     * @param field    the field the condition applies to
     * @param operator the comparison operator
     * @param value    the raw value typed in the conditions table
     * @return the VQL condition
     */
    private String buildClause(String field, String operator, String value) {
        String type = fieldTypes.getOrDefault(field, "");
        switch (operator) {
            case IS_NULL_OPERATOR:
                return field + " = null";
            case IS_NOT_NULL_OPERATOR:
                return field + " != null";
            case "IN":
            case "CONTAINS":
                return membershipCondition(field, value, type);
            case "BETWEEN":
                return field + " BETWEEN " + betweenValues(value, type);
            case "LIKE":
                return field + " LIKE " + quote(value, "String");
            default:
                return field + " " + operator + " " + quote(value, type);
        }
    }

    /**
     * Builds a condition that matches a field against several values. VQL only allows
     * {@code IN} with a subquery, such as {@code id IN (SELECT id FROM approved_countries__cr)},
     * which filters by related records; a list of values needs {@code CONTAINS}. So a value
     * that is a subquery, with or without its parentheses, becomes {@code IN} and anything
     * else becomes {@code CONTAINS} with each item quoted for the field's type, whichever of
     * the two operators was picked. Commas inside quoted items, as in {@code 'Smith, John'},
     * do not split them.
     *
     * @param field the field the condition applies to
     * @param value the value typed in the conditions table
     * @param type  the data type of the field being compared
     * @return the {@code IN} or {@code CONTAINS} condition
     */
    static String membershipCondition(String field, String value, String type) {
        String inner = value.trim();
        if (inner.startsWith("(") && VqlText.matchingCloseParenthesis(inner, 0) == inner.length() - 1) {
            inner = inner.substring(1, inner.length() - 1).trim();
        }
        if (VqlText.startsWithSelect(inner)) {
            return field + " IN (" + inner + ")";
        }
        return field + " CONTAINS (" + quoteList(inner, type) + ")";
    }

    /**
     * Formats the two bounds of a {@code BETWEEN} condition, quoted for the field's type.
     *
     * @param value the value typed in the conditions table, such as {@code 1, 10}
     * @param type  the data type of the field being compared
     * @return the bounds joined with {@code AND}, or the whole value quoted when it is not two values
     */
    static String betweenValues(String value, String type) {
        List<String> bounds = betweenBounds(value);
        if (bounds == null) {
            return quote(value, type);
        }
        return quote(bounds.get(0), type) + " AND " + quote(bounds.get(1), type);
    }

    /**
     * Splits a {@code BETWEEN} value into its two bounds, separated by a comma or the word
     * {@code AND} outside quotes.
     *
     * @param value the value typed in the conditions table
     * @return the lower and upper bound, or {@code null} when the value is not exactly two values
     */
    static List<String> betweenBounds(String value) {
        List<String> parts = VqlText.splitTopLevel(value, ',');
        if (parts.size() != 2) {
            int and = VqlText.indexOfTopLevelWord(value, "and", 0);
            if (parts.size() != 1 || and < 0) {
                return null;
            }
            parts = List.of(value.substring(0, and), value.substring(and + "and".length()));
        }
        String lower = parts.get(0).trim();
        String upper = parts.get(1).trim();
        return lower.isEmpty() || upper.isEmpty() ? null : List.of(lower, upper);
    }

    /**
     * Quotes each non-blank item of a comma-separated value for an {@code IN} list.
     *
     * @param value the comma-separated values typed in the conditions table
     * @param type  the data type of the field being compared
     * @return the quoted items joined with commas
     */
    private static String quoteList(String value, String type) {
        List<String> parts = new ArrayList<>();
        for (String item : VqlText.splitTopLevel(value, ',')) {
            String trimmed = item.trim();
            if (!trimmed.isEmpty()) {
                parts.add(quote(trimmed, type));
            }
        }
        return String.join(", ", parts);
    }

    /**
     * Formats a value as a VQL literal. A value that is already one complete string literal,
     * such as {@code 'Tom\'s'}, numbers, and booleans are left as typed (booleans
     * lowercased). Anything else is wrapped in single quotes with its quotes escaped; a value
     * typed with surrounding quotes but an unescaped quote inside, such as {@code 'Tom's'},
     * keeps its surrounding quotes and has only the inner quote escaped.
     *
     * @param value the raw value
     * @param type  the data type of the field being compared
     * @return the VQL literal, or {@code ''} for a blank value
     */
    static String quote(String value, String type) {
        String trimmedValue = value.trim();
        if (trimmedValue.isEmpty()) {
            return "''";
        }
        if (VqlText.isStringLiteral(trimmedValue)) {
            return trimmedValue;
        }
        if (trimmedValue.length() >= 2 && trimmedValue.startsWith("'") && trimmedValue.endsWith("'")) {
            return "'" + escapeQuotes(trimmedValue.substring(1, trimmedValue.length() - 1)) + "'";
        }
        if ("Number".equalsIgnoreCase(type)) {
            return trimmedValue;
        }
        if ("Boolean".equalsIgnoreCase(type)) {
            return trimmedValue.toLowerCase();
        }
        return "'" + escapeQuotes(trimmedValue) + "'";
    }

    /** The characters VQL accepts after a backslash in a string literal. */
    private static final String ESCAPABLE_CHARACTERS = "\\'\"%*ntr";

    /**
     * Escapes text that goes inside a VQL string literal. Single quotes become {@code \'}.
     * Escapes VQL already understands are kept as typed: a doubled quote {@code ''} and a
     * backslash before {@code \ ' " % * n t r}, such as {@code \%} for a literal percent
     * sign. Any other backslash, such as the one in {@code C:\data}, is doubled, since
     * Vault rejects a backslash that does not start an escape sequence.
     *
     * @param text the literal's content
     * @return the content safe to wrap in single quotes
     */
    static String escapeQuotes(String text) {
        StringBuilder escaped = new StringBuilder(text.length() + 4);
        int index = 0;
        while (index < text.length()) {
            char character = text.charAt(index);
            char following = index + 1 < text.length() ? text.charAt(index + 1) : 0;
            if (character == '\\' && following != 0 && ESCAPABLE_CHARACTERS.indexOf(following) >= 0) {
                escaped.append(character).append(following);
                index += 2;
            } else if (character == '\\') {
                escaped.append("\\\\");
                index++;
            } else if (character == '\'' && following == '\'') {
                escaped.append("''");
                index += 2;
            } else if (character == '\'') {
                escaped.append("\\'");
                index++;
            } else {
                escaped.append(character);
                index++;
            }
        }
        return escaped.toString();
    }

    /**
     * Converts a table cell value to trimmed text.
     *
     * @param value the cell value, possibly {@code null}
     * @return the trimmed text, or an empty string for {@code null}
     */
    private static String asString(Object value) {
        return value == null ? "" : value.toString().trim();
    }
}
