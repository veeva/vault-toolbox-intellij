package com.veeva.vault.toolbox.intellij.ui;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.FormBuilder;
import com.intellij.util.ui.JBUI;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.util.List;

/**
 * Shows a newly generated API access token so the user can copy it. Vault returns a token's value only
 * once, when the token is created, so this is the user's only chance to copy it unless it was saved.
 */
public class NewApiAccessTokenDialog extends DialogWrapper {

    private final String tokenValue;
    private final String expirationText;
    private final List<String> outcomeLines;
    private final JButton copyButton = new JButton("Copy", AllIcons.Actions.Copy);

    /**
     * Creates the dialog.
     *
     * @param project        the IDE project
     * @param tokenValue     the token value without the {@code Bearer} keyword
     * @param expirationText the expiration date Vault set, or a description such as {@code No expiration}
     * @param outcomeLines   sentences describing what Vault Toolbox did with the token, one per line
     */
    public NewApiAccessTokenDialog(@Nullable Project project, String tokenValue, String expirationText, List<String> outcomeLines) {
        super(project, true);
        this.tokenValue = tokenValue;
        this.expirationText = expirationText;
        this.outcomeLines = outcomeLines;
        setTitle("API Access Token Created");
        setOKButtonText("Done");
        init();
    }

    /**
     * Builds the token field with its copy button, the expiration date, a warning that the value is shown only
     * once, and the outcome of the renewal.
     *
     * @return the content panel
     */
    @Override
    protected @Nullable JComponent createCenterPanel() {
        JBTextField tokenField = new JBTextField(tokenValue);
        tokenField.setEditable(false);
        tokenField.setColumns(40);

        copyButton.addActionListener(event -> {
            CopyPasteManager.getInstance().setContents(new StringSelection(tokenValue));
            copyButton.setText("Copied");
            copyButton.setIcon(AllIcons.Actions.Checked);
        });

        JPanel tokenRow = new JPanel(new BorderLayout(6, 0));
        tokenRow.setOpaque(false);
        tokenRow.add(tokenField, BorderLayout.CENTER);
        tokenRow.add(copyButton, BorderLayout.EAST);

        JBLabel warning = new JBLabel(WrappedHtml.of("Copy the token now. Vault never shows it again."
                + " To use it in your own requests, send <b>Bearer</b> followed by the token in the Authorization header.", 440));
        warning.setIcon(AllIcons.General.Warning);
        warning.setVerticalAlignment(SwingConstants.TOP);

        StringBuilder outcomeHtml = new StringBuilder();
        for (String line : outcomeLines) {
            outcomeHtml.append("• ").append(line).append("<br>");
        }

        JPanel form = FormBuilder.createFormBuilder()
                .addLabeledComponent("Token:", tokenRow)
                .addLabeledComponent("Expires on:", new JBLabel(expirationText))
                .addVerticalGap(8)
                .addComponent(warning)
                .addVerticalGap(8)
                .addComponent(new JBLabel(WrappedHtml.of(outcomeHtml.toString(), 480)))
                .getPanel();
        form.setBorder(JBUI.Borders.empty(4));
        return form;
    }

    /**
     * Focuses the copy button so pressing Space copies the token.
     *
     * @return the copy button
     */
    @Override
    public @Nullable JComponent getPreferredFocusedComponent() {
        return copyButton;
    }

    /**
     * Shows only the Done button.
     *
     * @return the dialog actions
     */
    @Override
    protected Action @NotNull [] createActions() {
        return new Action[]{getOKAction()};
    }
}
