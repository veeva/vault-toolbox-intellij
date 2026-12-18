package com.veeva.vault.toolbox.intellij.ui;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.ValidationInfo;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBRadioButton;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.JBUI;
import com.veeva.vault.toolbox.core.auth.ApiAccessTokens;
import com.veeva.vault.toolbox.intellij.credentials.VaultCredentialManager;
import com.veeva.vault.toolbox.intellij.settings.SavedCredential;
import com.veeva.vault.toolbox.intellij.settings.Vault;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.awt.*;
import java.time.DateTimeException;

/**
 * Dialog for adding or editing a saved credential. The dialog only changes the credential object it was given
 * and doesn't write to the password store: the caller reads the typed secret with {@link #getPlaintextSecret()}
 * and stores it when the settings are applied, so Cancel in Settings leaves the stored secret untouched.
 */
public class SavedCredentialDialog extends DialogWrapper {

    private final SavedCredential credential;
    private final boolean isNew;
    private final String unsavedSecret;

    private final JBTextField labelField = new JBTextField(25);
    private final JBTextField dnsField = new JBTextField(25);
    private final JBRadioButton basicAuthenticationButton = new JBRadioButton("Basic");
    private final JBRadioButton sessionAuthenticationButton = new JBRadioButton("Session");
    private final JBRadioButton apiTokenAuthenticationButton = new JBRadioButton("API Token");
    private final JBTextField usernameField = new JBTextField(25);
    private final JPasswordField passwordField = new JPasswordField(25);
    private final JPasswordField sessionIdField = new JPasswordField(25);
    private final JPasswordField apiTokenField = new JPasswordField(25);
    private final JBTextField apiTokenNameField = new JBTextField(25);
    private final ExpirationDateField apiTokenExpirationField = new ExpirationDateField(25);
    private final java.util.List<JComponent> basicRows = new java.util.ArrayList<>();
    private final java.util.List<JComponent> sessionRows = new java.util.ArrayList<>();
    private final java.util.List<JComponent> apiTokenRows = new java.util.ArrayList<>();
    private final JBCheckBox defaultCheckbox = new JBCheckBox("Set as default credential");

    /**
     * Constructs a dialog for adding or editing a credential.
     *
     * @param parent             the parent component
     * @param existingCredential the existing credential to edit, or null to create a new one
     */
    public SavedCredentialDialog(@Nullable Component parent, @Nullable SavedCredential existingCredential) {
        this(parent, existingCredential, null);
    }

    /**
     * Constructs a dialog for adding or editing a credential whose secret may have been changed in Settings but
     * not applied yet.
     *
     * @param parent             the parent component
     * @param existingCredential the existing credential to edit, or null to create a new one
     * @param unsavedSecret      the secret typed earlier and not yet stored, shown instead of the stored one; or
     *                           null to show the stored secret
     */
    public SavedCredentialDialog(@Nullable Component parent, @Nullable SavedCredential existingCredential,
                                 @Nullable String unsavedSecret) {
        super(parent, true);
        this.unsavedSecret = unsavedSecret;
        this.isNew = existingCredential == null;
        this.credential = isNew ? new SavedCredential() : existingCredential;
        setTitle(isNew ? "Add Credential" : "Edit Credential");
        setResizable(false);
        init();
        populateFields();
    }

    /**
     * Populates the dialog fields with the existing credential's data. The secret field shows the unsaved
     * secret when there is one, otherwise the stored secret, read on a pooled thread.
     */
    private void populateFields() {
        if (!isNew) {
            labelField.setText(credential.label);
            dnsField.setText(credential.vaultDNS);
            usernameField.setText(credential.username);
            defaultCheckbox.setSelected(credential.isDefault);
            apiTokenNameField.setText(credential.apiTokenName);
            apiTokenExpirationField.setText(credential.apiTokenExpirationDate);
            Vault.AuthenticationType authenticationType = credential.authenticationType != null
                    ? credential.authenticationType : Vault.AuthenticationType.BASIC;
            if (authenticationType == Vault.AuthenticationType.API_TOKEN) {
                apiTokenAuthenticationButton.setSelected(true);
            } else if (authenticationType == Vault.AuthenticationType.SESSION_ID) {
                sessionAuthenticationButton.setSelected(true);
            } else {
                basicAuthenticationButton.setSelected(true);
            }
            updateAuthenticationFields();

            if (unsavedSecret != null) {
                showSecret(authenticationType, unsavedSecret);
                return;
            }
            ApplicationManager.getApplication().executeOnPooledThread(() -> {
                String secret = VaultCredentialManager.getSecretById(credential.id, authenticationType);
                ApplicationManager.getApplication().invokeLater(() -> showSecret(authenticationType, secret),
                        com.intellij.openapi.application.ModalityState.any());
            });
        } else {
            basicAuthenticationButton.setSelected(true);
            updateAuthenticationFields();
        }
    }

    /**
     * Puts a secret into the field that matches the authentication type.
     *
     * @param authenticationType the authentication type the secret belongs to
     * @param secret             the password, session ID, or API access token; null leaves the field unchanged
     */
    private void showSecret(Vault.AuthenticationType authenticationType, @Nullable String secret) {
        if (secret == null) {
            return;
        }
        if (authenticationType == Vault.AuthenticationType.API_TOKEN) {
            apiTokenField.setText(secret);
        } else if (authenticationType == Vault.AuthenticationType.SESSION_ID) {
            sessionIdField.setText(secret);
        } else {
            passwordField.setText(secret);
        }
    }

    /**
     * Creates the center panel of the dialog containing the form fields.
     *
     * @return the center panel component
     */
    @Nullable
    @Override
    protected JComponent createCenterPanel() {
        ButtonGroup authenticationGroup = new ButtonGroup();
        authenticationGroup.add(basicAuthenticationButton);
        authenticationGroup.add(sessionAuthenticationButton);
        authenticationGroup.add(apiTokenAuthenticationButton);
        basicAuthenticationButton.addActionListener(event -> updateAuthenticationFields());
        sessionAuthenticationButton.addActionListener(event -> updateAuthenticationFields());
        apiTokenAuthenticationButton.addActionListener(event -> updateAuthenticationFields());

        addVisibilityToggle(passwordField);
        addVisibilityToggle(sessionIdField);
        addVisibilityToggle(apiTokenField);
        apiTokenNameField.getEmptyText().setText("Optional, as shown on your Vault user profile");
        apiTokenExpirationField.getEmptyText().setText("YYYY-MM-DD (optional)");
        apiTokenExpirationField.setFirstSelectableDaysFromToday(0);
        apiTokenExpirationField.setToolTipText("The last day the token is valid. Vault Toolbox offers to renew it when fewer than "
                + ApiAccessTokens.RENEWAL_WINDOW_DAYS + " days remain.");

        JPanel authenticationTypePanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        authenticationTypePanel.add(basicAuthenticationButton);
        authenticationTypePanel.add(Box.createHorizontalStrut(8));
        authenticationTypePanel.add(sessionAuthenticationButton);
        authenticationTypePanel.add(Box.createHorizontalStrut(8));
        authenticationTypePanel.add(apiTokenAuthenticationButton);

        JPanel panel = new JPanel(new GridBagLayout());
        panel.setBorder(JBUI.Borders.empty(10, 10, 0, 10));

        GridBagConstraints labelConstraints = new GridBagConstraints();
        labelConstraints.anchor = GridBagConstraints.WEST;
        labelConstraints.insets = JBUI.insets(4, 0, 4, 8);
        labelConstraints.gridx = 0;

        GridBagConstraints fieldConstraints = new GridBagConstraints();
        fieldConstraints.fill = GridBagConstraints.HORIZONTAL;
        fieldConstraints.weightx = 1.0;
        fieldConstraints.insets = JBUI.insets(4, 0, 4, 0);
        fieldConstraints.gridx = 1;

        int row = 0;
        addFormRow(panel, labelConstraints, fieldConstraints, row++, "Label:", labelField);
        addFormRow(panel, labelConstraints, fieldConstraints, row++, "Vault DNS:", dnsField);
        addFormRow(panel, labelConstraints, fieldConstraints, row++, "Auth Type:", authenticationTypePanel);
        basicRows.addAll(addFormRow(panel, labelConstraints, fieldConstraints, row++, "Username:", usernameField));
        basicRows.addAll(addFormRow(panel, labelConstraints, fieldConstraints, row++, "Password:", passwordField));
        sessionRows.addAll(addFormRow(panel, labelConstraints, fieldConstraints, row++, "Session ID:", sessionIdField));
        apiTokenRows.addAll(addFormRow(panel, labelConstraints, fieldConstraints, row++, "API Token:", apiTokenField));
        apiTokenRows.addAll(addFormRow(panel, labelConstraints, fieldConstraints, row++, "Token Name:", apiTokenNameField));
        apiTokenRows.addAll(addFormRow(panel, labelConstraints, fieldConstraints, row++, "Expires on:", apiTokenExpirationField));

        GridBagConstraints checkboxConstraints = new GridBagConstraints();
        checkboxConstraints.gridx = 0;
        checkboxConstraints.gridy = row;
        checkboxConstraints.gridwidth = 2;
        checkboxConstraints.anchor = GridBagConstraints.WEST;
        checkboxConstraints.insets = JBUI.insets(8, 0, 4, 0);
        panel.add(defaultCheckbox, checkboxConstraints);

        return panel;
    }

    /**
     * Adds a form row with a label and a field to the specified panel.
     *
     * @param panel    the panel to add the row to
     * @param labelConstraints the grid bag constraints for the label
     * @param fieldConstraints the grid bag constraints for the field
     * @param row      the row index
     * @param text     the text for the label
     * @param field    the field component
     * @return the label and the field, so the caller can show or hide the whole row
     */
    private java.util.List<JComponent> addFormRow(JPanel panel, GridBagConstraints labelConstraints, GridBagConstraints fieldConstraints,
                                                  int row, String text, JComponent field) {
        JLabel label = new JLabel(text);
        labelConstraints.gridy = row;
        panel.add(label, labelConstraints);
        fieldConstraints.gridy = row;
        panel.add(field, fieldConstraints);
        return java.util.List.of(label, field);
    }

    /**
     * Updates the visibility of authentication fields based on the selected authentication type.
     */
    private void updateAuthenticationFields() {
        basicRows.forEach(component -> component.setVisible(basicAuthenticationButton.isSelected()));
        sessionRows.forEach(component -> component.setVisible(sessionAuthenticationButton.isSelected()));
        apiTokenRows.forEach(component -> component.setVisible(apiTokenAuthenticationButton.isSelected()));
        JPanel content = (JPanel) getContentPane();
        if (content != null) {
            content.revalidate();
            content.repaint();
        }
    }

    /**
     * Adds a visibility toggle to the given password field.
     *
     * @param field the password field to add the toggle to
     */
    private void addVisibilityToggle(JPasswordField field) {
        char defaultEchoChar = field.getEchoChar();
        JLabel toggleIcon = new JLabel(AllIcons.Actions.Show);
        toggleIcon.setCursor(new Cursor(Cursor.HAND_CURSOR));
        toggleIcon.addMouseListener(new java.awt.event.MouseAdapter() {
            /**
             * Switches the field between showing and masking its characters.
             *
             * @param event the mouse click on the toggle icon
             */
            @Override
            public void mouseClicked(java.awt.event.MouseEvent event) {
                field.setEchoChar(field.getEchoChar() == 0 ? defaultEchoChar : (char) 0);
                toggleIcon.repaint();
            }
        });

        field.setBorder(BorderFactory.createCompoundBorder(field.getBorder(), JBUI.Borders.emptyRight(28)));
        field.setLayout(null);
        field.add(toggleIcon);
        field.addComponentListener(new java.awt.event.ComponentAdapter() {
            /**
             * Keeps the toggle icon vertically centered at the right edge of the field.
             *
             * @param event the resize event of the password field
             */
            @Override
            public void componentResized(java.awt.event.ComponentEvent event) {
                Dimension preferredSize = toggleIcon.getPreferredSize();
                int iconWidth = preferredSize.width > 0 ? preferredSize.width : 16;
                int iconHeight = preferredSize.height > 0 ? preferredSize.height : 16;
                toggleIcon.setBounds(field.getWidth() - iconWidth - 10, (field.getHeight() - iconHeight) / 2, iconWidth, iconHeight);
            }
        });
    }

    /**
     * Validates the form fields.
     *
     * @return a ValidationInfo object if there is a validation error, null otherwise
     */
    @Override
    protected @Nullable ValidationInfo doValidate() {
        if (labelField.getText().trim().isEmpty()) {
            return new ValidationInfo("Label is required", labelField);
        }
        if (dnsField.getText().trim().isEmpty()) {
            return new ValidationInfo("Vault DNS is required", dnsField);
        }
        if (basicAuthenticationButton.isSelected() && usernameField.getText().trim().isEmpty()) {
            return new ValidationInfo("Username is required", usernameField);
        }
        if (apiTokenAuthenticationButton.isSelected()) {
            String apiToken = String.copyValueOf(apiTokenField.getPassword());
            if (!apiToken.isBlank() && !ApiAccessTokens.isApiAccessToken(apiToken)) {
                return new ValidationInfo("API access tokens start with " + ApiAccessTokens.TOKEN_PREFIX, apiTokenField);
            }
            try {
                ApiAccessTokens.parseExpirationDate(apiTokenExpirationField.getText());
            } catch (DateTimeException invalidDate) {
                return new ValidationInfo("Enter the expiration date as YYYY-MM-DD, or leave it blank", apiTokenExpirationField);
            }
        }
        return null;
    }

    /**
     * Performs the OK action: copies the form into the credential object and closes the dialog. The secret is
     * left for the caller to store.
     */
    @Override
    protected void doOKAction() {
        credential.label = labelField.getText().trim();
        credential.vaultDNS = dnsField.getText().trim();
        credential.username = usernameField.getText().trim();
        credential.authenticationType = getSelectedAuthenticationType();
        credential.isDefault = defaultCheckbox.isSelected();
        if (credential.authenticationType == Vault.AuthenticationType.API_TOKEN) {
            credential.apiTokenName = apiTokenNameField.getText().trim();
            credential.apiTokenExpirationDate = apiTokenExpirationField.getText().trim();
        }
        super.doOKAction();
    }

    /**
     * Creates the actions for the dialog buttons.
     *
     * @return an array of actions
     */
    @NotNull
    @Override
    protected Action[] createActions() {
        setOKButtonText(isNew ? "Add" : "Save");
        return new Action[]{getOKAction(), getCancelAction()};
    }

    /**
     * Creates the actions for the left side of the dialog button panel.
     *
     * @return an array of actions
     */
    @NotNull
    @Override
    protected Action[] createLeftSideActions() {
        return new Action[]{};
    }

    /**
     * Gets the current credential object with the form data.
     *
     * @return the credential object
     */
    public SavedCredential getCredential() {
        return credential;
    }

    /**
     * Gets the plaintext password from the password field.
     *
     * @return the plaintext password
     */
    public String getPlaintextPassword() {
        return String.copyValueOf(passwordField.getPassword());
    }

    /**
     * Gets the plaintext session ID from the session ID field.
     *
     * @return the plaintext session ID
     */
    public String getPlaintextSessionId() {
        return String.copyValueOf(sessionIdField.getPassword());
    }

    /**
     * Gets the API access token from the token field, with the {@code Bearer} prefix added when missing.
     *
     * @return the token as an {@code Authorization} header value, or an empty string when the field is blank
     */
    public String getPlaintextApiToken() {
        return ApiAccessTokens.toAuthorizationValue(String.copyValueOf(apiTokenField.getPassword()));
    }

    /**
     * Gets the secret that matches the selected authentication type.
     *
     * @return the password, session ID, or API access token; an empty string when its field is blank
     */
    public String getPlaintextSecret() {
        Vault.AuthenticationType authenticationType = getSelectedAuthenticationType();
        if (authenticationType == Vault.AuthenticationType.API_TOKEN) {
            return getPlaintextApiToken();
        }
        if (authenticationType == Vault.AuthenticationType.SESSION_ID) {
            return getPlaintextSessionId();
        }
        return getPlaintextPassword();
    }

    /**
     * Gets the authentication type chosen with the radio buttons.
     *
     * @return the selected authentication type
     */
    private Vault.AuthenticationType getSelectedAuthenticationType() {
        if (apiTokenAuthenticationButton.isSelected()) {
            return Vault.AuthenticationType.API_TOKEN;
        }
        return sessionAuthenticationButton.isSelected() ? Vault.AuthenticationType.SESSION_ID : Vault.AuthenticationType.BASIC;
    }
}
