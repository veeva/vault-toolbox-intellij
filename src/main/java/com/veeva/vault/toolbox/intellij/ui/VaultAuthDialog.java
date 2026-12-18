package com.veeva.vault.toolbox.intellij.ui;

import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.veeva.vault.toolbox.core.api.VaultSignIn;
import com.veeva.vault.toolbox.core.auth.ApiAccessTokens;
import com.veeva.vault.toolbox.intellij.credentials.BasicAuth;
import com.veeva.vault.toolbox.intellij.credentials.VaultCredentialManager;
import com.veeva.vault.toolbox.intellij.project.ToolboxProject;
import com.veeva.vault.toolbox.intellij.settings.AppSettings;
import com.veeva.vault.toolbox.intellij.settings.SavedCredential;
import com.veeva.vault.toolbox.intellij.settings.Vault;
import com.veeva.vault.vapil.api.client.VaultClient;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.util.Objects;
import java.util.concurrent.*;

/**
 * Dialog for Vault authentication.
 */
public class VaultAuthDialog extends DialogWrapper {

    private final Project project;
    private final ToolboxProject toolboxProject;
    private final String dns;

    private LoginPanel loginPanel;
    private VaultClient authenticatedClient;

    /**
     * Authenticates against a known vault DNS.
     *
     * @param project        the IDE project
     * @param toolboxProject the current toolbox project
     * @param dns            the Vault DNS
     */
    public VaultAuthDialog(Project project, ToolboxProject toolboxProject, String dns) {
        super(project, false);
        this.project = project;
        this.toolboxProject = toolboxProject;
        this.dns = dns;
        setTitle("Authenticate — " + dns);
        setOKButtonText("Sign In");
        init();
    }

    /**
     * Prompts for sign-in to a new environment, requiring the DNS to be entered.
     *
     * @param project        the IDE project
     * @param toolboxProject the current toolbox project
     */
    public VaultAuthDialog(Project project, ToolboxProject toolboxProject) {
        super(project, false);
        this.project = project;
        this.toolboxProject = toolboxProject;
        this.dns = null;
        setTitle("Sign In to New Environment");
        setOKButtonText("Sign In");
        init();
    }

    /**
     * Creates the center panel for the dialog.
     *
     * @return the center panel
     */
    @Override
    protected @Nullable JComponent createCenterPanel() {
        loginPanel = new LoginPanel(toolboxProject, false);
        if (dns != null) {
            loginPanel.vaultDnsField.setText(dns);
            loginPanel.vaultDnsField.setEditable(false);
        }
        return loginPanel;
    }

    /**
     * Gets the preferred focused component.
     *
     * @return the focused component
     */
    @Override
    public @Nullable JComponent getPreferredFocusedComponent() {
        if (loginPanel == null) return null;
        return dns != null ? loginPanel.usernameField : loginPanel.vaultDnsField;
    }

    /**
     * Handles the OK action, validating and authenticating.
     */
    @Override
    protected void doOKAction() {
        setErrorText(null);

        var validation = loginPanel.validateForm();
        if (validation != null) {
            setErrorText(validation.message, validation.component);
            return;
        }

        LoginPanel.LoginCredentials loginCredentials = loginPanel.extractCredentials();
        if (!loginCredentials.isValid) return;

        String effectiveDns = dns != null ? dns : loginCredentials.vaultDns.trim();

        final VaultClient[] result = {null};
        final String[] errorMessage = {null};

        ProgressManager.getInstance().runProcessWithProgressSynchronously(() -> {
            try {
                result[0] = buildVaultClient(effectiveDns, loginCredentials.isBasicAuthentication,
                        loginCredentials.username  != null ? loginCredentials.username  : "",
                        loginCredentials.password  != null ? loginCredentials.password  : "",
                        loginCredentials.isBasicAuthentication ? "" : loginCredentials.secret());
            } catch (Exception authenticationFailure) {
                errorMessage[0] = authenticationFailure.getMessage();
            }
        }, "Authenticating " + effectiveDns, false, project);

        if (errorMessage[0] != null) { setErrorText("Connection failed: " + errorMessage[0]); return; }
        if (!VaultSignIn.isSignedIn(result[0])) {
            setErrorText("Authentication failed. Check your credentials."); return;
        }

        loginCredentials.vaultDns = effectiveDns;
        if (loginCredentials.authenticationType == Vault.AuthenticationType.SESSION_ID
                && ApiAccessTokens.isApiAccessToken(loginCredentials.sessionId)) {
            loginCredentials.authenticationType = Vault.AuthenticationType.API_TOKEN;
            loginCredentials.apiToken = ApiAccessTokens.toAuthorizationValue(loginCredentials.sessionId);
        }
        LoginPanel.PendingCredentialSave pending = LoginPanel.checkCredentialForSave(loginCredentials, loginPanel.loadedCredential);
        if (pending != null) {
            pending.signedInClient = result[0];
            toolboxProject.promptToSaveCredential(pending);
        }

        authenticatedClient = result[0];
        super.doOKAction();
    }

    /**
     * Gets the authenticated client.
     *
     * @return the authenticated client
     */
    public @Nullable VaultClient getAuthenticatedClient() { return authenticatedClient; }

    /**
     * Gets the authenticated DNS.
     *
     * @return the authenticated DNS
     */
    public @Nullable String getAuthenticatedDns() {
        if (dns != null) return dns;
        return loginPanel != null ? loginPanel.vaultDnsField.getText().trim() : null;
    }

    /**
     * Tries to auto-login based on saved credentials.
     *
     * @param dns the Vault DNS
     * @return a valid VaultClient if successful, otherwise null
     */
    static @Nullable VaultClient tryAutoLogin(String dns) {
        SavedCredential savedCredential = AppSettings.findCredentialByDns(dns);
        if (savedCredential == null) return null;
        if (savedCredential.authenticationType == Vault.AuthenticationType.BASIC) {
            BasicAuth saved = VaultCredentialManager.getUsernamePasswordById(savedCredential.id);
            if (saved != null && saved.getUsername() != null) {
                VaultClient client = buildVaultClient(dns, true,
                        saved.getUsername(), saved.getPassword() != null ? saved.getPassword() : "", "");
                if (VaultSignIn.isSignedIn(client)) return client;
            }
        } else {
            String session = VaultCredentialManager.getSecretById(savedCredential.id, savedCredential.authenticationType);
            if (session != null && !session.isBlank()) {
                VaultClient client = buildVaultClient(dns, false, "", "", session);
                if (VaultSignIn.isSignedIn(client)) return client;
            }
        }
        return null;
    }

    /**
     * Builds and authenticates a VaultClient.
     *
     * @param dns                   the Vault DNS
     * @param isBasicAuthentication true for a username and password, false for a session ID or API access token
     * @param username              the username
     * @param password              the password
     * @param sessionId             the session ID, or an API access token with or without the {@code Bearer} prefix
     * @return the authenticated VaultClient
     */
    static @Nullable VaultClient buildVaultClient(String dns, boolean isBasicAuthentication,
            String username, String password, String sessionId) {
        try {
            AppSettings.AppState state = Objects.requireNonNull(AppSettings.getInstance().getState());
            boolean allowAllCertificates = state.allowAllCertificates;
            int timeout = state.connectionTimeout > 0 ? state.connectionTimeout : 15;

            ExecutorService executor = Executors.newSingleThreadExecutor();
            Future<VaultClient> future = executor.submit(() -> {
                if (isBasicAuthentication) {
                    var builder = VaultClient.newClientBuilder(VaultClient.AuthenticationType.BASIC)
                            .withVaultClientId(ToolboxProject.CLIENT_ID)
                            .withVaultDNS(dns.trim())
                            .withVaultUsername(username)
                            .withVaultPassword(password);
                    if (allowAllCertificates) builder.withAllowAllCertificates(true);
                    return builder.build();
                } else {
                    var builder = VaultSignIn.builderFor(sessionId)
                            .withVaultClientId(ToolboxProject.CLIENT_ID)
                            .withVaultDNS(dns.trim());
                    if (allowAllCertificates) builder.withAllowAllCertificates(true);
                    return VaultSignIn.build(builder);
                }
            });
            try {
                return future.get(timeout, TimeUnit.SECONDS);
            } catch (TimeoutException timeoutFailure) {
                future.cancel(true);
                return null;
            } catch (ExecutionException executionFailure) {
                return null;
            } finally {
                executor.shutdownNow();
            }
        } catch (Exception clientBuildFailure) {
            return null;
        }
    }
}
