package com.veeva.vault.toolbox.intellij.ui;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.ui.MessageDialogBuilder;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.ui.ValidationInfo;
import com.intellij.ui.JBColor;
import com.intellij.ui.components.ActionLink;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBPanel;
import com.intellij.ui.components.JBPasswordField;
import com.intellij.ui.components.JBTabbedPane;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.FormBuilder;
import com.intellij.util.ui.JBUI;
import com.veeva.vault.toolbox.core.auth.ApiAccessTokens;
import com.veeva.vault.toolbox.intellij.credentials.ApiAccessTokenSession;
import com.veeva.vault.toolbox.intellij.credentials.VaultCredentialManager;
import com.veeva.vault.toolbox.intellij.project.ToolboxProject;
import com.veeva.vault.toolbox.intellij.settings.AppSettings;
import com.veeva.vault.toolbox.intellij.settings.SavedCredential;
import com.veeva.vault.toolbox.intellij.settings.Vault;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import javax.swing.border.Border;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import static com.veeva.vault.toolbox.intellij.settings.Vault.AuthenticationType.*;

/**
 * Provides a login interface for Veeva Vault, supporting username and password, session ID,
 * and API access token authentication.
 */
public class LoginPanel extends JBPanel<LoginPanel> {

    /** Index of the username and password tab. */
    static final int BASIC_TAB = 0;
    /** Index of the session ID tab. */
    static final int SESSION_TAB = 1;
    /** Index of the API access token tab. */
    static final int API_TOKEN_TAB = 2;


    ToolboxProject toolboxProject;
    ToolboxProject.ConnectionResult connectionResult;

    JPanel vaultDnsPanel = new JBPanel<>();
    JPanel basicAuthenticationPanel = new JBPanel<>();
    JPanel sessionAuthenticationPanel = new JBPanel<>();
    JPanel apiTokenAuthenticationPanel = new JBPanel<>();

    JPanel loginPanel = new JBPanel<>(new BorderLayout(0, 8));
    JTextArea messageArea = new JTextArea();
    JBTabbedPane authenticationTabs = new JBTabbedPane();
    ToolboxButton loginButton = new ToolboxButton(toolboxProject, "Login");
    boolean showLoginButton;

    JBTextField vaultDnsField = new JBTextField(30);
    JBTextField usernameField = new JBTextField(30);
    JBPasswordField passwordField = createFixedWidthPasswordField();
    JBPasswordField sessionIdField = createFixedWidthPasswordField();
    JBPasswordField apiTokenField = createFixedWidthPasswordField();
    ExpirationDateField apiTokenExpirationField = new ExpirationDateField(16);

    SavedCredential loadedCredential = null;
    /** The API access token read from {@link #loadedCredential}, used to tell whether the user replaced it. */
    private String loadedApiToken = null;
    private Consumer<PendingCredentialSave> credentialSaveHandler;
    /** Called with the Vault DNS and the entered token when the user asks to replace an expired token. */
    private BiConsumer<String, ApiAccessTokenSession> tokenRecoveryHandler;
    /** Starts replacing an expired token; visible only when a {@link #tokenRecoveryHandler} is set. */
    private final ActionLink tokenRecoveryLink = new ActionLink("Token expired? Create a new one",
            (java.awt.event.ActionListener) event -> startTokenRecovery());

    /**
     * Carries the context needed to prompt the user to save or update a credential
     * after a successful login. Passed to {@link VaultInfoPanel} for inline display.
     */
    public static class PendingCredentialSave {
        public final String vaultDns;
        public final Vault.AuthenticationType authenticationType;
        public final boolean isBasic;
        public final String username;
        public final String password;
        public final String sessionId;
        /** The API access token as an {@code Authorization} header value, such as {@code Bearer veeva-vault-...}. */
        public final String apiToken;
        /** The API access token's name, or an empty string when unknown. */
        public final String apiTokenName;
        /** The API access token's last valid day in {@code YYYY-MM-DD} form, or an empty string when unknown. */
        public final String apiTokenExpirationDate;
        /** Non-null when an existing saved credential matched the login — prompt to update. */
        public final SavedCredential matchedCredential;
        /** Previously stored secret for the matched credential; used to detect password changes. */
        public final String storedSecret;
        /**
         * A client signed in to {@link #vaultDns}, used to suggest a label from the Vault name and the signed-in
         * user; {@code null} when the prompt should fall back to the client of the project connection.
         */
        public com.veeva.vault.vapil.api.client.VaultClient signedInClient;

        /**
         * Constructs a new PendingCredentialSave.
         *
         * @param vaultDns               The Vault DNS.
         * @param authenticationType     The authentication type used to sign in.
         * @param username               The username, for basic authentication.
         * @param password               The password, for basic authentication.
         * @param sessionId              The session ID, for session authentication.
         * @param apiToken               The API access token as an {@code Authorization} header value.
         * @param apiTokenName           The API access token's name, or {@code null} when unknown.
         * @param apiTokenExpirationDate The API access token's last valid day, or {@code null} when unknown.
         * @param matchedCredential      The matching saved credential, if any.
         * @param storedSecret           The stored secret for the matching credential, if any.
         */
        PendingCredentialSave(String vaultDns, Vault.AuthenticationType authenticationType, String username,
                              String password, String sessionId, String apiToken, String apiTokenName,
                              LocalDate apiTokenExpirationDate, SavedCredential matchedCredential, String storedSecret) {
            this.vaultDns = vaultDns;
            this.authenticationType = authenticationType;
            this.isBasic = authenticationType == Vault.AuthenticationType.BASIC;
            this.username = username;
            this.password = password;
            this.sessionId = sessionId;
            this.apiToken = apiToken;
            this.apiTokenName = apiTokenName == null ? "" : apiTokenName;
            this.apiTokenExpirationDate = apiTokenExpirationDate == null ? "" : apiTokenExpirationDate.toString();
            this.matchedCredential = matchedCredential;
            this.storedSecret = storedSecret;
        }

        /**
         * Returns the secret that matches the authentication type.
         *
         * @return the password, session ID, or API access token
         */
        public String secret() {
            if (authenticationType == Vault.AuthenticationType.API_TOKEN) {
                return apiToken;
            }
            return isBasic ? password : sessionId;
        }

        /**
         * Names the kind of secret for prompts such as "Update saved password for ...".
         *
         * @return {@code password}, {@code session ID}, or {@code API access token}
         */
        public String secretDescription() {
            if (authenticationType == Vault.AuthenticationType.API_TOKEN) {
                return "API access token";
            }
            return isBasic ? "password" : "session ID";
        }

        /**
         * Copies this login into a saved credential: its DNS, authentication type, username or token details,
         * and, on a pooled thread, its secret in the PasswordSafe. Does not add the credential to the settings
         * list or save the settings.
         *
         * @param target the saved credential to update
         */
        public void applyTo(SavedCredential target) {
            target.vaultDNS = vaultDns;
            target.authenticationType = authenticationType;
            if (isBasic) {
                target.username = username;
            }
            if (authenticationType == Vault.AuthenticationType.API_TOKEN) {
                target.apiTokenName = apiTokenName;
                target.apiTokenExpirationDate = apiTokenExpirationDate;
            }
            String credentialId = target.id;
            ApplicationManager.getApplication().executeOnPooledThread(() ->
                    VaultCredentialManager.storeSecretById(credentialId, authenticationType, username, secret()));
        }
    }

    /**
     * Prompts the user to save or update the credential with IDE dialogs. Used when no tool window banner is
     * available. A matched credential gets a yes-or-no question; a new one gets {@link SaveCredentialDialog}, with
     * a suggested label from {@link CredentialLabels}.
     *
     * @param parent  the parent component for the dialogs, or {@code null}
     * @param pending the pending credential context
     */
    public static void promptToSaveCredential(@Nullable Component parent, PendingCredentialSave pending) {
        if (pending == null) return;

        if (pending.matchedCredential != null) {
            if (askYesNo(parent, "Update Saved Credential", describeUpdate(pending), "Update", "Not Now",
                    Messages.getQuestionIcon())) {
                pending.applyTo(pending.matchedCredential);
                ApplicationManager.getApplication().saveSettings();
            }
            return;
        }
        SaveCredentialDialog dialog = new SaveCredentialDialog(pending);
        if (dialog.showAndGet()) {
            saveAsNewCredential(parent, pending, dialog.getLabel());
        }
    }

    /**
     * Asks a yes-or-no question in an IDE dialog.
     *
     * @param parent  the parent component, or {@code null} to center the dialog on the IDE window
     * @param title   the dialog title
     * @param message the question
     * @param yesText the text of the button that answers yes
     * @param noText  the text of the button that answers no
     * @param icon    the dialog icon
     * @return {@code true} when the user answered yes
     */
    private static boolean askYesNo(@Nullable Component parent, String title, String message, String yesText,
                                    String noText, Icon icon) {
        MessageDialogBuilder.YesNo question = MessageDialogBuilder.yesNo(title, message)
                .yesText(yesText).noText(noText).icon(icon);
        return parent != null ? question.ask(parent) : question.ask((com.intellij.openapi.project.Project) null);
    }

    /**
     * Words the question for updating the saved credential that matched a login.
     *
     * @param pending the login, with a matched credential
     * @return the question, such as {@code Update saved password for "PromoMats Sandbox · jdoe"?}
     */
    static String describeUpdate(PendingCredentialSave pending) {
        String label = (pending.matchedCredential.label != null && !pending.matchedCredential.label.isEmpty())
                ? pending.matchedCredential.label : pending.matchedCredential.vaultDNS;
        boolean dnsChanged = !pending.vaultDns.equalsIgnoreCase(pending.matchedCredential.vaultDNS);
        boolean usernameChanged = pending.isBasic && !pending.username.equals(pending.matchedCredential.username);
        if (dnsChanged || usernameChanged) {
            return "Update saved credential \"" + label + "\" with these changes?";
        }
        return "Update saved " + pending.secretDescription() + " for \"" + label + "\"?";
    }

    /**
     * Saves a login as a new saved credential. When another saved credential already uses the label, asks before
     * overwriting it; the suggested label is never taken, so this happens only for a label the user typed.
     *
     * @param parent  the parent component for the question, or {@code null}
     * @param pending the login to save
     * @param label   the label; blank falls back to the Vault DNS
     * @return {@code true} when the credential was saved
     */
    static boolean saveAsNewCredential(@Nullable Component parent, PendingCredentialSave pending, String label) {
        String name = label == null || label.isBlank() ? pending.vaultDns : label.trim();
        AppSettings.AppState appState = Objects.requireNonNull(AppSettings.getInstance().getState());
        SavedCredential duplicate = appState.savedCredentials.stream()
                .filter(credential -> name.equalsIgnoreCase(credential.label))
                .findFirst().orElse(null);
        if (duplicate != null) {
            String question = "A saved credential is already called \"" + name + "\". Replace it?";
            if (!askYesNo(parent, "Replace Saved Credential", question, "Replace", "Cancel",
                    Messages.getWarningIcon())) {
                return false;
            }
            pending.applyTo(duplicate);
        } else {
            SavedCredential newCredential = new SavedCredential();
            newCredential.label = name;
            pending.applyTo(newCredential);
            appState.savedCredentials.add(newCredential);
        }
        ApplicationManager.getApplication().saveSettings();
        return true;
    }

    /**
     * Creates a password field as wide as the Vault DNS and username fields. Without a column count, Swing sizes
     * a password field to its text, so a long session ID or API token widened the form while it was typed and
     * moved the Login button.
     *
     * @return the field
     */
    private static JBPasswordField createFixedWidthPasswordField() {
        JBPasswordField field = new JBPasswordField();
        field.setColumns(30);
        return field;
    }

    /**
     * Registers a handler that is called after a successful login when a credential
     * save or update prompt should be shown. Called on the EDT.
     */
    public void setCredentialSaveHandler(Consumer<PendingCredentialSave> handler) {
        this.credentialSaveHandler = handler;
    }

    /**
     * Registers a handler that replaces an expired API access token by signing in with a password, and shows the
     * link that starts it on the API Token tab. The handler receives the Vault DNS and the entered token, or
     * {@code null} when the token field is empty. Called on the EDT.
     *
     * @param handler the handler, or {@code null} to hide the link
     */
    public void setTokenRecoveryHandler(@Nullable BiConsumer<String, ApiAccessTokenSession> handler) {
        this.tokenRecoveryHandler = handler;
        tokenRecoveryLink.setVisible(handler != null);
    }

    /**
     * Hands the Vault DNS and the entered token, with its saved name and expiration date when known, to the
     * recovery handler. Asks for the Vault DNS first when it is empty.
     */
    private void startTokenRecovery() {
        if (tokenRecoveryHandler == null) {
            return;
        }
        String vaultDns = vaultDnsField.getText().trim();
        if (vaultDns.isEmpty()) {
            com.intellij.openapi.ui.Messages.showInfoMessage(this,
                    "Enter the Vault DNS first, then create the new token.", "Create a New API Access Token");
            vaultDnsField.requestFocusInWindow();
            return;
        }
        LoginCredentials credentials = readCredentials();
        ApiAccessTokenSession enteredToken = null;
        if (credentials.apiToken != null && !credentials.apiToken.isEmpty()) {
            enteredToken = new ApiAccessTokenSession(credentials.apiToken, credentials.apiTokenName, credentials.apiTokenExpirationDate,
                    ApiAccessTokenSession.ExpirationSource.ENTERED);
        }
        tokenRecoveryHandler.accept(vaultDns, enteredToken);
    }

    /**
     * Initializes the login panel.
     *
     * @param toolboxProject  The project context.
     * @param showLoginButton Whether to display the integrated login button.
     */
    public LoginPanel(ToolboxProject toolboxProject, boolean showLoginButton) {
        super(true);
        this.toolboxProject = toolboxProject;
        this.showLoginButton = showLoginButton;
        init();
    }

    /**
     * Updates the UI to show connection errors if the login attempt fails.
     *
     * @param result The result of the connection attempt.
     */
    public void displayConnectionResults(ToolboxProject.ConnectionResult result) {
        this.connectionResult = result;
        if (connectionResult != null && connectionResult.isFailure()) {
            messageArea.setForeground(JBColor.RED);
            messageArea.setText(connectionResult.getErrorMessage());
            if (!messageArea.isVisible()) {
                messageArea.setVisible(true);
                loginPanel.setVisible(true);
                Window window = SwingUtilities.getWindowAncestor(this);
                if (window instanceof JDialog) {
                    window.pack();
                }
            }
        } else {
            resetConnectionResults();
        }
    }

    /**
     * Clears the current connection results and error messages from the UI.
     */
    public void resetConnectionResults() {
        this.connectionResult = null;
        messageArea.setText("");
        messageArea.setForeground(null);
        if (messageArea.isVisible()) {
            messageArea.setVisible(false);
            if (!showLoginButton) {
                loginPanel.setVisible(false);
            }
            Window window = SwingUtilities.getWindowAncestor(this);
            if (window instanceof JDialog) {
                window.pack();
            }
        }
    }

    /**
     * Data class holding extracted login credentials from the UI.
     */
    public static class LoginCredentials {
        public boolean isValid = false;
        public boolean isBasicAuthentication = true;
        public Vault.AuthenticationType authenticationType = Vault.AuthenticationType.BASIC;
        public String vaultDns;
        public String username;
        public String password;
        public String sessionId;
        /** The API access token as an {@code Authorization} header value, such as {@code Bearer veeva-vault-...}. */
        public String apiToken;
        /** The API access token's name, taken from the loaded saved credential; {@code null} when unknown. */
        public String apiTokenName;
        /** The API access token's last valid day as entered by the user; {@code null} when left blank. */
        public LocalDate apiTokenExpirationDate;
        public boolean saveSecret;

        /**
         * Returns the secret that matches the authentication type.
         *
         * @return the password, session ID, or API access token
         */
        public String secret() {
            if (authenticationType == Vault.AuthenticationType.API_TOKEN) {
                return apiToken;
            }
            return isBasicAuthentication ? password : sessionId;
        }
    }

    /**
     * Extracts and validates the current form data into a credentials object.
     *
     * @return A LoginCredentials object containing the current field values.
     */
    protected LoginCredentials extractCredentials() {
        ValidationInfo validationInfo = validateForm();
        LoginCredentials credentials = readCredentials();

        if (validationInfo == null) {
            resetConnectionResults();
            credentials.isValid = true;
        } else {
            messageArea.setForeground(JBColor.RED);
            messageArea.setText(validationInfo.message);
            if (validationInfo.component != null) {
                validationInfo.component.requestFocusInWindow();
            }
        }
        return credentials;
    }

    /**
     * Reads the form fields of the selected tab without validating them. An API access token is returned
     * with the {@code Bearer} prefix, and its field is updated to show the same value.
     *
     * @return the current field values; {@link LoginCredentials#isValid} is left {@code false}
     */
    LoginCredentials readCredentials() {
        LoginCredentials credentials = new LoginCredentials();
        credentials.vaultDns = vaultDnsField.getText();
        credentials.authenticationType = selectedAuthenticationType();
        credentials.isBasicAuthentication = credentials.authenticationType == Vault.AuthenticationType.BASIC;
        credentials.saveSecret = true;
        credentials.username = usernameField.getText();
        credentials.password = String.copyValueOf(passwordField.getPassword());
        credentials.sessionId = String.copyValueOf(sessionIdField.getPassword());
        if (credentials.authenticationType == Vault.AuthenticationType.API_TOKEN) {
            credentials.apiToken = normalizeApiTokenField();
            credentials.apiTokenExpirationDate = readApiTokenExpirationDate();
            boolean sameTokenAsLoaded = loadedApiToken != null && loadedApiToken.equals(credentials.apiToken);
            if (sameTokenAsLoaded && loadedCredential != null
                    && loadedCredential.authenticationType == Vault.AuthenticationType.API_TOKEN) {
                credentials.apiTokenName = loadedCredential.apiTokenName;
            }
        }
        return credentials;
    }

    /**
     * Returns the authentication type of the selected tab.
     *
     * @return the authentication type
     */
    Vault.AuthenticationType selectedAuthenticationType() {
        int selectedTab = authenticationTabs.getSelectedIndex();
        if (selectedTab == API_TOKEN_TAB) {
            return Vault.AuthenticationType.API_TOKEN;
        }
        return selectedTab == SESSION_TAB ? Vault.AuthenticationType.SESSION_ID : Vault.AuthenticationType.BASIC;
    }

    /**
     * Adds the {@code Bearer} prefix to the API access token field when it is missing and fixes its spacing.
     *
     * @return the normalized token, or an empty string when the field is blank
     */
    private String normalizeApiTokenField() {
        String enteredToken = String.copyValueOf(apiTokenField.getPassword());
        String normalizedToken = ApiAccessTokens.toAuthorizationValue(enteredToken);
        if (!normalizedToken.isEmpty() && !normalizedToken.equals(enteredToken)) {
            apiTokenField.setText(normalizedToken);
        }
        return normalizedToken;
    }

    /**
     * Reads the optional expiration date of the API access token.
     *
     * @return the date, or {@code null} when the field is blank or does not hold a valid date
     */
    private LocalDate readApiTokenExpirationDate() {
        try {
            return ApiAccessTokens.parseExpirationDate(apiTokenExpirationField.getText()).orElse(null);
        } catch (DateTimeException invalidDate) {
            return null;
        }
    }

    /**
     * Decides, after a successful login, whether the user should be asked to save the credentials or update a
     * saved credential. When only the expiration date or name of a saved API access token differ, the saved
     * credential is updated without asking, because those details are not secret.
     *
     * @param credentials          the credentials used to sign in
     * @param credentialFromPicker the saved credential the user picked in the form, or {@code null}
     * @return what to ask the user, or {@code null} when nothing needs saving
     */
    public static PendingCredentialSave checkCredentialForSave(LoginCredentials credentials, SavedCredential credentialFromPicker) {
        AppSettings.AppState appState = Objects.requireNonNull(AppSettings.getInstance().getState());
        String vaultDns = credentials.vaultDns != null ? credentials.vaultDns.trim() : "";
        String username = credentials.username != null ? credentials.username : "";
        Vault.AuthenticationType authenticationType = credentials.authenticationType;
        boolean isBasic = authenticationType == Vault.AuthenticationType.BASIC;
        String currentSecret = credentials.secret() != null ? credentials.secret() : "";

        SavedCredential matchedCredential = credentialFromPicker;
        if (matchedCredential == null) {
            for (SavedCredential candidate : appState.savedCredentials) {
                boolean typeMatch = candidate.authenticationType == authenticationType;
                boolean dnsMatch = vaultDns.equalsIgnoreCase(candidate.vaultDNS);
                boolean userMatch = !isBasic || username.equals(candidate.username);
                if (typeMatch && dnsMatch && userMatch) {
                    matchedCredential = candidate;
                    break;
                }
            }
        }

        if (matchedCredential == null) {
            return newPendingSave(credentials, vaultDns, username, null, null);
        }

        String storedSecret = VaultCredentialManager.getSecretById(matchedCredential.id, authenticationType);
        boolean secretChanged = !Objects.equals(storedSecret, currentSecret);
        boolean dnsChanged = !vaultDns.equalsIgnoreCase(matchedCredential.vaultDNS);
        boolean usernameChanged = isBasic && !username.equals(matchedCredential.username);
        boolean typeChanged = matchedCredential.authenticationType != authenticationType;
        if (dnsChanged) {
            return newPendingSave(credentials, vaultDns, username, null, null);
        } else if (secretChanged || usernameChanged || typeChanged) {
            return newPendingSave(credentials, vaultDns, username, matchedCredential, storedSecret);
        }
        if (authenticationType == Vault.AuthenticationType.API_TOKEN) {
            refreshSavedTokenDetails(matchedCredential, credentials);
        }
        return null;
    }

    /**
     * Builds the pending save for a login.
     *
     * @param credentials       the credentials used to sign in
     * @param vaultDns          the trimmed Vault DNS
     * @param username          the username, never {@code null}
     * @param matchedCredential the saved credential to update, or {@code null} to save a new one
     * @param storedSecret      the secret stored for the matched credential, or {@code null}
     * @return the pending save
     */
    private static PendingCredentialSave newPendingSave(LoginCredentials credentials, String vaultDns, String username,
                                                        SavedCredential matchedCredential, String storedSecret) {
        return new PendingCredentialSave(vaultDns, credentials.authenticationType, username,
                credentials.password != null ? credentials.password : "",
                credentials.sessionId != null ? credentials.sessionId : "",
                credentials.apiToken != null ? credentials.apiToken : "",
                credentials.apiTokenName, credentials.apiTokenExpirationDate, matchedCredential, storedSecret);
    }

    /**
     * Stores a newer expiration date or name for a saved API access token whose value did not change.
     * The update runs on the event dispatch thread because it changes the application settings.
     *
     * @param savedCredential the saved credential holding the same token
     * @param credentials     the credentials used to sign in, carrying the latest known token details
     */
    private static void refreshSavedTokenDetails(SavedCredential savedCredential, LoginCredentials credentials) {
        String latestExpiration = credentials.apiTokenExpirationDate != null ? credentials.apiTokenExpirationDate.toString() : null;
        String latestName = credentials.apiTokenName;
        boolean expirationChanged = latestExpiration != null && !latestExpiration.equals(savedCredential.apiTokenExpirationDate);
        boolean nameChanged = latestName != null && !latestName.isBlank() && !latestName.equals(savedCredential.apiTokenName);
        if (!expirationChanged && !nameChanged) {
            return;
        }
        ApplicationManager.getApplication().invokeLater(() -> {
            if (expirationChanged) savedCredential.apiTokenExpirationDate = latestExpiration;
            if (nameChanged) savedCredential.apiTokenName = latestName;
            ApplicationManager.getApplication().saveSettings();
        }, com.intellij.openapi.application.ModalityState.any());
    }

    /**
     * Performs an asynchronous login operation on a background thread.
     *
     * @param onSuccess Callback executed on the EDT after a successful login.
     * @param onFailure Callback executed on the EDT after a failed login.
     */
    public void doAsyncLogin(Runnable onSuccess, Runnable onFailure) {
        ValidationInfo validationInfo = validateForm();
        if (validationInfo != null) {
            messageArea.setForeground(JBColor.RED);
            messageArea.setText(validationInfo.message);
            if (!messageArea.isVisible()) {
                messageArea.setVisible(true);
                loginPanel.setVisible(true);
                Window window = SwingUtilities.getWindowAncestor(this);
                if (window instanceof JDialog) {
                    window.pack();
                }
            }
            if (validationInfo.component != null) {
                validationInfo.component.requestFocusInWindow();
            }
            if (onFailure != null) onFailure.run();
            return;
        }

        resetConnectionResults();

        LoginCredentials credentials = readCredentials();
        String vaultDns = credentials.vaultDns;
        SavedCredential credentialFromPicker = loadedCredential;

        if (showLoginButton && loginButton != null) {
            loginButton.setEnabled(false);
            loginButton.setText("Connecting");
        }

        AppSettings.AppState appState = Objects.requireNonNull(AppSettings.getInstance().getState());

        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            ToolboxProject.ConnectionResult result = null;
            PendingCredentialSave pending = null;

            try {
                if (credentials.authenticationType == Vault.AuthenticationType.API_TOKEN) {
                    result = toolboxProject.connectWithApiToken(vaultDns, credentials.apiToken, credentials.apiTokenName,
                            credentials.apiTokenExpirationDate, true);
                } else if (credentials.isBasicAuthentication) {
                    result = toolboxProject.connectWithBasic(vaultDns, credentials.username, credentials.password, true);
                } else {
                    result = toolboxProject.connectWithSession(vaultDns, credentials.sessionId, true);
                }

                if (result != null && result.isConnected()) {
                    adoptDetectedTokenDetails(credentials, toolboxProject.getApiAccessTokenSession());
                    pending = checkCredentialForSave(credentials, credentialFromPicker);
                }
            } catch (Exception connectionFailure) {
                result = new ToolboxProject.ConnectionResult("Unexpected system error: " + connectionFailure.getMessage());
            }

            final ToolboxProject.ConnectionResult finalResult = result;
            final PendingCredentialSave finalPending = pending;

            ApplicationManager.getApplication().invokeLater(() -> {
                if (showLoginButton && loginButton != null) {
                    loginButton.setEnabled(true);
                    loginButton.setText("Login");
                }
                if (finalResult != null && finalResult.isConnected()) {
                    if (finalPending != null && credentialSaveHandler != null) {
                        credentialSaveHandler.accept(finalPending);
                    }
                    if (onSuccess != null) onSuccess.run();
                } else {
                    displayConnectionResults(finalResult != null
                            ? finalResult : new ToolboxProject.ConnectionResult("Unknown error."));
                    if (onFailure != null) onFailure.run();
                }
            }, com.intellij.openapi.application.ModalityState.any());
        });
    }

    /**
     * Copies the API access token details known after connecting into the login credentials, so a saved
     * credential gets the expiration date and name that Vault reported when the user left them blank.
     * A session ID that turned out to be a token is switched to the API access token type.
     *
     * @param credentials  the credentials used to sign in
     * @param tokenSession the token behind the new connection, or {@code null} when no token was used
     */
    static void adoptDetectedTokenDetails(LoginCredentials credentials, ApiAccessTokenSession tokenSession) {
        if (tokenSession == null) {
            return;
        }
        if (credentials.authenticationType == Vault.AuthenticationType.SESSION_ID) {
            credentials.authenticationType = Vault.AuthenticationType.API_TOKEN;
            credentials.apiToken = tokenSession.getAuthorizationValue();
        }
        if (credentials.authenticationType != Vault.AuthenticationType.API_TOKEN) {
            return;
        }
        if (credentials.apiTokenExpirationDate == null) {
            credentials.apiTokenExpirationDate = tokenSession.getExpirationDate();
        }
        if ((credentials.apiTokenName == null || credentials.apiTokenName.isBlank()) && !tokenSession.getTokenName().isEmpty()) {
            credentials.apiTokenName = tokenSession.getTokenName();
        }
    }

    /**
     * Former synchronous login entry point, kept so existing subclasses still compile. It does nothing.
     *
     * @return always {@code false}
     * @deprecated use {@link #doAsyncLogin(Runnable, Runnable)} instead
     */
    @Deprecated
    protected boolean login() {
        return false;
    }

    /**
     * Validates the input fields based on the selected authentication type.
     *
     * @return ValidationInfo if an error is found, otherwise null.
     */
    protected @Nullable ValidationInfo validateForm() {
        if (vaultDnsField.getText().isEmpty()) {
            return new ValidationInfo("Vault DNS is required", vaultDnsField);
        }

        Vault.AuthenticationType authenticationType = selectedAuthenticationType();
        if (authenticationType == Vault.AuthenticationType.API_TOKEN) {
            return validateApiTokenFields();
        } else if (authenticationType == Vault.AuthenticationType.BASIC) {
            String username = usernameField.getText();
            String password = String.copyValueOf(passwordField.getPassword());
            if (username.isEmpty()) {
                return new ValidationInfo("Username is required", usernameField);
            } else if (password.isEmpty()) {
                return new ValidationInfo("Password is required", passwordField);
            }
        } else {
            String sessionId = String.copyValueOf(sessionIdField.getPassword());
            if (sessionId.isEmpty()) {
                return new ValidationInfo("Session ID is required", sessionIdField);
            }
        }
        return null;
    }

    /**
     * Validates the API access token tab: the token must start with {@code veeva-vault-}, with or without
     * {@code Bearer}, and the optional expiration date must be a valid date that has not passed.
     *
     * @return ValidationInfo if an error is found, otherwise null.
     */
    private @Nullable ValidationInfo validateApiTokenFields() {
        String apiToken = String.copyValueOf(apiTokenField.getPassword());
        if (apiToken.isBlank()) {
            return new ValidationInfo("API access token is required", apiTokenField);
        }
        if (!ApiAccessTokens.isApiAccessToken(apiToken)) {
            return new ValidationInfo("API access tokens start with " + ApiAccessTokens.TOKEN_PREFIX
                    + ". To sign in with a session ID, use the Session tab.", apiTokenField);
        }
        LocalDate expirationDate;
        try {
            expirationDate = ApiAccessTokens.parseExpirationDate(apiTokenExpirationField.getText()).orElse(null);
        } catch (DateTimeException invalidDate) {
            return new ValidationInfo("Enter the expiration date as YYYY-MM-DD, or leave it blank", apiTokenExpirationField);
        }
        if (ApiAccessTokens.isExpired(expirationDate, LocalDate.now())) {
            return new ValidationInfo("That expiration date has already passed. Check the date,"
                    + " or generate a new token from your user profile in Vault.", apiTokenExpirationField);
        }
        return null;
    }

    /**
     * Moves an API access token that was entered on the Session tab to the API Token tab, adds the
     * {@code Bearer} prefix, and asks for the token's optional expiration date.
     * Runs later on the event dispatch thread, because a document cannot be changed from its own listener.
     */
    private void moveApiTokenFromSessionTab() {
        SwingUtilities.invokeLater(() -> {
            String enteredValue = String.copyValueOf(sessionIdField.getPassword());
            if (!ApiAccessTokens.isApiAccessToken(enteredValue)) {
                return;
            }
            sessionIdField.setText("");
            apiTokenField.setText(ApiAccessTokens.toAuthorizationValue(enteredValue));
            apiTokenExpirationField.setText("");
            authenticationTabs.setSelectedIndex(API_TOKEN_TAB);
            apiTokenExpirationField.requestFocusInWindow();
        });
    }

    /**
     * Helper interface to simplify document listener implementation for UI updates.
     */
    @FunctionalInterface
    public interface FieldListener extends DocumentListener {
        /**
         * Handles any change to the document, whether text was inserted, removed, or restyled.
         *
         * @param event the document change event
         */
        void update(DocumentEvent event);

        /**
         * Forwards an insertion to {@link #update(DocumentEvent)}.
         *
         * @param event the document change event
         */
        @Override default void insertUpdate(DocumentEvent event) { update(event); }

        /**
         * Forwards a removal to {@link #update(DocumentEvent)}.
         *
         * @param event the document change event
         */
        @Override default void removeUpdate(DocumentEvent event) { update(event); }

        /**
         * Forwards an attribute change to {@link #update(DocumentEvent)}.
         *
         * @param event the document change event
         */
        @Override default void changedUpdate(DocumentEvent event) { update(event); }
    }

    /**
     * Configures the layout, components, and default values of the login panel.
     */
    protected void init() {
        this.setLayout(new BorderLayout());
        if (showLoginButton) {
            this.setBorder(JBUI.Borders.empty(10, 20));
        } else {
            this.setBorder(JBUI.Borders.empty(0, 0));
        }

        vaultDnsField.getDocument().addDocumentListener((FieldListener) event -> resetConnectionResults());
        usernameField.getDocument().addDocumentListener((FieldListener) event -> resetConnectionResults());
        passwordField.getDocument().addDocumentListener((FieldListener) event -> resetConnectionResults());
        sessionIdField.getDocument().addDocumentListener((FieldListener) event -> {
            resetConnectionResults();
            if (ApiAccessTokens.isApiAccessToken(String.copyValueOf(sessionIdField.getPassword()))) {
                moveApiTokenFromSessionTab();
            }
        });
        apiTokenField.getDocument().addDocumentListener((FieldListener) event -> resetConnectionResults());
        apiTokenExpirationField.getDocument().addDocumentListener((FieldListener) event -> resetConnectionResults());
        apiTokenField.addFocusListener(new java.awt.event.FocusAdapter() {
            /**
             * Adds the {@code Bearer} prefix as soon as the user leaves the token field.
             *
             * @param event the focus event
             */
            @Override
            public void focusLost(java.awt.event.FocusEvent event) {
                if (ApiAccessTokens.isApiAccessToken(String.copyValueOf(apiTokenField.getPassword()))) {
                    normalizeApiTokenField();
                }
            }
        });
        apiTokenExpirationField.getEmptyText().setText("YYYY-MM-DD (optional)");
        apiTokenExpirationField.setFirstSelectableDaysFromToday(0);
        apiTokenField.getEmptyText().setText("Starts with veeva-vault-");

        addVisibilityToggle(passwordField);
        addVisibilityToggle(sessionIdField);
        addVisibilityToggle(apiTokenField);

        JBLabel usernameLabel = new JBLabel("Username:");
        usernameLabel.setIcon(AllIcons.General.ContextHelp);
        usernameLabel.setHorizontalTextPosition(SwingConstants.LEFT);
        usernameLabel.setToolTipText("Vault DNS and Username are case sensitive");
        
        JBPanel<?> userRow = new JBPanel<>(new BorderLayout());
        userRow.add(usernameField, BorderLayout.CENTER);

        JBPanel<?> passwordRow = new JBPanel<>(new BorderLayout());
        passwordRow.add(passwordField, BorderLayout.CENTER);

        JBPanel<?> sessionRow = new JBPanel<>(new BorderLayout());
        sessionRow.add(sessionIdField, BorderLayout.CENTER);

        basicAuthenticationPanel = FormBuilder.createFormBuilder()
                .addLabeledComponent(usernameLabel, userRow, 1, true)
                .addLabeledComponent(new JBLabel("Password:"), passwordRow, 1, true)
                .addComponentFillVertically(new JBPanel<>(), 0)
                .getPanel();
        basicAuthenticationPanel.setBorder(JBUI.Borders.empty(8, 0, 0, 0));

        sessionAuthenticationPanel = FormBuilder.createFormBuilder()
                .addLabeledComponent(new JBLabel("Session ID:"), sessionRow, 1, true)
                .addComponentFillVertically(new JBPanel<>(), 0)
                .getPanel();
        sessionAuthenticationPanel.setBorder(JBUI.Borders.empty(8, 0, 0, 0));

        JBPanel<?> apiTokenRow = new JBPanel<>(new BorderLayout());
        apiTokenRow.add(apiTokenField, BorderLayout.CENTER);

        JBLabel apiTokenLabel = new JBLabel("API Token:");
        apiTokenLabel.setIcon(AllIcons.General.ContextHelp);
        apiTokenLabel.setHorizontalTextPosition(SwingConstants.LEFT);
        apiTokenLabel.setToolTipText("Paste a token that starts with veeva-vault-. The Bearer prefix is added automatically.");

        JBLabel apiTokenExpirationLabel = new JBLabel("Expires on:");
        apiTokenExpirationLabel.setIcon(AllIcons.General.ContextHelp);
        apiTokenExpirationLabel.setHorizontalTextPosition(SwingConstants.LEFT);
        apiTokenExpirationLabel.setToolTipText("Optional. The last day the token is valid, as shown on your Vault profile."
                + " You're reminded to renew it " + ApiAccessTokens.RENEWAL_WINDOW_DAYS + " days before."
                + " If it's your only token, the date is read from Vault.");

        JBPanel<?> apiTokenExpirationRow = new JBPanel<>(new BorderLayout());
        apiTokenExpirationRow.add(apiTokenExpirationField, BorderLayout.WEST);

        tokenRecoveryLink.setFont(JBUI.Fonts.smallFont());
        tokenRecoveryLink.setToolTipText("Sign in once with your username and password, create a new API access token,"
                + " and update the saved credential that holds the old one");
        tokenRecoveryLink.setVisible(tokenRecoveryHandler != null);

        apiTokenAuthenticationPanel = FormBuilder.createFormBuilder()
                .addLabeledComponent(apiTokenLabel, apiTokenRow, 1, true)
                .addLabeledComponent(apiTokenExpirationLabel, apiTokenExpirationRow, 1, true)
                .addComponentToRightColumn(tokenRecoveryLink, 4)
                .addComponentFillVertically(new JBPanel<>(), 0)
                .getPanel();
        apiTokenAuthenticationPanel.setBorder(JBUI.Borders.empty(8, 0, 0, 0));

        authenticationTabs.addTab(Vault.AuthenticationType.BASIC.getDisplayName(), basicAuthenticationPanel);
        authenticationTabs.addTab(Vault.AuthenticationType.SESSION_ID.getDisplayName(), sessionAuthenticationPanel);
        authenticationTabs.addTab(Vault.AuthenticationType.API_TOKEN.getDisplayName(), apiTokenAuthenticationPanel);
        authenticationTabs.setToolTipTextAt(API_TOKEN_TAB, "Sign in with a Vault API access token");

        AppSettings.AppState appState = Objects.requireNonNull(AppSettings.getInstance().getState());

        JBLabel vaultDnsLabel = new JBLabel("Vault DNS:");
        vaultDnsLabel.setIcon(AllIcons.General.ContextHelp);
        vaultDnsLabel.setHorizontalTextPosition(SwingConstants.LEFT);
        vaultDnsLabel.setToolTipText("Navigate to Vault Toolbox settings and check for Allow All Certificates checkbox if you want to authenticate to PVM");
        
        JBPanel<?> dnsRow = new JBPanel<>(new BorderLayout(4, 0));
        dnsRow.add(vaultDnsField, BorderLayout.CENTER);
        dnsRow.add(buildCredentialPickerIcon(), BorderLayout.EAST);
        
        messageArea.setEditable(false);
        messageArea.setOpaque(false);
        messageArea.setLineWrap(true);
        messageArea.setWrapStyleWord(true);
        messageArea.setFont(UIManager.getFont("Label.font"));
        messageArea.setVisible(false);

        loginPanel.setMaximumSize(new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));
        loginPanel.setBorder(JBUI.Borders.emptyTop(10));

        if (showLoginButton) {
            java.awt.event.ActionListener enterListener = event -> {
                if (loginButton != null && loginButton.isEnabled()) {
                    doAsyncLogin(null, null);
                }
            };
            vaultDnsField.addActionListener(enterListener);
            usernameField.addActionListener(enterListener);
            passwordField.addActionListener(enterListener);
            sessionIdField.addActionListener(enterListener);
            apiTokenField.addActionListener(enterListener);
            apiTokenExpirationField.addActionListener(enterListener);

            loginButton.addActionListener(event -> this.doAsyncLogin(null, null));
            JBPanel<?> buttonRow = new JBPanel<>(new BorderLayout());
            buttonRow.setBorder(JBUI.Borders.empty(0, -2, 0, 10));
            buttonRow.add(loginButton, BorderLayout.CENTER);
            
            loginPanel.add(buttonRow, BorderLayout.NORTH);
            loginPanel.add(messageArea, BorderLayout.CENTER);
        } else {
            loginPanel.add(messageArea, BorderLayout.CENTER);
            loginPanel.setVisible(false);
        }

        JPanel formPanel = FormBuilder.createFormBuilder()
                .addLabeledComponent(vaultDnsLabel, dnsRow, 1, true)
                .addComponent(authenticationTabs)
                .addComponentToRightColumn(loginPanel)
                .addComponentFillVertically(new JBPanel<>(), 0)
                .getPanel();

        this.add(formPanel, BorderLayout.CENTER);

        SavedCredential defaultCredential = appState.savedCredentials.stream()
                .filter(credential -> credential.isDefault).findFirst().orElse(null);

        if (defaultCredential != null) {
            loadSavedCredential(defaultCredential);
        } else if (toolboxProject.isToolboxEnabled()) {
            Vault currentVault = toolboxProject.getActiveVault();
            if (currentVault != null && currentVault.getVaultDNS() != null) {
                setFieldValues(currentVault.getAuthenticationType(), currentVault.getVaultDNS());
            } else {
                setFieldValues(appState.authenticationType, appState.vaultDNS);
            }
        } else {
            setFieldValues(appState.authenticationType, appState.vaultDNS);
        }
    }

    /**
     * Injects a visibility toggle icon into a password field.
     *
     * @param field The password field to decorate.
     */
    private void addVisibilityToggle(JPasswordField field) {
        char defaultEchoChar = field.getEchoChar();

        JLabel toggleIcon = new JLabel(AllIcons.Actions.Show) {
            /**
             * Paints the eye icon dimmed while the password is masked and at full strength while it is shown.
             *
             * @param graphics the graphics context to paint with
             */
            @Override
            protected void paintComponent(Graphics graphics) {
                Graphics2D graphics2d = (Graphics2D) graphics.create();
                if (field.getEchoChar() != 0) {
                    graphics2d.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.4f));
                }
                super.paintComponent(graphics2d);
                graphics2d.dispose();
            }
        };

        toggleIcon.setToolTipText("Show Password");
        toggleIcon.setCursor(new Cursor(Cursor.HAND_CURSOR));

        toggleIcon.addMouseListener(new java.awt.event.MouseAdapter() {
            /**
             * Switches the field between showing and masking the password and updates the tooltip to match.
             *
             * @param event the mouse click on the toggle icon
             */
            @Override
            public void mouseClicked(java.awt.event.MouseEvent event) {
                if (field.getEchoChar() == 0) {
                    field.setEchoChar(defaultEchoChar);
                    toggleIcon.setToolTipText("Show Password");
                } else {
                    field.setEchoChar((char) 0);
                    toggleIcon.setToolTipText("Hide Password");
                }
                toggleIcon.repaint();
            }
        });

        Border currentBorder = field.getBorder();
        field.setBorder(BorderFactory.createCompoundBorder(currentBorder, JBUI.Borders.emptyRight(28)));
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
                int height = field.getHeight();
                int width = field.getWidth();
                Dimension preferredSize = toggleIcon.getPreferredSize();
                int iconWidth = preferredSize.width > 0 ? preferredSize.width : 16;
                int iconHeight = preferredSize.height > 0 ? preferredSize.height : 16;
                toggleIcon.setBounds(width - iconWidth - 10, (height - iconHeight) / 2, iconWidth, iconHeight);
            }
        });
    }

    /**
     * Sets the UI field values based on stored settings or vault configuration.
     *
     * @param authenticationType The authentication type.
     * @param vaultDNS           The Vault DNS.
     */
    private void setFieldValues(Vault.AuthenticationType authenticationType, String vaultDNS) {
        SavedCredential savedCredential = AppSettings.findCredentialByDns(vaultDNS);
        if (savedCredential != null) {
            loadSavedCredential(savedCredential);
            return;
        }
        vaultDnsField.setText(vaultDNS);
        if (BASIC.equals(authenticationType)) {
            authenticationTabs.setSelectedIndex(BASIC_TAB);
        } else if (SESSION_ID.equals(authenticationType)) {
            authenticationTabs.setSelectedIndex(SESSION_TAB);
        } else if (API_TOKEN.equals(authenticationType)) {
            authenticationTabs.setSelectedIndex(API_TOKEN_TAB);
        }
    }

    /**
     * Builds the credential picker icon for selecting saved credentials.
     *
     * @return The credential picker icon.
     */
    private JLabel buildCredentialPickerIcon() {
        JLabel icon = new JLabel(AllIcons.General.ArrowDown) {
            boolean hovered = false;
            boolean pressed = false;

            {
                JLabel pickerIcon = this;
                addMouseListener(new java.awt.event.MouseAdapter() {
                    /**
                     * Shows the hover background when the pointer enters the icon.
                     *
                     * @param event the mouse event
                     */
                    @Override public void mouseEntered(java.awt.event.MouseEvent event) { hovered = true; repaint(); }

                    /**
                     * Clears the hover and pressed backgrounds when the pointer leaves the icon.
                     *
                     * @param event the mouse event
                     */
                    @Override public void mouseExited(java.awt.event.MouseEvent event)  { hovered = false; pressed = false; repaint(); }

                    /**
                     * Shows the pressed background while the mouse button is held down on the icon.
                     *
                     * @param event the mouse event
                     */
                    @Override public void mousePressed(java.awt.event.MouseEvent event) { pressed = true; repaint(); }

                    /**
                     * Clears the pressed background when the mouse button is released.
                     *
                     * @param event the mouse event
                     */
                    @Override public void mouseReleased(java.awt.event.MouseEvent event){ pressed = false; repaint(); }

                    /**
                     * Opens the popup listing the saved credentials below the icon.
                     *
                     * @param event the mouse click on the icon
                     */
                    @Override public void mouseClicked(java.awt.event.MouseEvent event) {
                        AppSettings.AppState state = AppSettings.getInstance().getState();
                        showCredentialPopup(pickerIcon, state != null ? state.savedCredentials : java.util.Collections.emptyList());
                    }
                });
            }

            /**
             * Paints a rounded hover or pressed background behind the arrow icon, then the icon itself.
             *
             * @param graphics the graphics context to paint with
             */
            @Override
            protected void paintComponent(Graphics graphics) {
                if (hovered || pressed) {
                    Graphics2D graphics2d = (Graphics2D) graphics.create();
                    graphics2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    String key = pressed ? "ActionButton.pressedBackground" : "ActionButton.hoverBackground";
                    Color backgroundColor = UIManager.getColor(key);
                    if (backgroundColor == null) {
                        backgroundColor = new JBColor(new Color(0, 0, 0, pressed ? 50 : 25),
                                         new Color(255, 255, 255, pressed ? 50 : 25));
                    }
                    graphics2d.setColor(backgroundColor);
                    graphics2d.fillRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 6, 6);
                    graphics2d.dispose();
                }
                super.paintComponent(graphics);
            }
        };
        icon.setBorder(JBUI.Borders.empty(2, 4, 2, 4));
        icon.setCursor(new Cursor(Cursor.HAND_CURSOR));
        icon.setToolTipText("Load saved credential");
        return icon;
    }

    /**
     * Shows the saved credentials below the picker button, with their details, so the user can load one or start
     * a new credential.
     *
     * @param invoker          the component that invoked the popup
     * @param savedCredentials the saved credentials
     */
    private void showCredentialPopup(Component invoker, List<SavedCredential> savedCredentials) {
        SavedCredentialPicker.show(invoker, savedCredentials, loadedCredential, this::loadSavedCredential,
                this::clearCredential);
    }

    /**
     * Clears the currently loaded credential and resets the UI fields.
     */
    private void clearCredential() {
        loadedCredential = null;
        loadedApiToken = null;
        vaultDnsField.setText("");
        usernameField.setText("");
        passwordField.setText("");
        sessionIdField.setText("");
        apiTokenField.setText("");
        apiTokenExpirationField.setText("");
    }

    /**
     * Loads a saved credential into the UI fields. Clears the secret fields first so a secret from a
     * previously loaded credential never stays in the form, then looks up the saved secret on a pooled
     * thread and fills it in only if the same credential is still loaded when the lookup returns.
     *
     * @param credential The credential to load.
     */
    private void loadSavedCredential(SavedCredential credential) {
        loadedCredential = credential;
        loadedApiToken = null;
        passwordField.setText("");
        sessionIdField.setText("");
        apiTokenField.setText("");
        apiTokenExpirationField.setText("");
        vaultDnsField.setText(credential.vaultDNS != null ? credential.vaultDNS : "");

        Vault.AuthenticationType authenticationType = credential.authenticationType != null
                ? credential.authenticationType : Vault.AuthenticationType.BASIC;
        if (authenticationType == Vault.AuthenticationType.API_TOKEN) {
            authenticationTabs.setSelectedIndex(API_TOKEN_TAB);
            apiTokenExpirationField.setText(credential.apiTokenExpirationDate != null ? credential.apiTokenExpirationDate : "");
        } else if (authenticationType == Vault.AuthenticationType.SESSION_ID) {
            authenticationTabs.setSelectedIndex(SESSION_TAB);
        } else {
            authenticationTabs.setSelectedIndex(BASIC_TAB);
            usernameField.setText(credential.username != null ? credential.username : "");
        }

        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            String secret = VaultCredentialManager.getSecretById(credential.id, authenticationType);
            ApplicationManager.getApplication().invokeLater(() -> {
                if (secret == null || loadedCredential != credential) return;
                if (authenticationType == Vault.AuthenticationType.API_TOKEN) {
                    loadedApiToken = ApiAccessTokens.toAuthorizationValue(secret);
                    apiTokenField.setText(loadedApiToken);
                } else if (authenticationType == Vault.AuthenticationType.SESSION_ID) {
                    sessionIdField.setText(secret);
                } else {
                    passwordField.setText(secret);
                }
            }, com.intellij.openapi.application.ModalityState.any());
        });
    }
}
