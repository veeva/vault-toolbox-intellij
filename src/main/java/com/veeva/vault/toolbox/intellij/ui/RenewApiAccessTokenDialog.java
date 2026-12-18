package com.veeva.vault.toolbox.intellij.ui;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.ValidationInfo;
import com.intellij.ui.JBColor;
import com.intellij.ui.components.ActionLink;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBPasswordField;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.FormBuilder;
import com.intellij.util.ui.JBUI;
import com.veeva.vault.toolbox.core.auth.ApiAccessTokens;
import com.veeva.vault.toolbox.intellij.credentials.ApiAccessTokenSession;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.awt.*;
import java.time.DateTimeException;
import java.time.LocalDate;

/**
 * Asks for the name and optional expiration date of a new API access token, either to renew the token
 * behind the current connection, to generate a first token while signed in another way, or to replace a token
 * Vault no longer accepts by signing in with a username and password first.
 */
public class RenewApiAccessTokenDialog extends DialogWrapper {

    /** Longest token name accepted, matching the length of a Vault text field such as {@code name__v}. */
    private static final int MAX_TOKEN_NAME_LENGTH = 128;

    private final String vaultDns;
    private final ApiAccessTokenSession currentToken;
    private final boolean passwordRecovery;
    private final String signInError;
    private final JBTextField tokenNameField = new JBTextField(28);
    private final ExpirationDateField expirationField = new ExpirationDateField(12);
    private final JBTextField usernameField = new JBTextField(28);
    private final JBPasswordField passwordField = createPasswordField();

    /**
     * Creates the password field as wide as the username field, so it does not grow while the password is typed.
     *
     * @return the field
     */
    private static JBPasswordField createPasswordField() {
        JBPasswordField field = new JBPasswordField();
        field.setColumns(28);
        return field;
    }

    /**
     * Creates the dialog for renewing the token behind the current connection, or for generating a first token.
     *
     * @param project      the IDE project
     * @param vaultDns     the Vault the token is generated on
     * @param currentToken the token being renewed, or {@code null} when generating a token while signed in
     *                     with a password or session ID
     */
    public RenewApiAccessTokenDialog(@Nullable Project project, String vaultDns, @Nullable ApiAccessTokenSession currentToken) {
        this(project, vaultDns, currentToken, false, "", null, null, null);
    }

    /**
     * Creates the dialog.
     *
     * @param project          the IDE project
     * @param vaultDns         the Vault the token is generated on
     * @param currentToken     the token being renewed or replaced, or {@code null} when there is none or it is unknown
     * @param passwordRecovery whether to ask for a username and password to sign in with first
     * @param username         the username to fill in when asking for one
     * @param tokenName        the token name to fill in, or {@code null} to suggest one
     * @param expirationText   the expiration date to fill in, or {@code null} for the default lifetime
     * @param signInError      why the previous sign-in attempt failed, or {@code null}
     */
    private RenewApiAccessTokenDialog(@Nullable Project project, String vaultDns, @Nullable ApiAccessTokenSession currentToken,
                                      boolean passwordRecovery, String username, @Nullable String tokenName,
                                      @Nullable String expirationText, @Nullable String signInError) {
        super(project, true);
        this.vaultDns = vaultDns;
        this.currentToken = currentToken;
        this.passwordRecovery = passwordRecovery;
        this.signInError = signInError;
        LocalDate today = LocalDate.now();
        tokenNameField.setText(tokenName != null
                ? tokenName
                : ApiAccessTokens.suggestTokenName(currentToken != null ? currentToken.getTokenName() : null, today));
        expirationField.setText(expirationText != null
                ? expirationText
                : today.plusDays(ApiAccessTokens.DEFAULT_LIFETIME_DAYS).toString());
        expirationField.getEmptyText().setText("No expiration");
        expirationField.setFirstSelectableDaysFromToday(1);
        usernameField.setText(username != null ? username : "");
        if (passwordRecovery) {
            setTitle("Create a New API Access Token");
            setOKButtonText("Sign In and Create");
        } else {
            setTitle(isRenewal() ? "Renew API Access Token" : "Generate API Access Token");
            setOKButtonText(isRenewal() ? "Renew" : "Generate");
        }
        init();
    }

    /**
     * Creates the dialog that replaces a token Vault no longer accepts: it asks for a username and password to
     * sign in with, then for the new token's name and expiration date.
     *
     * @param project        the IDE project
     * @param vaultDns       the Vault the token is generated on
     * @param rejectedToken  the token Vault rejected, or {@code null} when unknown
     * @param username       the username to fill in
     * @param tokenName      the token name to fill in, or {@code null} to suggest one
     * @param expirationText the expiration date to fill in, or {@code null} for the default lifetime
     * @param signInError    why the previous sign-in attempt failed, or {@code null} on the first attempt
     * @return the dialog
     */
    public static RenewApiAccessTokenDialog forPasswordRecovery(@Nullable Project project, String vaultDns,
                                                                @Nullable ApiAccessTokenSession rejectedToken, String username,
                                                                @Nullable String tokenName, @Nullable String expirationText,
                                                                @Nullable String signInError) {
        return new RenewApiAccessTokenDialog(project, vaultDns, rejectedToken, true, username, tokenName, expirationText, signInError);
    }

    /**
     * Tells whether the dialog replaces the token behind the current connection.
     *
     * @return {@code true} when renewing, {@code false} when generating a first token
     */
    private boolean isRenewal() {
        return currentToken != null;
    }

    /**
     * Builds the form: an explanation, the token name, the expiration date with quick picks, and a note about
     * the security policy limit.
     *
     * @return the form panel
     */
    @Override
    protected @Nullable JComponent createCenterPanel() {
        JPanel quickPicks = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        quickPicks.setOpaque(false);
        quickPicks.add(createLifetimeLink("30 days", 30));
        quickPicks.add(Box.createHorizontalStrut(JBUI.scale(12)));
        quickPicks.add(createLifetimeLink("60 days", 60));
        quickPicks.add(Box.createHorizontalStrut(JBUI.scale(12)));
        quickPicks.add(createLifetimeLink("90 days", ApiAccessTokens.DEFAULT_LIFETIME_DAYS));
        quickPicks.add(Box.createHorizontalStrut(JBUI.scale(12)));
        ActionLink noExpirationLink = new ActionLink("No expiration", (java.awt.event.ActionListener) event -> expirationField.setText(""));
        noExpirationLink.setToolTipText("Only allowed when your security policy permits tokens that never expire");
        quickPicks.add(noExpirationLink);

        JPanel expirationRow = new JPanel(new BorderLayout());
        expirationRow.setOpaque(false);
        expirationRow.add(expirationField, BorderLayout.WEST);

        JBLabel policyNote = new JBLabel(WrappedHtml.of("Your security policy may set an earlier date."
                + " The date Vault sets is shown after the token is created.", 340));
        policyNote.setForeground(JBColor.GRAY);
        policyNote.setFont(JBUI.Fonts.smallFont());

        FormBuilder formBuilder = FormBuilder.createFormBuilder()
                .addComponent(buildIntroduction())
                .addVerticalGap(8);
        if (passwordRecovery) {
            JBLabel passwordNote = new JBLabel("Used once and not saved.");
            passwordNote.setForeground(JBColor.GRAY);
            passwordNote.setFont(JBUI.Fonts.smallFont());
            formBuilder.addLabeledComponent("Username:", usernameField)
                    .addLabeledComponent("Password:", passwordField)
                    .addComponentToRightColumn(passwordNote, 2);
            if (signInError != null && !signInError.isBlank()) {
                JBLabel errorLabel = new JBLabel(WrappedHtml.of("Sign-in failed: " + escapeHtml(signInError), 320));
                errorLabel.setForeground(JBColor.RED);
                errorLabel.setIcon(AllIcons.General.Error);
                formBuilder.addComponentToRightColumn(errorLabel, 2);
            }
            formBuilder.addVerticalGap(8);
        }
        JPanel form = formBuilder
                .addLabeledComponent("Token name:", tokenNameField)
                .addLabeledComponent("Expires on:", expirationRow)
                .addComponentToRightColumn(quickPicks, 4)
                .addComponentToRightColumn(policyNote, 6)
                .getPanel();
        form.setBorder(JBUI.Borders.empty(4, 4, 0, 4));
        return form;
    }

    /**
     * Builds the text at the top of the dialog that explains what will happen.
     *
     * @return the explanation label
     */
    private JComponent buildIntroduction() {
        String text;
        if (passwordRecovery) {
            String rejectedTokenName = currentToken != null && !currentToken.getTokenName().isEmpty()
                    ? " \"" + escapeHtml(currentToken.getTokenName()) + "\"" : "";
            text = "Vault no longer accepts your API token" + rejectedTokenName + " for <b>" + escapeHtml(vaultDns)
                    + "</b>. Sign in once with your password to create a new token. Vault Toolbox signs in with it"
                    + " and updates your saved credential.";
        } else if (isRenewal()) {
            LocalDate currentExpiration = currentToken.getExpirationDate();
            String currentTokenState = currentExpiration != null
                    ? "Your current token expires on <b>" + currentExpiration + "</b> ("
                    + ApiAccessTokens.describeRemainingTime(currentExpiration, LocalDate.now()) + ")."
                    : "Your current token has no known expiration date.";
            text = currentTokenState + " Vault Toolbox creates a new token on <b>" + escapeHtml(vaultDns)
                    + "</b>, signs in with it, and updates your saved credential. You can then delete the old token.";
        } else {
            text = "Create an API token for your user on <b>" + escapeHtml(vaultDns)
                    + "</b>. Tokens sign in without a password and work only on this Vault.";
        }
        JBLabel introduction = new JBLabel(WrappedHtml.of(text, 400));
        introduction.setIcon(AllIcons.General.Information);
        introduction.setVerticalAlignment(SwingConstants.TOP);
        introduction.setIconTextGap(JBUI.scale(8));
        return introduction;
    }

    /**
     * Creates a link that fills in an expiration date a fixed number of days from today.
     *
     * @param text         the link text
     * @param lifetimeDays the number of days from today
     * @return the link
     */
    private ActionLink createLifetimeLink(String text, int lifetimeDays) {
        return new ActionLink(text, (java.awt.event.ActionListener) event -> expirationField.setText(LocalDate.now().plusDays(lifetimeDays).toString()));
    }

    /**
     * Checks that a name is entered and that the expiration date, when entered, is a valid future date.
     *
     * @return the problem to show, or {@code null} when the form is valid
     */
    @Override
    protected @Nullable ValidationInfo doValidate() {
        if (passwordRecovery) {
            if (usernameField.getText().isBlank()) {
                return new ValidationInfo("Enter your Vault username", usernameField);
            }
            if (passwordField.getPassword().length == 0) {
                return new ValidationInfo("Enter your password", passwordField);
            }
        }
        String tokenName = tokenNameField.getText().trim();
        if (tokenName.isEmpty()) {
            return new ValidationInfo("Enter a name so you can recognize the token on your user profile in Vault", tokenNameField);
        }
        if (tokenName.length() > MAX_TOKEN_NAME_LENGTH) {
            return new ValidationInfo("Use at most " + MAX_TOKEN_NAME_LENGTH + " characters", tokenNameField);
        }
        LocalDate expirationDate;
        try {
            expirationDate = ApiAccessTokens.parseExpirationDate(expirationField.getText()).orElse(null);
        } catch (DateTimeException invalidDate) {
            return new ValidationInfo("Enter the expiration date as YYYY-MM-DD, or leave it blank for no expiration", expirationField);
        }
        if (expirationDate != null && !expirationDate.isAfter(LocalDate.now())) {
            return new ValidationInfo("Choose a date after today", expirationField);
        }
        return null;
    }

    /**
     * Gets the name entered for the new token.
     *
     * @return the trimmed name
     */
    public String getTokenName() {
        return tokenNameField.getText().trim();
    }

    /**
     * Gets the expiration date entered for the new token.
     *
     * @return the date, or {@code null} to ask for a token that never expires
     */
    public @Nullable LocalDate getExpirationDate() {
        try {
            return ApiAccessTokens.parseExpirationDate(expirationField.getText()).orElse(null);
        } catch (DateTimeException invalidDate) {
            return null;
        }
    }

    /**
     * Gets the expiration date exactly as typed, so a retry can show it again.
     *
     * @return the trimmed text
     */
    public String getExpirationText() {
        return expirationField.getText().trim();
    }

    /**
     * Gets the username entered for signing in.
     *
     * @return the trimmed username
     */
    public String getUsername() {
        return usernameField.getText().trim();
    }

    /**
     * Gets the password entered for signing in.
     *
     * @return the password
     */
    public String getPassword() {
        return new String(passwordField.getPassword());
    }

    /**
     * Puts the cursor in the first field the user is likely to type in: the username or password when signing in
     * first, otherwise the token name.
     *
     * @return the field to focus
     */
    @Override
    public @Nullable JComponent getPreferredFocusedComponent() {
        if (passwordRecovery) {
            return usernameField.getText().isBlank() ? usernameField : passwordField;
        }
        return tokenNameField;
    }

    /**
     * Escapes text for use inside an HTML label.
     *
     * @param text the text to escape
     * @return the escaped text
     */
    private static String escapeHtml(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    /**
     * Shows only the confirm and cancel buttons.
     *
     * @return the dialog actions
     */
    @Override
    protected Action @NotNull [] createActions() {
        return new Action[]{getOKAction(), getCancelAction()};
    }
}
