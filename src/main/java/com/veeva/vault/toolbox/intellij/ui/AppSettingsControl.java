package com.veeva.vault.toolbox.intellij.ui;

import com.intellij.openapi.ui.Messages;
import com.intellij.icons.AllIcons;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.options.ShowSettingsUtil;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.ui.TitledSeparator;
import com.intellij.ui.components.*;
import com.intellij.util.ui.FormBuilder;
import com.intellij.util.ui.JBUI;
import com.veeva.vault.toolbox.core.models.VpkBuildManifest;
import com.intellij.ui.JBColor;
import com.veeva.vault.toolbox.core.auth.ApiAccessTokens;
import com.veeva.vault.toolbox.intellij.credentials.VaultCredentialManager;
import com.veeva.vault.toolbox.intellij.project.ToolboxProject;
import com.veeva.vault.toolbox.intellij.settings.SavedCredential;
import com.veeva.vault.toolbox.intellij.settings.Vault;
import com.intellij.ui.table.JBTable;
import javax.swing.*;
import javax.swing.event.RowSorterEvent;
import javax.swing.event.RowSorterListener;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableRowSorter;
import java.awt.*;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import com.intellij.openapi.util.text.StringUtil;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Provides the UI control for managing application settings within the Vault Toolbox plugin.
 * This class builds and manages the panel displayed in the settings dialog.
 */
public class AppSettingsControl {

    private final JPanel mainPanel;
    private final JBCheckBox autoConnectField = new JBCheckBox("Auto Connect to Vault");
    private final JBTextField vaultDnsField = new JBTextField();
    private final JBTextField usernameField = new JBTextField();
    private final JBTextField csvMaxRowsField = new JBTextField(6);
    private final JBCheckBox openLogsInDesktopField = new JBCheckBox("Automatically open analyzed logs in Desktop");
    private final JComboBox<VpkBuildManifest.Format> defaultVpkFormatField = new JComboBox<>(VpkBuildManifest.Format.values());
    private final JSpinner connectionTimeoutField = new JSpinner(new SpinnerNumberModel(15, 1, 300, 1));
    private final JBRadioButton basicAuthField = new JBRadioButton("Basic");
    private final JBRadioButton sessionIdField = new JBRadioButton("Session");
    private final JBRadioButton apiTokenField = new JBRadioButton("API Token");
    private final JBPanel authenticationTypePanel = new JBPanel();
    private final ButtonGroup authGroup = new ButtonGroup();
    private final JBCheckBox allowAllCertificatesField = new JBCheckBox("Allow All Certificates");
    private final JBCheckBox enableSdkInspectionsField = new JBCheckBox("Vault Java SDK Code Inspections");

    private final List<SavedCredential> credentials = new ArrayList<>();
    private final List<String> pendingSecretDeletionIds = new ArrayList<>();
    private final Map<String, PendingSecret> pendingSecrets = new HashMap<>();
    private final CredentialTableModel tableModel = new CredentialTableModel();
    private final JBTable credentialsTable = new JBTable(tableModel);

    private static final int PAGE_SIZE = 10;
    private int currentPage = 0;
    private JButton previousPageButton;
    private JButton nextPageButton;
    private JLabel pageLabel;

    private int sortColumn = -1;
    private boolean sortAscending = true;
    private boolean sortingInProgress = false;

    /**
     * Constructs the AppSettingsControl and initializes the UI components.
     */
    public AppSettingsControl() {
        authGroup.add(basicAuthField);
        authGroup.add(sessionIdField);
        authGroup.add(apiTokenField);

        authenticationTypePanel.setLayout(new GridLayout(1, 3));
        authenticationTypePanel.add(basicAuthField);
        authenticationTypePanel.add(sessionIdField);
        authenticationTypePanel.add(apiTokenField);

        basicAuthField.addActionListener(event -> changeAuthenticationType());
        sessionIdField.addActionListener(event -> changeAuthenticationType());
        apiTokenField.addActionListener(event -> changeAuthenticationType());

        JPanel southWrapper = new JPanel(new BorderLayout(0, 0));
        southWrapper.add(buildFileViewerSection(), BorderLayout.NORTH);
        JPanel lowerSections = new JPanel(new BorderLayout(0, 0));
        lowerSections.add(buildPackagesSection(), BorderLayout.NORTH);
        lowerSections.add(buildCodeAnalysisSection(), BorderLayout.CENTER);
        southWrapper.add(lowerSections, BorderLayout.CENTER);

        mainPanel = new JPanel(new BorderLayout(0, 0));
        mainPanel.add(buildAuthenticationSection(), BorderLayout.CENTER);
        mainPanel.add(southWrapper, BorderLayout.SOUTH);
    }

    /**
     * Builds the Authentication section containing connection settings and saved credentials.
     *
     * @return the authentication section panel
     */
    private JPanel buildAuthenticationSection() {
        JPanel form = FormBuilder.createFormBuilder()
                .addComponent(autoConnectField, 1)
                .addComponent(allowAllCertificatesField, 1)
                .addLabeledComponent(new JBLabel("Default Vault DNS"), vaultDnsField, 1, false)
                .addLabeledComponent(new JBLabel("Default Authentication Type"), authenticationTypePanel)
                .addLabeledComponent(new JBLabel("Default Username"), usernameField, 1, false)
                .addLabeledComponent(new JBLabel("Connection Timeout (seconds)"), connectionTimeoutField, 1, false)
                .getPanel();

        credentialsTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        credentialsTable.getEmptyText().setText("No saved credentials. Click Add to save one");
        credentialsTable.setAutoResizeMode(JTable.AUTO_RESIZE_ALL_COLUMNS);
        credentialsTable.getColumnModel().getColumn(0).setPreferredWidth(60);
        credentialsTable.getColumnModel().getColumn(0).setMaxWidth(60);
        credentialsTable.getColumnModel().getColumn(4).setPreferredWidth(80);
        credentialsTable.getColumnModel().getColumn(4).setMaxWidth(80);
        credentialsTable.getColumnModel().getColumn(5).setPreferredWidth(110);
        credentialsTable.getColumnModel().getColumn(5).setCellRenderer(new TokenExpirationRenderer());
        credentialsTable.setRowHeight(credentialsTable.getRowHeight() + 4);

        credentialsTable.setAutoCreateRowSorter(true);
        if (credentialsTable.getRowSorter() instanceof TableRowSorter<?> tableRowSorter) {
            tableRowSorter.setComparator(5, Comparator.comparing(TokenExpirationCell::sortKey));
        }
        credentialsTable.getRowSorter().addRowSorterListener(new RowSorterListener() {
            /**
             * Re-sorts the full credential list (not just the visible page) when the user
             * changes the table's sort order, then returns to the first page.
             *
             * @param event the row sorter event
             */
            @Override
            public void sorterChanged(RowSorterEvent event) {
                if (event.getType() != RowSorterEvent.Type.SORT_ORDER_CHANGED || sortingInProgress) return;
                List<? extends RowSorter.SortKey> sortKeys = credentialsTable.getRowSorter().getSortKeys();
                if (!sortKeys.isEmpty()) {
                    RowSorter.SortKey primarySortKey = sortKeys.get(0);
                    sortColumn = primarySortKey.getColumn();
                    sortAscending = primarySortKey.getSortOrder() == SortOrder.ASCENDING;
                } else {
                    sortColumn = -1;
                }
                sortingInProgress = true;
                currentPage = 0;
                sortCredentials();
                refreshPage();
                sortingInProgress = false;
            }
        });

        JScrollPane scrollPane = new JScrollPane(credentialsTable);
        scrollPane.setPreferredSize(new Dimension(-1, 150));

        JButton addButton = new JButton("Add");
        JButton editButton = new JButton("Edit");
        JButton removeButton = new JButton("Remove");
        JButton setDefaultButton = new JButton("Set as Default");

        editButton.setEnabled(false);
        removeButton.setEnabled(false);
        setDefaultButton.setEnabled(false);

        credentialsTable.getSelectionModel().addListSelectionListener(event -> {
            boolean selected = credentialsTable.getSelectedRow() >= 0;
            editButton.setEnabled(selected);
            removeButton.setEnabled(selected);
            setDefaultButton.setEnabled(selected);
        });

        addButton.addActionListener(event -> onAddCredential());
        editButton.addActionListener(event -> onEditCredential());
        removeButton.addActionListener(event -> onRemoveCredential());
        setDefaultButton.addActionListener(event -> onSetDefault());

        JPanel buttonPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        buttonPanel.add(addButton);
        buttonPanel.add(editButton);
        buttonPanel.add(removeButton);
        buttonPanel.add(Box.createHorizontalStrut(8));
        buttonPanel.add(setDefaultButton);

        previousPageButton = new JButton(AllIcons.Actions.Back);
        nextPageButton = new JButton(AllIcons.Actions.Forward);
        pageLabel = new JLabel("1 / 1", SwingConstants.CENTER);
        previousPageButton.setMargin(JBUI.emptyInsets());
        nextPageButton.setMargin(JBUI.emptyInsets());
        previousPageButton.addActionListener(event -> { currentPage--; refreshPage(); });
        nextPageButton.addActionListener(event -> { currentPage++; refreshPage(); });

        JPanel pagePanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 4, 2));
        pagePanel.add(previousPageButton);
        pagePanel.add(pageLabel);
        pagePanel.add(nextPageButton);

        JPanel tableButtons = new JPanel(new BorderLayout(0, 2));
        tableButtons.add(pagePanel, BorderLayout.NORTH);
        tableButtons.add(buttonPanel, BorderLayout.SOUTH);

        JPanel northPanel = new JPanel(new BorderLayout(0, 6));
        northPanel.add(new TitledSeparator("Authentication"), BorderLayout.NORTH);
        northPanel.add(form, BorderLayout.CENTER);

        JPanel section = new JPanel(new BorderLayout(0, 6));
        section.add(northPanel, BorderLayout.NORTH);
        section.add(scrollPane, BorderLayout.CENTER);
        section.add(tableButtons, BorderLayout.SOUTH);
        return section;
    }

    /**
     * Builds the Deployment Packages section with the default VPK format.
     *
     * @return the Deployment Packages section panel
     */
    private JPanel buildPackagesSection() {
        JPanel comboWrapper = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        comboWrapper.add(defaultVpkFormatField);
        JPanel form = FormBuilder.createFormBuilder()
                .addLabeledComponent(PackageFormatHelp.createLabelWithHelp("Default VPK format",
                        "Applies to new packages only."), comboWrapper, 1, false)
                .getPanel();

        JPanel section = new JPanel(new BorderLayout(0, 6));
        section.setBorder(JBUI.Borders.emptyTop(8));
        section.add(new TitledSeparator("Deployment Packages"), BorderLayout.NORTH);
        section.add(form, BorderLayout.CENTER);
        return section;
    }

    /**
     * Builds the File Viewer settings section containing the maximum rows field.
     *
     * @return the File Viewer section panel
     */
    private JPanel buildFileViewerSection() {
        JPanel csvFieldWrapper = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        csvFieldWrapper.add(csvMaxRowsField);
        JPanel form = FormBuilder.createFormBuilder()
                .addLabeledComponent(new JBLabel("CSV Max Rows"), csvFieldWrapper, 1, false)
                .addComponent(openLogsInDesktopField, 1)
                .getPanel();

        JPanel section = new JPanel(new BorderLayout(0, 6));
        section.setBorder(JBUI.Borders.emptyTop(8));
        section.add(new TitledSeparator("File Viewer"), BorderLayout.NORTH);
        section.add(form, BorderLayout.CENTER);
        return section;
    }

    /**
     * Handles the action of adding a new credential.
     */
    private void onAddCredential() {
        SavedCredentialDialog dialog = new SavedCredentialDialog(mainPanel, null);
        if (!dialog.showAndGet()) return;

        SavedCredential newCredential = dialog.getCredential();
        int duplicateIndex = indexOfCredentialByLabel(newCredential.label, null);
        if (duplicateIndex >= 0) {
            int choice = Messages.showOkCancelDialog(mainPanel,
                    "A credential labeled \"" + newCredential.label + "\" already exists. Replace it with the new one?",
                    "Duplicate Credential Label", "Replace", Messages.getCancelButton(), Messages.getWarningIcon());
            if (choice != Messages.OK) return;

            SavedCredential existing = credentials.get(duplicateIndex);
            existing.vaultDNS = newCredential.vaultDNS;
            existing.username = newCredential.username;
            existing.authenticationType = newCredential.authenticationType;
            existing.isDefault = newCredential.isDefault;
            existing.apiTokenName = newCredential.apiTokenName;
            existing.apiTokenExpirationDate = newCredential.apiTokenExpirationDate;
            rememberSecret(existing, dialog.getPlaintextSecret());

            currentPage = duplicateIndex / PAGE_SIZE;
            refreshPage();
            credentialsTable.setRowSelectionInterval(duplicateIndex % PAGE_SIZE, duplicateIndex % PAGE_SIZE);
            return;
        }

        if (newCredential.isDefault) credentials.forEach(otherCredential -> otherCredential.isDefault = false);
        credentials.add(newCredential);
        rememberSecret(newCredential, dialog.getPlaintextSecret());
        currentPage = (credentials.size() - 1) / PAGE_SIZE;
        refreshPage();
        int newRow = (credentials.size() - 1) % PAGE_SIZE;
        credentialsTable.setRowSelectionInterval(newRow, newRow);
    }

    /**
     * Handles the action of editing an existing credential. The dialog edits a copy, which is applied to the
     * credential only once the edit is accepted, so declining to replace a credential with the same label
     * leaves the edited credential exactly as it was.
     */
    private void onEditCredential() {
        int tableRow = credentialsTable.getSelectedRow();
        if (tableRow < 0) return;
        int credentialIndex = toCredentialIndex(credentialsTable.convertRowIndexToModel(tableRow));
        SavedCredential credential = credentials.get(credentialIndex);
        SavedCredential editedCredential = credential.copy();
        SavedCredentialDialog dialog = new SavedCredentialDialog(mainPanel, editedCredential, unsavedSecretFor(credential));
        if (!dialog.showAndGet()) return;

        if (!editedCredential.label.equalsIgnoreCase(credential.label)) {
            int duplicateIndex = indexOfCredentialByLabel(editedCredential.label, credential);
            if (duplicateIndex >= 0) {
                int choice = Messages.showOkCancelDialog(mainPanel,
                        "A credential labeled \"" + editedCredential.label + "\" already exists. Replace it with this one?",
                        "Duplicate Credential Label", "Replace", Messages.getCancelButton(), Messages.getWarningIcon());
                if (choice != Messages.OK) {
                    return;
                }
                SavedCredential replaced = credentials.remove(duplicateIndex);
                if (duplicateIndex < credentialIndex) credentialIndex--;
                pendingSecretDeletionIds.add(replaced.id);
                pendingSecrets.remove(replaced.id);
            }
        }

        credential.copyFieldsFrom(editedCredential);
        rememberSecret(credential, dialog.getPlaintextSecret());
        if (credential.isDefault) credentials.forEach(otherCredential -> { if (otherCredential != credential) otherCredential.isDefault = false; });
        currentPage = credentialIndex / PAGE_SIZE;
        refreshPage();
        credentialsTable.setRowSelectionInterval(credentialIndex % PAGE_SIZE, credentialIndex % PAGE_SIZE);
    }

    /**
     * Keeps a secret typed in the credential dialog until the settings are applied. A blank secret keeps the
     * stored secret, as {@link VaultCredentialManager#storeSecretById} does.
     *
     * @param credential the credential the secret belongs to, with its authentication type and username
     * @param secret     the password, session ID, or API access token typed in the dialog
     */
    private void rememberSecret(SavedCredential credential, String secret) {
        if (secret == null || secret.isEmpty()) {
            return;
        }
        pendingSecrets.put(credential.id, new PendingSecret(credential.authenticationType, credential.username, secret));
    }

    /**
     * Finds the secret typed earlier for a credential and not yet stored, so editing the credential again
     * shows it instead of the stored one.
     *
     * @param credential the credential to edit
     * @return the unsaved secret, or null if there is none for the credential's authentication type
     */
    private String unsavedSecretFor(SavedCredential credential) {
        PendingSecret pendingSecret = pendingSecrets.get(credential.id);
        if (pendingSecret == null || pendingSecret.authenticationType() != credential.authenticationType) {
            return null;
        }
        return pendingSecret.secret();
    }

    /**
     * Finds the index of a credential by its label, optionally excluding a specific credential.
     *
     * @param label   The label to search for.
     * @param exclude The credential to exclude from the search, or null.
     * @return The index of the credential, or -1 if not found.
     */
    private int indexOfCredentialByLabel(String label, SavedCredential exclude) {
        for (int i = 0; i < credentials.size(); i++) {
            SavedCredential credential = credentials.get(i);
            if (credential != exclude && label.equalsIgnoreCase(credential.label)) return i;
        }
        return -1;
    }

    /**
     * Handles the action of removing a credential. The credential's stored secret is deleted only when
     * the settings are applied, so Cancel restores the credential together with its secret.
     */
    private void onRemoveCredential() {
        int tableRow = credentialsTable.getSelectedRow();
        if (tableRow < 0) return;
        SavedCredential credential = credentials.remove(toCredentialIndex(credentialsTable.convertRowIndexToModel(tableRow)));
        pendingSecretDeletionIds.add(credential.id);
        pendingSecrets.remove(credential.id);
        int totalPages = Math.max(1, (int) Math.ceil((double) credentials.size() / PAGE_SIZE));
        if (currentPage >= totalPages) currentPage = totalPages - 1;
        refreshPage();
    }

    /**
     * Handles the action of setting a credential as default.
     */
    private void onSetDefault() {
        int tableRow = credentialsTable.getSelectedRow();
        if (tableRow < 0) return;
        int defaultIndex = toCredentialIndex(credentialsTable.convertRowIndexToModel(tableRow));
        for (int i = 0; i < credentials.size(); i++) credentials.get(i).isDefault = (i == defaultIndex);
        refreshPage();
    }

    /**
     * Calculates the actual credential index from the table row index.
     *
     * @param tableRow The table row index.
     * @return The actual credential index.
     */
    private int toCredentialIndex(int tableRow) {
        return currentPage * PAGE_SIZE + tableRow;
    }

    /**
     * Refreshes the currently displayed page of credentials in the table.
     */
    private void refreshPage() {
        tableModel.setRowCount(0);
        int start = currentPage * PAGE_SIZE;
        int end = Math.min(start + PAGE_SIZE, credentials.size());
        for (int i = start; i < end; i++) tableModel.addRow(toRow(credentials.get(i)));
        TableUtils.autoResizeColumns(credentialsTable);
        updatePageControls();
    }

    /**
     * Updates the state and visibility of the pagination controls.
     */
    private void updatePageControls() {
        if (previousPageButton == null) return;
        boolean hasPaging = credentials.size() > PAGE_SIZE;
        int totalPages = hasPaging ? (int) Math.ceil((double) credentials.size() / PAGE_SIZE) : 1;
        previousPageButton.setEnabled(currentPage > 0);
        nextPageButton.setEnabled(currentPage < totalPages - 1);
        pageLabel.setText((currentPage + 1) + " / " + totalPages);
        previousPageButton.setVisible(hasPaging);
        nextPageButton.setVisible(hasPaging);
        pageLabel.setVisible(hasPaging);
    }

    /**
     * Sorts the credentials list based on the selected column and sort order.
     */
    private void sortCredentials() {
        if (sortColumn < 0) return;
        Comparator<SavedCredential> comparator = getColumnComparator(sortColumn);
        credentials.sort(sortAscending ? comparator : comparator.reversed());
    }

    /**
     * Returns a comparator for the given column index.
     *
     * @param column The column index.
     * @return The comparator for the column.
     */
    private Comparator<SavedCredential> getColumnComparator(int column) {
        switch (column) {
            case 0: return Comparator.comparing((SavedCredential credential) -> !credential.isDefault);
            case 1: return Comparator.comparing((SavedCredential credential) -> credential.label != null ? credential.label.toLowerCase() : "");
            case 2: return Comparator.comparing((SavedCredential credential) -> credential.vaultDNS != null ? credential.vaultDNS.toLowerCase() : "");
            case 3: return Comparator.comparing((SavedCredential credential) -> credential.username != null ? credential.username.toLowerCase() : "");
            case 4: return Comparator.comparing((SavedCredential credential) -> authTypeLabel(credential.authenticationType).toLowerCase());
            case 5: return Comparator.comparing((SavedCredential credential) -> TokenExpirationCell.of(credential, LocalDate.now()).sortKey());
            default: return Comparator.comparing((SavedCredential credential) -> credential.label != null ? credential.label.toLowerCase() : "");
        }
    }

    /**
     * Converts a credential object to an array of objects for the table row.
     *
     * @param credential The credential object.
     * @return The array of objects for the table row.
     */
    private static Object[] toRow(SavedCredential credential) {
        return new Object[]{credential.isDefault, credential.label, credential.vaultDNS, credential.username,
                authTypeLabel(credential.authenticationType), TokenExpirationCell.of(credential, LocalDate.now())};
    }

    /**
     * Returns a label string for the given authentication type.
     *
     * @param type The authentication type.
     * @return The label string.
     */
    private static String authTypeLabel(Vault.AuthenticationType type) {
        return (type != null ? type : Vault.AuthenticationType.BASIC).getDisplayName();
    }

    /**
     * Gets copies of the saved credentials shown in the form, so the caller can store them without
     * sharing objects that the form keeps editing.
     *
     * @return The list of saved credentials.
     */
    public List<SavedCredential> getSavedCredentials() {
        List<SavedCredential> copiedCredentials = new ArrayList<>(credentials.size());
        for (SavedCredential credential : credentials) {
            copiedCredentials.add(credential.copy());
        }
        return copiedCredentials;
    }

    /**
     * Loads copies of the saved credentials into the form, so edits change the saved state only when
     * applied. Discards the secret changes and deletions still pending from edits made before the reset.
     *
     * @param savedCredentials The list of saved credentials to set.
     */
    public void setSavedCredentials(List<SavedCredential> savedCredentials) {
        credentials.clear();
        pendingSecretDeletionIds.clear();
        pendingSecrets.clear();
        currentPage = 0;
        for (SavedCredential credential : savedCredentials) {
            credentials.add(credential.copy());
        }
        refreshPage();
    }

    /**
     * Tells whether secrets were typed in the credential dialog and not stored yet, which counts as a settings
     * change even when no other credential field changed.
     *
     * @return true if there are secrets to store on apply
     */
    public boolean hasPendingSecrets() {
        return !pendingSecrets.isEmpty();
    }

    /**
     * Stores the secrets typed in the credential dialog since the form was loaded. Called when the settings are
     * applied. Only the secrets of credentials that are still in the list are stored, and the password store is
     * updated on a pooled thread.
     */
    public void storePendingSecrets() {
        Map<String, PendingSecret> secretsToStore = new HashMap<>();
        for (SavedCredential credential : credentials) {
            PendingSecret pendingSecret = pendingSecrets.get(credential.id);
            if (pendingSecret != null) secretsToStore.put(credential.id, pendingSecret);
        }
        pendingSecrets.clear();
        if (secretsToStore.isEmpty()) return;
        ApplicationManager.getApplication().executeOnPooledThread(() ->
                secretsToStore.forEach((credentialId, pendingSecret) -> VaultCredentialManager.storeSecretById(
                        credentialId, pendingSecret.authenticationType(), pendingSecret.username(), pendingSecret.secret())));
    }

    /**
     * Deletes the stored secrets of the credentials removed or replaced since the form was loaded.
     * Called when the settings are applied. Secrets of credentials that are still in the list are
     * kept, and the password store is updated on a pooled thread.
     */
    public void deletePendingSecrets() {
        List<String> credentialIdsToDelete = new ArrayList<>();
        for (String credentialId : pendingSecretDeletionIds) {
            boolean stillSaved = credentials.stream().anyMatch(credential -> credentialId.equals(credential.id));
            if (!stillSaved) credentialIdsToDelete.add(credentialId);
        }
        pendingSecretDeletionIds.clear();
        if (credentialIdsToDelete.isEmpty()) return;
        ApplicationManager.getApplication().executeOnPooledThread(() ->
                credentialIdsToDelete.forEach(VaultCredentialManager::deleteCredentialById));
    }

    /**
     * Returns the main settings panel.
     *
     * @return The {@link JPanel} containing settings components.
     */
    public JPanel getPanel() {
        return mainPanel;
    }

    /**
     * Returns the component that should receive initial focus.
     *
     * @return The {@link JComponent} for Vault DNS.
     */
    public JComponent getPreferredFocusedComponent() {
        return vaultDnsField;
    }

    /**
     * Gets the default username.
     *
     * @return The username string.
     */
    public String getUsername() {
        return usernameField.getText();
    }

    /**
     * Sets the default username.
     *
     * @param username The username to set.
     */
    public void setUsername(String username) {
        usernameField.setText(username);
    }

    /**
     * Gets the maximum number of CSV rows to process or display.
     *
     * @return The maximum CSV rows as an integer.
     */
    public int getCsvMaxRows() {
        try {
            return Integer.parseInt(csvMaxRowsField.getText());
        } catch (NumberFormatException notANumber) {
            return 100;
        }
    }

    /**
     * Sets the maximum number of CSV rows to process or display.
     *
     * @param csvMaxRows The maximum number of rows.
     */
    public void setCsvMaxRows(int csvMaxRows) {
        csvMaxRowsField.setText(String.valueOf(csvMaxRows));
    }

    /**
     * Gets whether analyzed logs are opened automatically in the desktop application.
     *
     * @return true if logs open in the desktop application, false otherwise.
     */
    public boolean isOpenLogsInDesktop() {
        return openLogsInDesktopField.isSelected();
    }

    /**
     * Sets whether analyzed logs are opened automatically in the desktop application.
     *
     * @param openLogsInDesktop true to open logs in the desktop application, false otherwise.
     */
    public void setOpenLogsInDesktop(boolean openLogsInDesktop) {
        this.openLogsInDesktopField.setSelected(openLogsInDesktop);
    }

    /**
     * Gets the default VPK format selected for new packages.
     *
     * @return the selected default VPK format, Unordered if nothing is selected
     */
    public VpkBuildManifest.Format getDefaultVpkFormat() {
        Object selected = defaultVpkFormatField.getSelectedItem();
        return selected instanceof VpkBuildManifest.Format format ? format : VpkBuildManifest.Format.UNORDERED;
    }

    /**
     * Selects the default VPK format for new packages.
     *
     * @param format the default VPK format to show; {@code null} shows Unordered
     */
    public void setDefaultVpkFormat(VpkBuildManifest.Format format) {
        defaultVpkFormatField.setSelectedItem(format != null ? format : VpkBuildManifest.Format.UNORDERED);
    }

    /**
     * Gets the connection timeout value in seconds.
     *
     * @return The timeout in seconds.
     */
    public int getConnectionTimeout() {
        return (Integer) connectionTimeoutField.getValue();
    }

    /**
     * Sets the connection timeout value in seconds.
     *
     * @param connectionTimeout The timeout in seconds.
     */
    public void setConnectionTimeout(int connectionTimeout) {
        connectionTimeoutField.setValue(connectionTimeout);
    }

    /**
     * Gets the default Vault DNS.
     *
     * @return The Vault DNS string.
     */
    public String getVaultDns() {
        return vaultDnsField.getText();
    }

    /**
     * Sets the default Vault DNS.
     *
     * @param vaultDNS The Vault DNS to set.
     */
    public void setVaultDns(String vaultDNS) {
        vaultDnsField.setText(vaultDNS);
    }

    /**
     * Gets the auto-connect setting.
     *
     * @return true if auto-connect is enabled, false otherwise.
     */
    public boolean isAutoConnect() {
        return autoConnectField.isSelected();
    }

    /**
     * Sets the auto-connect setting.
     *
     * @param autoConnect true to enable auto-connect, false otherwise.
     */
    public void setAutoConnect(boolean autoConnect) {
        autoConnectField.setSelected(autoConnect);
    }

    /**
     * Gets whether to allow all SSL certificates.
     *
     * @return true if all certificates are allowed, false otherwise.
     */
    public boolean isAllowAllCertificates() {
        return allowAllCertificatesField.isSelected();
    }

    /**
     * Sets whether to allow all SSL certificates.
     *
     * @param allowAllCertificates true to allow, false otherwise.
     */
    public void setAllowAllCertificates(boolean allowAllCertificates) {
        allowAllCertificatesField.setSelected(allowAllCertificates);
    }

    /**
     * Gets whether the Vault Java SDK code inspections checkbox is selected.
     *
     * @return true if the SDK inspections should be enabled, false otherwise.
     */
    public boolean isSdkInspectionsEnabled() {
        return enableSdkInspectionsField.isSelected();
    }

    /**
     * Sets the Vault Java SDK code inspections checkbox.
     *
     * @param enabled true to select the checkbox, false to clear it.
     */
    public void setSdkInspectionsEnabled(boolean enabled) {
        this.enableSdkInspectionsField.setSelected(enabled);
    }

    /**
     * Gets the selected default authentication type.
     *
     * @return The selected {@link Vault.AuthenticationType}, BASIC if none is selected.
     */
    public Vault.AuthenticationType getAuthenticationType() {
        if (basicAuthField.isSelected()) {
            return Vault.AuthenticationType.BASIC;
        } else if (sessionIdField.isSelected()) {
            return Vault.AuthenticationType.SESSION_ID;
        } else if (apiTokenField.isSelected()) {
            return Vault.AuthenticationType.API_TOKEN;
        }
        return Vault.AuthenticationType.BASIC;
    }

    /**
     * Sets the authentication type and updates related UI components.
     *
     * @param authenticationType The {@link Vault.AuthenticationType} to set.
     */
    public void setAuthenticationType(Vault.AuthenticationType authenticationType) {
        if (authenticationType == null || authenticationType == Vault.AuthenticationType.BASIC) {
            basicAuthField.setSelected(true);
        } else if (authenticationType == Vault.AuthenticationType.SESSION_ID) {
            sessionIdField.setSelected(true);
        } else if (authenticationType == Vault.AuthenticationType.API_TOKEN) {
            apiTokenField.setSelected(true);
        }
        changeAuthenticationType();
    }

    /**
     * Adjusts visibility and labels of UI components based on the selected authentication type.
     */
    private void changeAuthenticationType() {
        if (basicAuthField.isSelected()) {
            usernameField.setEnabled(true);
            usernameField.setVisible(true);
        } else if (sessionIdField.isSelected() || apiTokenField.isSelected()) {
            usernameField.setEnabled(false);
            usernameField.setText("");
            usernameField.setVisible(false);
        }
    }

    /**
     * Builds the Code Analysis section, containing subcategories for code inspection tools.
     *
     * @return the Code Analysis section panel
     */
    private JPanel buildCodeAnalysisSection() {
        JPanel form = FormBuilder.createFormBuilder()
                .addComponent(buildSdkInspectionsSection(), 1)
                .getPanel();

        JPanel section = new JPanel(new BorderLayout(0, 6));
        section.setBorder(JBUI.Borders.emptyTop(8));
        section.add(new TitledSeparator("Code Analysis"), BorderLayout.NORTH);
        section.add(form, BorderLayout.CENTER);
        return section;
    }

    /**
     * Builds the Vault Java SDK Code Inspections subsection, containing a label
     * and a button that opens the IDE Inspections settings.
     *
     * @return the inspections subsection panel
     */
    private JPanel buildSdkInspectionsSection() {
        JButton configureButton = new JButton("Configure");
        configureButton.addActionListener(event -> {
            Project[] openProjects = ProjectManager.getInstance().getOpenProjects();
            Project project = openProjects.length > 0 ? openProjects[0] : null;

            ShowSettingsUtil.getInstance().showSettingsDialog(project, com.intellij.profile.codeInspection.ui.ErrorsConfigurable.class, configurable -> {
                if (configurable != null) {
                    ApplicationManager.getApplication().invokeLater(() -> {
                        try {
                            configurable.selectInspectionTool("VaultSdkFileIo");
                        } catch (Exception ignored) {

                        }
                    }, com.intellij.openapi.application.ModalityState.any());
                }
            });

            if (project != null) {
                com.intellij.codeInspection.ex.InspectionProfileImpl profile = com.intellij.profile.codeInspection.InspectionProjectProfileManager.getInstance(project).getCurrentProfile();
                com.intellij.codeInspection.ex.Tools tools = profile.getToolsOrNull("VaultSdkFileIo", project);
                if (tools != null) {
                    enableSdkInspectionsField.setSelected(tools.isEnabled());
                }
            }
        });

        JPanel section = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        section.add(enableSdkInspectionsField);
        section.add(Box.createHorizontalStrut(12));
        section.add(configureButton);
        return section;
    }

    /**
     * Read-only table model for the saved credentials table, with a Boolean "Default"
     * column followed by text columns.
     */
    private static class CredentialTableModel extends DefaultTableModel {
        static final String[] COLUMNS = {"Default", "Label", "Vault DNS", "Username", "Auth Type", "Expires"};

        /**
         * Constructs a CredentialTableModel with default columns.
         */
        CredentialTableModel() {
            super(COLUMNS, 0);
        }

        /**
         * Returns whether the cell at the specified row and column is editable.
         *
         * @param row    The row index.
         * @param column The column index.
         * @return false, as cells are not editable.
         */
        @Override
        public boolean isCellEditable(int row, int column) {
            return false;
        }

        /**
         * Returns the class of the data in the specified column.
         *
         * @param columnIndex The column index.
         * @return The class of the data.
         */
        @Override
        public Class<?> getColumnClass(int columnIndex) {
            if (columnIndex == 0) {
                return Boolean.class;
            }
            return columnIndex == 5 ? TokenExpirationCell.class : String.class;
        }
    }

    /**
     * The "Expires" cell of a saved credential: the API access token's expiration date with the time left, read
     * from the saved credential without contacting Vault. Empty for credentials that do not hold a token.
     *
     * @param text      the text shown in the cell
     * @param sortKey   orders tokens by expiration date, then tokens with an unknown date, then other credentials
     * @param attention     how urgently the token needs renewing
     * @param remainingTime the time left, such as {@code 12 days left}, shown in the tooltip; {@code null} when unknown
     */
    record TokenExpirationCell(String text, LocalDate sortKey, Attention attention, String remainingTime) {

        /** How urgently a saved token needs renewing, which sets the cell's color. */
        enum Attention {
            /** No action needed, or the credential holds no token. */
            NONE,
            /** The token expires within the renewal window. */
            RENEWAL_DUE,
            /** The token has expired. */
            EXPIRED
        }

        /**
         * Describes the token expiration of a saved credential.
         *
         * @param credential the saved credential
         * @param today      the current date
         * @return the cell
         */
        static TokenExpirationCell of(SavedCredential credential, LocalDate today) {
            if (credential.authenticationType != Vault.AuthenticationType.API_TOKEN) {
                return new TokenExpirationCell("", LocalDate.MAX, Attention.NONE, null);
            }
            LocalDate expirationDate = ToolboxProject.parseSavedExpirationDate(credential);
            if (expirationDate == null) {
                return new TokenExpirationCell("Unknown", LocalDate.MAX.minusDays(1), Attention.NONE, null);
            }
            Attention attention = ApiAccessTokens.isExpired(expirationDate, today) ? Attention.EXPIRED
                    : ApiAccessTokens.isRenewalDue(expirationDate, today) ? Attention.RENEWAL_DUE : Attention.NONE;
            return new TokenExpirationCell(expirationDate.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)),
                    expirationDate, attention, ApiAccessTokens.describeRemainingTime(expirationDate, today));
        }

        /**
         * Returns the text shown in the cell, which the table also uses for copying and searching.
         *
         * @return the cell text
         */
        @Override
        public String toString() {
            return text;
        }
    }

    /**
     * Shows the "Expires" column in orange for tokens inside the renewal window, red for expired tokens, and gray
     * for tokens with an unknown expiration date.
     */
    private static final class TokenExpirationRenderer extends DefaultTableCellRenderer {

        /**
         * Configures the cell's text, color, and tooltip.
         *
         * @param table      the table
         * @param value      the {@link TokenExpirationCell}
         * @param isSelected whether the row is selected
         * @param hasFocus   whether the cell has focus
         * @param row        the view row
         * @param column     the view column
         * @return the configured renderer
         */
        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected, boolean hasFocus,
                                                       int row, int column) {
            super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
            setToolTipText(value instanceof TokenExpirationCell cell && cell.remainingTime() != null
                    ? StringUtil.capitalize(cell.remainingTime()) : null);
            if (!(value instanceof TokenExpirationCell cell) || isSelected) {
                return this;
            }
            switch (cell.attention()) {
                case EXPIRED -> {
                    setForeground(JBColor.RED);
                    setToolTipText(StringUtil.capitalize(cell.remainingTime())
                            + ". Create a new one from the API Token sign-in tab.");
                }
                case RENEWAL_DUE -> {
                    setForeground(JBColor.ORANGE);
                    setToolTipText(StringUtil.capitalize(cell.remainingTime()) + ". Sign in to renew it.");
                }
                default -> {
                    boolean unknown = "Unknown".equals(cell.text());
                    setForeground(unknown ? JBColor.GRAY : table.getForeground());
                    if (unknown) {
                        setToolTipText("Edit the credential to add the expiration date from your Vault profile");
                    }
                }
            }
            return this;
        }
    }

    /**
     * A secret typed in the credential dialog and waiting for the settings to be applied, with what is needed to
     * pick its password store slot.
     *
     * @param authenticationType the credential's authentication type when the secret was typed
     * @param username           the credential's username when the secret was typed, used for basic authentication
     * @param secret             the password, session ID, or API access token
     */
    private record PendingSecret(Vault.AuthenticationType authenticationType, String username, String secret) {
    }
}
