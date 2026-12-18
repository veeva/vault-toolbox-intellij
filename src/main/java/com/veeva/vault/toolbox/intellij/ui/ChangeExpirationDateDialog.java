package com.veeva.vault.toolbox.intellij.ui;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.ValidationInfo;
import com.intellij.ui.JBColor;
import com.intellij.ui.components.JBLabel;
import com.intellij.util.ui.FormBuilder;
import com.intellij.util.ui.JBUI;
import com.veeva.vault.toolbox.core.auth.ApiAccessTokens;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.time.DateTimeException;
import java.time.LocalDate;

/**
 * Asks for the expiration date of the API access token behind the current connection, as shown on the user's
 * profile in Vault. The date can be typed or picked from a calendar, and a blank date means the token never
 * expires.
 */
final class ChangeExpirationDateDialog extends DialogWrapper {

    private final ExpirationDateField expirationField = new ExpirationDateField(16);

    /**
     * Creates the dialog.
     *
     * @param project        the project the dialog belongs to
     * @param expirationDate the date currently known for the token, or {@code null}
     */
    ChangeExpirationDateDialog(@Nullable Project project, @Nullable LocalDate expirationDate) {
        super(project, true);
        setTitle("API Access Token Expiration");
        setOKButtonText("Save");
        expirationField.setText(expirationDate != null ? expirationDate.toString() : "");
        expirationField.getEmptyText().setText("Never expires");
        expirationField.setFirstSelectableDaysFromToday(0);
        init();
    }

    /**
     * Builds the form: the date field with a note on where to find the date.
     *
     * @return the form
     */
    @Override
    protected @Nullable JComponent createCenterPanel() {
        JBLabel note = new JBLabel(WrappedHtml.of("The last day the token is valid, as shown on your user profile in"
                + " Vault. Leave it blank if the token never expires.", 300));
        note.setForeground(JBColor.GRAY);
        note.setFont(JBUI.Fonts.smallFont());
        return FormBuilder.createFormBuilder()
                .addLabeledComponent("Expires on:", expirationField)
                .addComponentToRightColumn(note, 4)
                .getPanel();
    }

    /**
     * Puts the cursor in the date field when the dialog opens.
     *
     * @return the date field
     */
    @Override
    public @Nullable JComponent getPreferredFocusedComponent() {
        return expirationField;
    }

    /**
     * Accepts a blank value or a valid {@code YYYY-MM-DD} date.
     *
     * @return the problem with the entered date, or {@code null} when it can be saved
     */
    @Override
    protected @Nullable ValidationInfo doValidate() {
        try {
            ApiAccessTokens.parseExpirationDate(expirationField.getText());
            return null;
        } catch (DateTimeException invalidDate) {
            return new ValidationInfo("Enter the date as YYYY-MM-DD, or leave it blank", expirationField);
        }
    }

    /**
     * Returns the entered date. Call only after the dialog was closed with OK.
     *
     * @return the date, or {@code null} when the token never expires
     */
    @Nullable LocalDate getExpirationDate() {
        return ApiAccessTokens.parseExpirationDate(expirationField.getText()).orElse(null);
    }
}
