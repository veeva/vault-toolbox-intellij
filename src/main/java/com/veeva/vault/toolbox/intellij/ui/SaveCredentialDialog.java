package com.veeva.vault.toolbox.intellij.ui;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.ValidationInfo;
import com.intellij.ui.JBColor;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.FormBuilder;
import com.intellij.util.ui.JBUI;
import com.veeva.vault.toolbox.intellij.credentials.CredentialLabels;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;

/**
 * Asks, in one step, whether to save a successful login and under which label. The label starts as a suggestion
 * from {@link CredentialLabels}: first from the DNS and username, then, once Vault answers, from the Vault name and
 * the signed-in user, unless the user has already edited it.
 */
final class SaveCredentialDialog extends DialogWrapper {

    private final JBTextField labelField = new JBTextField(30);

    /**
     * Creates the dialog and starts looking up the Vault name for the suggested label.
     *
     * @param pending the login to save
     */
    SaveCredentialDialog(LoginPanel.PendingCredentialSave pending) {
        super((Project) null, true);
        setTitle("Save Credential");
        setOKButtonText("Save");
        setCancelButtonText("Not Now");
        String initialLabel = CredentialLabels.suggestWithoutVault(pending.vaultDns, pending.username,
                pending.authenticationType);
        labelField.setText(initialLabel);
        CredentialLabels.suggestFromVault(pending.signedInClient, pending.vaultDns, pending.username,
                pending.authenticationType, suggestedLabel -> {
                    if (labelField.getText().equals(initialLabel)) {
                        labelField.setText(suggestedLabel);
                    }
                });
        init();
    }

    /**
     * Builds the form: the label field with a note on what saving does.
     *
     * @return the form
     */
    @Override
    protected @Nullable JComponent createCenterPanel() {
        JBLabel note = new JBLabel(WrappedHtml.of("Pick this sign-in from the list next time. Secrets are kept in"
                + " the IDE password store.", 320));
        note.setForeground(JBColor.GRAY);
        note.setFont(JBUI.Fonts.smallFont());
        return FormBuilder.createFormBuilder()
                .addLabeledComponent("Save as:", labelField)
                .addComponentToRightColumn(note, 4)
                .getPanel();
    }

    /**
     * Selects the label so typing replaces it.
     *
     * @return the label field
     */
    @Override
    public @Nullable JComponent getPreferredFocusedComponent() {
        labelField.selectAll();
        return labelField;
    }

    /**
     * Requires a label.
     *
     * @return the problem, or {@code null} when the label can be saved
     */
    @Override
    protected @Nullable ValidationInfo doValidate() {
        return labelField.getText().isBlank() ? new ValidationInfo("Enter a label", labelField) : null;
    }

    /**
     * Returns the label entered or accepted by the user.
     *
     * @return the label, trimmed
     */
    String getLabel() {
        return labelField.getText().trim();
    }
}
