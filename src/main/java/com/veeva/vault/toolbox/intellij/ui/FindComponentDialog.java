package com.veeva.vault.toolbox.intellij.ui;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.ui.SearchTextField;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBList;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.util.ui.FormBuilder;
import com.veeva.vault.toolbox.intellij.project.ToolboxProject;
import com.veeva.vault.vapil.api.model.metadata.VaultObjectField;
import com.veeva.vault.vapil.api.model.response.MetaDataObjectResponse;
import com.veeva.vault.vapil.api.model.response.QueryResponse;
import com.veeva.vault.vapil.api.request.MetaDataRequest;
import com.veeva.vault.vapil.api.request.QueryRequest;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * A dialog for searching and selecting Vault components, such as Objects or Fields.
 * Provides a filtered list view with a search field for quick navigation. The components are read from
 * Vault on a pooled thread, so a slow Vault doesn't freeze the IDE; the list says it is loading until they
 * arrive, and says so if Vault couldn't return them.
 */
public class FindComponentDialog extends DialogWrapper {
    private final ToolboxProject toolboxProject;
    private final String type;
    private final String parentObject;
    private final String initialValue;
    private JBList<ComponentItem> itemList;
    private DefaultListModel<ComponentItem> listModel;
    private SearchTextField searchTextField;
    private JBLabel statusLabel;
    private final List<ComponentItem> allItems = new ArrayList<>();
    private String selectedValue;

    /**
     * Initializes the component search dialog and starts loading the components from Vault.
     *
     * @param toolboxProject The toolbox project context.
     * @param type           The type of component to find (e.g., "Object" or "Field").
     * @param parentObject   The parent object context, required if searching for fields.
     * @param initialValue   The value to pre-select in the list.
     */
    public FindComponentDialog(ToolboxProject toolboxProject, String type, @Nullable String parentObject, @Nullable String initialValue) {
        super(toolboxProject.getProject());
        this.toolboxProject = toolboxProject;
        this.type = type;
        this.parentObject = parentObject;
        this.initialValue = initialValue;
        init();
        setTitle("Find " + type);
        loadData();
    }

    /**
     * Signs in on the UI thread if needed, then reads the components from Vault on a pooled thread and shows
     * them once they arrive. Does nothing more when the user cancels the sign-in.
     */
    private void loadData() {
        if (!toolboxProject.prepareRequest()) {
            statusLabel.setText("Not signed in to Vault");
            return;
        }
        statusLabel.setText("Loading");
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            List<ComponentItem> loadedItems = null;
            try {
                loadedItems = fetchItems();
            } finally {
                List<ComponentItem> result = loadedItems;
                ApplicationManager.getApplication().invokeLater(() -> showItems(result), ModalityState.any());
            }
        });
    }

    /**
     * Reads the components of the configured type from Vault. Runs on a pooled thread.
     *
     * @return the components, or {@code null} if Vault couldn't return them
     */
    private @Nullable List<ComponentItem> fetchItems() {
        if ("Object".equals(type)) {
            return fetchObjects();
        }
        if ("Field".equals(type) && parentObject != null) {
            return fetchUniqueFields();
        }
        return new ArrayList<>();
    }

    /**
     * Queries every Object component in the Vault, following the result pages until the last one.
     *
     * @return the objects in name order, or {@code null} if a page failed
     */
    private @Nullable List<ComponentItem> fetchObjects() {
        List<ComponentItem> objects = new ArrayList<>();
        QueryRequest request = toolboxProject.getVaultClient().newRequest(QueryRequest.class);
        QueryResponse response = request.query("SELECT component_name__v, name__v FROM vault_component__v WHERE component_type__v = 'Object' ORDER by component_name__v");
        while (true) {
            if (response == null || response.isFailure()) {
                return null;
            }
            if (response.getData() != null) {
                for (QueryResponse.QueryResult result : response.getData()) {
                    String componentName = result.getString("component_name__v");
                    String label = result.getString("name__v");
                    objects.add(new ComponentItem(componentName, componentName + " (" + label + ")"));
                }
            }
            QueryResponse.ResponseDetails details = response.getResponseDetails();
            String nextPage = details != null ? details.getNextPage() : null;
            if (nextPage == null) {
                return objects;
            }
            response = request.queryByPage(nextPage);
        }
    }

    /**
     * Reads the unique fields of the parent object, the only fields that can identify a record.
     *
     * @return the unique fields in name order, or {@code null} if Vault couldn't return the object metadata
     */
    private @Nullable List<ComponentItem> fetchUniqueFields() {
        MetaDataObjectResponse response = toolboxProject.getVaultClient().newRequest(MetaDataRequest.class)
                .retrieveObjectMetadata(parentObject);
        if (response == null || response.isFailure() || response.getObject() == null) {
            return null;
        }
        List<ComponentItem> uniqueFields = new ArrayList<>();
        List<VaultObjectField> fields = response.getObject().getFields();
        if (fields == null) {
            return uniqueFields;
        }
        List<VaultObjectField> sortedFields = new ArrayList<>(fields);
        sortedFields.sort(Comparator.comparing(VaultObjectField::getName, Comparator.nullsLast(Comparator.naturalOrder())));
        for (VaultObjectField field : sortedFields) {
            if (Boolean.TRUE.equals(field.getUnique())) {
                uniqueFields.add(new ComponentItem(field.getName(), field.getName()));
            }
        }
        return uniqueFields;
    }

    /**
     * Shows the loaded components, or a failure message, unless the dialog was closed in the meantime.
     *
     * @param loadedItems the components, or {@code null} if Vault couldn't return them
     */
    private void showItems(@Nullable List<ComponentItem> loadedItems) {
        if (isDisposed()) {
            return;
        }
        allItems.clear();
        if (loadedItems == null) {
            statusLabel.setText("Vault couldn't return the " + type.toLowerCase() + " list");
            filterData();
            return;
        }
        allItems.addAll(loadedItems);
        statusLabel.setText(loadedItems.isEmpty() ? "No matching components found" : " ");
        filterData();
    }

    /**
     * Filters the displayed list based on the text entered in the search field.
     */
    private void filterData() {
        String filter = searchTextField.getText().toLowerCase();
        listModel.clear();

        ComponentItem preselectedItem = null;
        for (ComponentItem item : allItems) {
            if (item.getLabel().toLowerCase().contains(filter)) {
                listModel.addElement(item);
                if (initialValue != null && initialValue.equals(item.getValue())) {
                    preselectedItem = item;
                }
            }
        }

        if (preselectedItem != null) {
            itemList.setSelectedValue(preselectedItem, true);
        } else {
            itemList.clearSelection();
        }
    }

    /**
     * Builds the search field, the loading status and the component list.
     *
     * @return the dialog content
     */
    @Override
    protected @Nullable JComponent createCenterPanel() {
        searchTextField = new SearchTextField();
        searchTextField.addDocumentListener(new DocumentListener() {
            /**
             * Refilters the list when text is typed.
             *
             * @param event the document change
             */
            @Override
            public void insertUpdate(DocumentEvent event) {
                filterData();
            }

            /**
             * Refilters the list when text is deleted.
             *
             * @param event the document change
             */
            @Override
            public void removeUpdate(DocumentEvent event) {
                filterData();
            }

            /**
             * Refilters the list when the text attributes change.
             *
             * @param event the document change
             */
            @Override
            public void changedUpdate(DocumentEvent event) {
                filterData();
            }
        });

        listModel = new DefaultListModel<>();
        itemList = new JBList<>(listModel);
        itemList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        statusLabel = new JBLabel(" ");

        JBScrollPane scrollPane = new JBScrollPane(itemList);

        JPanel panel = FormBuilder.createFormBuilder()
                .addComponent(new JBLabel("Search:"))
                .addComponent(searchTextField)
                .addComponent(new JBLabel("Select " + type + ":"))
                .addComponentFillVertically(scrollPane, 0)
                .addComponent(statusLabel)
                .getPanel();

        panel.setPreferredSize(new Dimension(400, 300));
        return panel;
    }

    /**
     * Remembers the selected component before closing the dialog.
     */
    @Override
    protected void doOKAction() {
        ComponentItem selected = itemList.getSelectedValue();
        if (selected != null) {
            selectedValue = selected.getValue();
        }
        super.doOKAction();
    }

    /**
     * @return The technical value of the selected component.
     */
    public String getSelectedValue() {
        return selectedValue;
    }

    /**
     * Data class for components displayed in the search list.
     */
    private static class ComponentItem {
        private final String value;
        private final String label;

        /**
         * Creates a list entry.
         *
         * @param value the component name written into the form when selected
         * @param label the text shown in the list
         */
        ComponentItem(String value, String label) {
            this.value = value;
            this.label = label;
        }

        /**
         * @return the component name written into the form when selected
         */
        String getValue() {
            return value;
        }

        /**
         * @return the text shown in the list
         */
        String getLabel() {
            return label;
        }

        /**
         * @return the text shown in the list
         */
        @Override
        public String toString() {
            return label;
        }
    }
}
