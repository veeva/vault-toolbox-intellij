package com.veeva.vault.toolbox.intellij.project;

import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.VirtualFileManager;
import com.intellij.openapi.wm.ToolWindow;
import com.veeva.vault.toolbox.core.utils.VaultDisplayNames;
import com.veeva.vault.toolbox.core.api.ApiVersionsRequest;
import com.veeva.vault.toolbox.core.api.VaultApiVersion;
import com.veeva.vault.toolbox.core.api.VaultSignIn;
import com.veeva.vault.toolbox.core.api.VersionedVaultClient;
import com.veeva.vault.toolbox.core.auth.ApiAccessTokenRecord;
import com.veeva.vault.toolbox.core.auth.ApiAccessTokenRequest;
import com.veeva.vault.toolbox.core.auth.ApiAccessTokens;
import com.veeva.vault.toolbox.intellij.credentials.ApiAccessTokenSession;
import com.veeva.vault.toolbox.intellij.credentials.BasicAuth;
import com.veeva.vault.toolbox.intellij.credentials.VaultCredentialManager;
import com.veeva.vault.toolbox.intellij.listeners.ConnectionListener;
import com.veeva.vault.toolbox.intellij.settings.*;
import com.veeva.vault.toolbox.intellij.ui.ApiAccessTokenRenewal;
import com.veeva.vault.toolbox.intellij.ui.ApiVersionPicker;
import com.veeva.vault.toolbox.intellij.ui.LoginDialog;
import com.veeva.vault.toolbox.intellij.ui.Message;
import com.veeva.vault.vapil.api.client.VaultClient;
import com.veeva.vault.vapil.api.model.common.User;
import com.veeva.vault.vapil.api.model.response.ApiVersionResponse;
import com.veeva.vault.vapil.api.model.response.AuthenticationResponse;
import com.veeva.vault.vapil.api.model.response.DomainResponse;
import com.veeva.vault.vapil.api.model.response.QueryResponse;
import com.veeva.vault.vapil.api.model.response.UserRetrieveResponse;
import com.veeva.vault.vapil.api.model.response.VaultResponse;
import com.veeva.vault.vapil.api.request.AuthenticationRequest;
import com.veeva.vault.vapil.api.request.DomainRequest;
import com.veeva.vault.vapil.api.request.UserRequest;
import com.veeva.vault.vapil.connector.HttpRequestConnector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.lang.reflect.Field;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

/**
 * Manages the lifecycle and state of a Vault Toolbox project within IntelliJ.
 * This includes connection state, settings management, and integration with the IDE's UI components.
 */
public class ToolboxProject {

    private static final Logger logger = LoggerFactory.getLogger(ToolboxProject.class);

    public static final String CLIENT_ID = "veeva-vault-toolbox-intellij";
    public static final String SETTING_FILE_NAME = "vault-toolbox.json";
    public static final int MAX_FAILED_ATTEMPTS = 3;
    public static final int SLEEP_WAIT = 500;

    private final Project project;
    /**
     * Notified of sign-ins and sign-outs. Copy-on-write, because sign-ins notify from background threads while
     * widgets register and leave on the EDT.
     */
    private final List<ConnectionListener> connectionListeners = new java.util.concurrent.CopyOnWriteArrayList<>();
    /** Called on the event dispatch thread whenever the details of the current API token change. */
    private final List<Runnable> apiAccessTokenListeners = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final VaultSettings vaultSettings;
    private final FileSettings fileSettings;
    private final File settingsFile;

    private VaultClient vaultClient;
    private volatile User vaultUser;
    private volatile Integer vaultId;
    private volatile String vaultRelease;
    /** The API versions the connected Vault supports, newest first; {@code null} until read from Vault. */
    private volatile List<VaultApiVersion> supportedApiVersions;
    /** Why the last read of the supported API versions failed, or {@code null} after a successful read. */
    private volatile String supportedApiVersionsFailure;
    /** Called on the event dispatch thread whenever the API version of the connection changes. */
    private final List<Runnable> apiVersionListeners = new java.util.concurrent.CopyOnWriteArrayList<>();
    /** The saved API version the connected Vault did not support at sign-in, while the default is used instead. */
    private volatile VaultApiVersion unsupportedSavedApiVersion;
    private volatile DomainResponse domainInformation;
    /** Failed password sign-ins per Vault and username since the last disconnect, keyed by {@link #passwordAccountKey}. */
    private final Map<String, Integer> failedPasswordAttempts = new java.util.concurrent.ConcurrentHashMap<>();
    private ToolboxSettings toolboxSettings;
    private ToolWindow toolWindow;
    private final AtomicBoolean handlingSessionExpiration = new AtomicBoolean(false);
    private volatile ApiAccessTokenSession apiAccessTokenSession;

    private java.util.function.Consumer<com.veeva.vault.toolbox.intellij.ui.LoginPanel.PendingCredentialSave> credentialSavePromptHandler;
    private Runnable loginTabSwitchHandler;

    /**
     * Sets the handler for switching to the login tab.
     *
     * @param handler the runnable handler
     */
    public void setLoginTabSwitchHandler(Runnable handler) {
        this.loginTabSwitchHandler = handler;
    }

    /**
     * Requests a switch to the login tab.
     */
    public void requestLoginTabSwitch() {
        if (loginTabSwitchHandler != null) {
            loginTabSwitchHandler.run();
        } else {
            connectWithDialog();
        }
    }

    /**
     * Sets the handler for prompting credential saves.
     *
     * @param handler the consumer handler
     */
    public void setCredentialSavePromptHandler(java.util.function.Consumer<com.veeva.vault.toolbox.intellij.ui.LoginPanel.PendingCredentialSave> handler) {
        this.credentialSavePromptHandler = handler;
    }

    /**
     * Prompts the user to save the pending credential. When the login is for the Vault this project is connected
     * to and carries no client of its own, the project's client is attached so the prompt can suggest a label
     * from the Vault name.
     *
     * @param pending the pending credential save
     */
    public void promptToSaveCredential(com.veeva.vault.toolbox.intellij.ui.LoginPanel.PendingCredentialSave pending) {
        attachClientIfSameVault(pending);
        if (credentialSavePromptHandler != null) {
            credentialSavePromptHandler.accept(pending);
        } else {
            com.veeva.vault.toolbox.intellij.ui.LoginPanel.promptToSaveCredential(null, pending);
        }
    }

    /**
     * Attaches this project's client to a login that has none, when the login is for the connected Vault.
     *
     * @param pending the login about to be offered for saving
     */
    public void attachClientIfSameVault(com.veeva.vault.toolbox.intellij.ui.LoginPanel.PendingCredentialSave pending) {
        String connectedDns = getVaultDNS();
        if (pending != null && pending.signedInClient == null && connectedDns != null
                && connectedDns.equalsIgnoreCase(pending.vaultDns)) {
            pending.signedInClient = vaultClient;
        }
    }

    /**
     * Constructs a new ToolboxProject instance for the given IntelliJ project.
     *
     * @param project the IntelliJ project
     */
    private ToolboxProject(Project project) {
        this.project = project;
        this.vaultSettings = VaultSettings.getInstance(project);
        this.fileSettings = FileSettings.getInstance(project);
        this.settingsFile = new File(project.getBasePath(), SETTING_FILE_NAME);
        this.toolboxSettings = ToolboxSettings.load(settingsFile);
        init();
    }

    /**
     * Checks if the toolbox is currently enabled for this project.
     *
     * @return true if toolbox settings are loaded, false otherwise.
     */
    public boolean isToolboxEnabled() {
        if (toolboxSettings == null) {
            logger.warn("Toolbox project settings are null");
        }
        return toolboxSettings != null;
    }

    /**
     * Initializes or updates the toolbox project link, ensuring settings are loaded and UI components are shown.
     */
    public void linkProject() {
        logger.debug("Linking toolbox project");
        if (settingsFile.exists()) {
            toolboxSettings = ToolboxSettings.load(settingsFile);
        } else {
            toolboxSettings = new ToolboxSettings();
            toolboxSettings.save(settingsFile);
        }
        this.showToolWindow();
        this.saveAsync();
    }

    /**
     * Unlinks the toolbox from the project, disconnecting active sessions and hiding UI components. The
     * settings file is what marks a project as linked, so it is deleted; otherwise the project would be
     * linked again the next time it opens.
     */
    public void unlinkProject() {
        logger.debug("Unlinking toolbox project");
        this.disconnect();
        this.toolboxSettings = null;
        this.hideToolWindow();
        if (settingsFile.exists() && !settingsFile.delete()) {
            logger.warn("Could not delete toolbox settings file {}", settingsFile);
        }
        this.refresh();
    }

    /**
     * Checks if there is an active and authenticated session with Vault.
     *
     * @return true if connected with a session ID or an accepted API access token.
     */
    public boolean isConnected() {
        return VaultSignIn.isSignedIn(vaultClient);
    }

    /**
     * Ensures a connection is active before proceeding with a request.
     * If not connected, prompts the user with a login dialog.
     *
     * @return true if connection is established or already active.
     */
    public boolean prepareRequest() {
        if (VaultSignIn.isSignedIn(vaultClient)) {
            return true;
        }
        return connectWithDialog();
    }

    /**
     * Ensures a connection is active, like {@link #prepareRequest()}, but can be called from a
     * background task: if a login dialog is needed, it is shown on the UI thread and this method
     * waits for it.
     *
     * @return true if a connection is established or already active.
     */
    public boolean prepareRequestFromBackground() {
        if (isConnected()) {
            return true;
        }
        if (ApplicationManager.getApplication().isDispatchThread()) {
            return prepareRequest();
        }
        AtomicBoolean connected = new AtomicBoolean();
        ApplicationManager.getApplication().invokeAndWait(() -> connected.set(prepareRequest()), ModalityState.any());
        return connected.get();
    }

    /**
     * Creates a new message instance associated with this project.
     *
     * @return a new Message object.
     */
    public Message newMessage() {
        return new Message(this);
    }

    /**
     * Gets the IntelliJ project associated with this instance.
     *
     * @return the IntelliJ project.
     */
    public Project getProject() {
        return project;
    }

    /**
     * Gets the directory where toolbox-specific files are stored.
     *
     * @return the toolbox directory File, or null if toolbox is disabled.
     */
    public File getToolboxDirectory() {
        if (toolboxSettings != null) {
            return new File(project.getBasePath(), toolboxSettings.getToolboxPath());
        }
        return null;
    }

    /**
     * Gets the directory for storing configuration files.
     *
     * @return the configuration directory File, or null if toolbox is disabled.
     */
    public File getConfigDirectory() {
        if (toolboxSettings != null) {
            return new File(project.getBasePath(), toolboxSettings.getConfigPath());
        }
        return null;
    }

    /**
     * Sets the configuration directory based on a virtual file.
     *
     * @param virtualFile the virtual file representing the configuration directory.
     */
    public void setConfigDirectory(VirtualFile virtualFile) {
        if (toolboxSettings != null) {
            if (virtualFile != null && virtualFile.exists()) {
                String path = getRelativePath(virtualFile);
                toolboxSettings.setConfigPath(path);
            }
        } else {
            toolboxSettings.setConfigPath(null);
        }
    }

    /**
     * Gets the directory for storing log files.
     *
     * @return the logs directory File, or null if toolbox is disabled.
     */
    public File getLogsDirectory() {
        if (toolboxSettings != null) {
            return new File(project.getBasePath(), toolboxSettings.getLogsPath());
        }
        return null;
    }

    /**
     * Sets the logs directory based on a virtual file.
     *
     * @param virtualFile the virtual file representing the logs directory.
     */
    public void setLogsDirectory(VirtualFile virtualFile) {
        if (toolboxSettings != null) {
            if (virtualFile != null && virtualFile.exists()) {
                String path = getRelativePath(virtualFile);
                toolboxSettings.setLogsPath(path);
            }
        } else {
            toolboxSettings.setLogsPath(null);
        }
    }

    /**
     * Gets the directory for storing MDL files.
     *
     * @return the MDL directory File, or null if toolbox is disabled.
     */
    public File getMdlDirectory() {
        if (toolboxSettings != null) {
            return new File(project.getBasePath(), toolboxSettings.getMdlPath());
        }
        return null;
    }

    /**
     * Sets the MDL directory based on a virtual file.
     *
     * @param virtualFile the virtual file representing the MDL directory.
     */
    public void setMdlDirectory(VirtualFile virtualFile) {
        if (toolboxSettings != null) {
            if (virtualFile != null && virtualFile.exists()) {
                String path = getRelativePath(virtualFile);
                toolboxSettings.setMdlPath(path);
            }
        } else {
            toolboxSettings.setMdlPath(null);
        }
    }

    /**
     * Gets the directory for storing VPK files.
     *
     * @return the VPK directory File, or null if toolbox is disabled.
     */
    public File getVpkDirectory() {
        if (toolboxSettings != null) {
            return new File(project.getBasePath(), toolboxSettings.getVpkPath());
        }
        return null;
    }

    /**
     * Sets the VPK directory based on a virtual file.
     *
     * @param virtualFile the virtual file representing the VPK directory.
     */
    public void setVpkDirectory(VirtualFile virtualFile) {
        if (toolboxSettings != null) {
            if (virtualFile != null && virtualFile.exists()) {
                String path = getRelativePath(virtualFile);
                toolboxSettings.setVpkPath(path);
            }
        } else {
            toolboxSettings.setVpkPath(null);
        }
    }

    /**
     * Gets the toolbox settings file.
     *
     * @return the settings file.
     */
    public File getSettingsFile() {
        return settingsFile;
    }

    /**
     * Gets the tool window associated with this project.
     *
     * @return the tool window.
     */
    public ToolWindow getToolWindow() {
        return toolWindow;
    }

    /**
     * Gets the currently active Vault configuration from settings.
     *
     * @return the active Vault, or null if none is set.
     */
    public Vault getActiveVault() {
        if (vaultSettings != null) {
            return vaultSettings.getActiveVault();
        }
        return null;
    }

    /**
     * Determines if the currently connected Vault is a Production Vault (excluding DEV/PVM domains).
     * Used to protect against irreversible actions in Production Vaults (e.g., Delete Jobs, MDL changes).
     *
     * @return true if logged into a Production Vault (excluding DEV/PVM domains), otherwise false.
     */
    public boolean isProductionVault() {
        if (isConnected()) {
            String domainType = getDomainType();
            if (domainType != null && domainType.equalsIgnoreCase("PRODUCTION")) {
                if (!isVaultDevOrPVMDomain(getVaultDNS())) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Determines if the given Vault DNS belongs to a development or PVM domain.
     *
     * @param vaultDNS the DNS to check
     * @return true if the Vault DNS contains 'vaultdev.com' or 'vaultpvm.com'.
     */
    private boolean isVaultDevOrPVMDomain(String vaultDNS) {
        if (vaultDNS != null) {
            String lowerCaseDns = vaultDNS.toLowerCase();
            return lowerCaseDns.contains("vaultdev.com") || lowerCaseDns.contains("vaultpvm.com");
        }
        return false;
    }

    /**
     * Determines if the given Vault DNS belongs to a PVM domain.
     *
     * @param vaultDNS the DNS to check
     * @return true if the Vault DNS contains 'vaultpvm.com'.
     */
    private boolean isVaultPVMDomain(String vaultDNS) {
        if (vaultDNS != null) {
            return vaultDNS.toLowerCase().contains("vaultpvm.com");
        }
        return false;
    }

    /**
     * Configures the tool window for this project and sets its initial visibility.
     *
     * @param toolWindow the IntelliJ ToolWindow.
     */
    public void setToolWindow(ToolWindow toolWindow) {
        this.toolWindow = toolWindow;
        if (toolWindow != null) {
            if (this.isToolboxEnabled()) {
                this.showToolWindow();
            } else {
                this.hideToolWindow();
            }
        }
    }

    /**
     * Registers a listener to be notified of connection state changes.
     *
     * @param connectionListener the listener to add.
     */
    public void addConnectionListener(ConnectionListener connectionListener) {
        connectionListeners.add(connectionListener);
    }

    /**
     * Removes a previously registered connection listener.
     *
     * @param connectionListener the listener to remove.
     */
    public void removeConnectionListener(ConnectionListener connectionListener) {
        connectionListeners.remove(connectionListener);
    }

    /**
     * Terminates the active session and notifies listeners.
     */
    public void disconnect() {
        try {
            failedPasswordAttempts.clear();
            vaultClient = null;
            vaultUser = null;
            vaultId = null;
            vaultRelease = null;
            supportedApiVersions = null;
            supportedApiVersionsFailure = null;
            unsupportedSavedApiVersion = null;
            domainInformation = null;
            apiAccessTokenSession = null;
            for (ConnectionListener connectionListener : connectionListeners) {
                logger.debug("Invoking disconnect listener " + connectionListener);
                connectionListener.disconnected();
            }
        } catch (Exception disconnectFailure) {
            logger.error(disconnectFailure.getMessage(), disconnectFailure);
        }
    }

    /**
     * Initializes the project instance, potentially performing an automatic connection if configured.
     */
    public void init() {
        try {
            logger.debug("ToolboxProject.Init " + project.getName());
            AppSettings.AppState appState = Objects.requireNonNull(AppSettings.getInstance().getState());

            String autoConnectCredentialId = null;
            if (appState.autoConnect) {
                Vault activeVault = isToolboxEnabled() ? getActiveVault() : null;
                SavedCredential autoConnectCredential = activeVault != null ? findSilentLoginCredential(activeVault) : null;
                if (autoConnectCredential != null && autoConnectCredential.authenticationType == Vault.AuthenticationType.API_TOKEN) {
                    autoConnectCredentialId = autoConnectCredential.id;
                }
                connectSilent();
            }
            com.veeva.vault.toolbox.intellij.ui.ApiAccessTokenRenewal.remindAboutSavedTokens(project, autoConnectCredentialId);
        } catch (Exception initializationFailure) {
            logger.error("Toolbox project initialization failed");
            logger.error(initializationFailure.getMessage(), initializationFailure);
        }
    }

    /**
     * Saves settings asynchronously and refreshes the file system.
     */
    public void saveAsync() {
        save();
    }

    /**
     * Saves the current toolbox settings to disk and triggers a file system refresh. An unlinked project has
     * no settings, so only the refresh runs.
     */
    public void save() {
        if (toolboxSettings != null) {
            toolboxSettings.save(settingsFile);
        }
        refresh();
    }

    /**
     * Triggers an asynchronous refresh of the virtual file system.
     */
    public void refresh() {
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            try {
                Thread.sleep(SLEEP_WAIT);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            VirtualFileManager.getInstance().asyncRefresh();
        });
    }

    /**
     * Makes the toolbox tool window available in the IDE.
     */
    public void showToolWindow() {
        if (toolWindow != null) {
            logger.debug("ToolboxProject.showToolWindow " + project.getName());
            toolWindow.setAvailable(true);
        } else {
            logger.debug("No tool window to show " + project.getName());
        }
    }

    /**
     * Hides the toolbox tool window from the IDE.
     */
    public void hideToolWindow() {
        if (toolWindow != null) {
            logger.debug("ToolboxProject.hideToolWindow " + project.getName());
            toolWindow.setAvailable(false);
        } else {
            logger.debug("No tool window to hide " + project.getName());
        }
    }

    /**
     * Gets the active Vault client.
     *
     * @return the vault client.
     */
    public VaultClient getVaultClient() {
        return vaultClient;
    }

    /**
     * Represents the result of a connection attempt.
     */
    public static class ConnectionResult {
        private boolean isConnected = false;
        private String errorMessage = null;

        /**
         * Creates a result that carries only whether the connection succeeded.
         *
         * @param isConnected {@code true} if the connection succeeded
         */
        public ConnectionResult(boolean isConnected) {
            this.isConnected = isConnected;
        }

        /**
         * Creates a failed result with a message to show the user.
         *
         * @param errorMessage the reason the connection failed
         */
        public ConnectionResult(String errorMessage) {
            this.errorMessage = errorMessage;
        }

        /**
         * Checks if the connection was successful.
         *
         * @return true if connected.
         */
        public boolean isConnected() {
            return isConnected;
        }

        /**
         * Checks if the connection attempt failed.
         *
         * @return true if there is an error message.
         */
        public boolean isFailure() {
            return errorMessage != null;
        }

        /**
         * Gets the error message if the connection failed.
         *
         * @return the error message, or null if successful.
         */
        public String getErrorMessage() {
            return errorMessage;
        }
    }

    /**
     * Attempts to connect to the active Vault using stored credentials without showing a dialog.
     */
    public void connectSilent() {
        if (!this.isToolboxEnabled()) return;
        Vault currentVault = getActiveVault();
        if (currentVault == null) return;

        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            SavedCredential saved = findSilentLoginCredential(currentVault);
            if (saved == null) return;

            String vaultDns = currentVault.getVaultDNS();
            boolean saveFlag = currentVault.getSaveSecret();
            if (saved.authenticationType == Vault.AuthenticationType.API_TOKEN) {
                String apiToken = VaultCredentialManager.getApiTokenById(saved.id);
                if (apiToken != null && !apiToken.isBlank()) {
                    connectWithApiToken(vaultDns, apiToken, saved.apiTokenName, parseSavedExpirationDate(saved), saveFlag);
                }
            } else if (saved.authenticationType == Vault.AuthenticationType.SESSION_ID) {
                String sessionId = VaultCredentialManager.getSessionIdById(saved.id);
                if (sessionId != null && !sessionId.isBlank()) {
                    connectWithSession(vaultDns, sessionId, saveFlag);
                }
            } else {
                BasicAuth basicAuthentication = VaultCredentialManager.getUsernamePasswordById(saved.id);
                if (basicAuthentication != null) {
                    connectWithBasic(vaultDns, basicAuthentication.getUsername(), basicAuthentication.getPassword(), saveFlag);
                }
            }
        });
    }

    /**
     * Picks the saved credential for an automatic sign-in. When several are saved for the Vault, the one with the
     * authentication type used last time wins, preferring the default credential; otherwise the default or first
     * credential for the Vault is used.
     *
     * @param currentVault the Vault this project last connected to
     * @return the credential to sign in with, or {@code null} when none is saved for the Vault
     */
    private static SavedCredential findSilentLoginCredential(Vault currentVault) {
        AppSettings.AppState appState = AppSettings.getInstance().getState();
        String vaultDns = currentVault.getVaultDNS();
        if (appState == null || vaultDns == null) return null;
        Vault.AuthenticationType lastUsedType = currentVault.getAuthenticationType();
        SavedCredential firstOfLastUsedType = null;
        for (SavedCredential credential : appState.savedCredentials) {
            if (!vaultDns.equalsIgnoreCase(credential.vaultDNS) || credential.authenticationType != lastUsedType) continue;
            if (credential.isDefault) return credential;
            if (firstOfLastUsedType == null) firstOfLastUsedType = credential;
        }
        return firstOfLastUsedType != null ? firstOfLastUsedType : AppSettings.findCredentialByDns(vaultDns);
    }

    /**
     * Reads the API access token expiration date stored with a saved credential.
     *
     * @param saved the saved credential
     * @return the date, or {@code null} when none is stored or the stored text is not a valid date
     */
    public static LocalDate parseSavedExpirationDate(SavedCredential saved) {
        if (saved == null) {
            return null;
        }
        try {
            return ApiAccessTokens.parseExpirationDate(saved.apiTokenExpirationDate).orElse(null);
        } catch (java.time.DateTimeException invalidDate) {
            return null;
        }
    }

    /**
     * Opens the login dialog to establish a connection.
     *
     * @return true if connection was successful.
     */
    public boolean connectWithDialog() {
        LoginDialog loginDialog = new LoginDialog(this);
        if (!this.isToolboxEnabled()) {
            if (!loginDialog.showAndGet()) {
                vaultClient = null;
            }
        } else {
            loginDialog.show();
        }

        return isConnected();
    }

    /**
     * Connects to Vault using Basic Authentication (username/password).
     *
     * @param vaultDNS     the DNS of the Vault.
     * @param username     the username.
     * @param password     the password.
     * @param savePassword whether to persist credentials.
     * @return a ConnectionResult indicating success or failure.
     */
    public ConnectionResult connectWithBasic(String vaultDNS, String username, String password, boolean savePassword) {
        try {
            if (AppSettings.restartRequired) {
                return new ConnectionResult("IntelliJ requires restart.");
            } else if (failedPasswordAttempts.getOrDefault(passwordAccountKey(vaultDNS, username), 0) < MAX_FAILED_ATTEMPTS) {

                forceResetVapilClient();

                AppSettings.AppState appState = Objects.requireNonNull(AppSettings.getInstance().getState());
                String exactDns = vaultDNS.trim();
                if (isVaultPVMDomain(exactDns) && !appState.allowAllCertificates) {
                    return new ConnectionResult("SSL certificate verification failed.");
                }
                boolean needsCertificateBypass = appState.allowAllCertificates;

                ApiVersionChoice apiVersionChoice = new ApiVersionChoice();
                ExecutorService executor = Executors.newSingleThreadExecutor();
                Future<VaultClient> future = executor.submit(() -> {
                    var builder = VaultClient.newClientBuilder(VaultClient.AuthenticationType.BASIC)
                            .withVaultClientId(ToolboxProject.CLIENT_ID)
                            .withVaultDNS(exactDns)
                            .withVaultUsername(username)
                            .withVaultPassword(password);

                    if (needsCertificateBypass) {
                        builder.withAllowAllCertificates(true);
                    }
                    return withSavedApiVersion(builder.build(), exactDns, apiVersionChoice);
                });

                VaultClient candidateClient;
                int timeoutSeconds = (appState.connectionTimeout > 0) ? appState.connectionTimeout : 15;
                try {
                    candidateClient = future.get(timeoutSeconds, TimeUnit.SECONDS);
                } catch (TimeoutException timedOut) {
                    future.cancel(true);
                    return new ConnectionResult("Connection timed out after " + timeoutSeconds + " seconds.");
                } catch (java.util.concurrent.ExecutionException clientBuildFailure) {
                    Throwable cause = clientBuildFailure.getCause();
                    if (cause instanceof Exception) {
                        throw (Exception) cause;
                    }
                    throw clientBuildFailure;
                } finally {
                    executor.shutdownNow();
                }

                AuthenticationResponse authenticationResponse = candidateClient.getAuthenticationResponse();

                if (VaultSignIn.isSignedIn(candidateClient)) {
                    vaultClient = candidateClient;
                    vaultUser = null;
                    vaultId = null;
                    vaultRelease = null;
                    supportedApiVersions = apiVersionChoice.supportedVersions;
                    supportedApiVersionsFailure = null;
                    unsupportedSavedApiVersion = null;
                    domainInformation = null;
                    failedPasswordAttempts.remove(passwordAccountKey(vaultDNS, username));
                    apiAccessTokenSession = null;

                    String storageDns = exactDns.toLowerCase();
                    vaultSettings.addVault(new Vault(
                            Vault.AuthenticationType.BASIC,
                            storageDns,
                            savePassword, true));
                    forgetUnsupportedSavedApiVersion(storageDns, apiVersionChoice);

                    invokeConnectionListeners();
                    logger.debug("Connected to Vault");
                    return new ConnectionResult(true);

                } else {
                    failedPasswordAttempts.merge(passwordAccountKey(vaultDNS, username), 1, Integer::sum);
                    if (authenticationResponse != null && authenticationResponse.getErrors() != null && !authenticationResponse.getErrors().isEmpty()) {
                        return new ConnectionResult(authenticationResponse.getErrors().get(0).getMessage());
                    } else {
                        return new ConnectionResult("Authentication failed. Please check your credentials and DNS.");
                    }
                }

            } else {
                return new ConnectionResult("Stopped after " + MAX_FAILED_ATTEMPTS + " failed password attempts for "
                        + username + " on " + vaultDNS.trim() + ", so that Vault does not lock the account."
                        + " Check the password by signing in to Vault in a browser, then restart the IDE to try again here,"
                        + " or sign in with a session ID or API access token.");
            }
        } catch (Exception connectionFailure) {
            logger.error(connectionFailure.getMessage(), connectionFailure);
            return handleConnectionException(connectionFailure);
        }
    }

    /**
     * Builds the key under which failed password sign-ins are counted, so mistakes for one account do not block
     * another. Only password sign-ins are counted, because they are what Vault locks accounts for.
     *
     * @param vaultDNS the Vault DNS
     * @param username the Vault username
     * @return the lowercased, trimmed DNS and username joined by a vertical bar
     */
    private static String passwordAccountKey(String vaultDNS, String username) {
        return (vaultDNS == null ? "" : vaultDNS.trim().toLowerCase(Locale.ROOT)) + "|"
                + (username == null ? "" : username.trim().toLowerCase(Locale.ROOT));
    }

    /**
     * Maps connection-related exceptions to user-friendly error messages.
     * Handles specific cases like unknown hosts, SSL issues, and VAPIL-specific failures.
     *
     * @param connectionFailure the exception that occurred during connection
     * @return a ConnectionResult containing the formatted error message
     */
    private ConnectionResult handleConnectionException(Exception connectionFailure) {
        Throwable cause = connectionFailure;
        while (cause != null) {
            if (cause instanceof java.net.UnknownHostException) {
                return new ConnectionResult("Could not resolve host. Please check your Vault DNS for typos or verify your VPN connection.");
            }
            if (cause instanceof java.net.ConnectException) {
                return new ConnectionResult("Connection refused. Please check your internet or VPN connection.");
            }
            if (cause instanceof javax.net.ssl.SSLHandshakeException) {
                return new ConnectionResult("SSL Verification Failed. Try enabling 'Allow All Certificates' in Settings.");
            }
            cause = cause.getCause();
        }

        String message = connectionFailure.getMessage();
        if (message != null) {
            if (message.contains("UnknownHostException") || message.contains("Unable to resolve host")) {
                return new ConnectionResult("Could not resolve host. Please check your Vault DNS for typos or verify your VPN connection.");
            }
            if (message.contains("SSLHandshakeException") || message.contains("PKIX path building failed")) {
                return new ConnectionResult("SSL Verification Failed. Try enabling 'Allow All Certificates' in Settings.");
            }
            if (message.contains("ConnectException") || message.contains("Connection refused") || message.contains("Connection timed out")) {
                return new ConnectionResult("Network connection failed. Please check your internet or VPN connection.");
            }
            if (connectionFailure instanceof NullPointerException && (message.contains("HttpResponseConnector.getResponse()") || message.contains("VaultResponse.setResponse(String)"))) {
                return new ConnectionResult("Could not connect to server. Please check your internet or VPN connection, and verify your Vault DNS.");
            }
            return new ConnectionResult(message);
        }

        if (connectionFailure instanceof NullPointerException) {
            return new ConnectionResult("Network connection failed. Please check your internet or VPN connection, and verify your Vault DNS.");
        }

        return new ConnectionResult("An unexpected error occurred.");
    }

    /**
     * Connects to Vault using an existing Session ID.
     *
     * @param vaultDNS      the DNS of the Vault.
     * @param sessionId     the session ID.
     * @param saveSessionId whether to persist the session ID.
     * @return a ConnectionResult indicating success or failure.
     */
    public ConnectionResult connectWithSession(String vaultDNS, String sessionId, boolean saveSessionId) {
        if (ApiAccessTokens.isApiAccessToken(sessionId)) {
            return connectWithApiToken(vaultDNS, sessionId, null, null, saveSessionId);
        }
        ConnectionResult result = connectWithAuthorizationValue(vaultDNS, sessionId, Vault.AuthenticationType.SESSION_ID,
                saveSessionId, () -> apiAccessTokenSession = null);
        if (result.isConnected()) {
            invokeConnectionListeners();
        }
        return result;
    }

    /**
     * Connects to Vault using an API access token. The {@code Bearer} keyword is added when it is missing.
     * When no expiration date is given and the user has exactly one active token, the date is read from Vault,
     * since that token must be the one in use. After connecting, the user is offered a renewal if the token
     * expires within {@link ApiAccessTokens#RENEWAL_WINDOW_DAYS} days.
     *
     * @param vaultDNS       the DNS of the Vault.
     * @param apiToken       the token, with or without the {@code Bearer} keyword.
     * @param tokenName      the token's name, or {@code null} when unknown.
     * @param expirationDate the last day the token is valid, or {@code null} when unknown.
     * @param saveToken      whether to persist the token.
     * @return a ConnectionResult indicating success or failure.
     */
    public ConnectionResult connectWithApiToken(String vaultDNS, String apiToken, String tokenName,
                                                LocalDate expirationDate, boolean saveToken) {
        String authorizationValue = ApiAccessTokens.toAuthorizationValue(apiToken);
        ApiAccessTokenSession tokenSession = new ApiAccessTokenSession(authorizationValue, tokenName, expirationDate,
                ApiAccessTokenSession.ExpirationSource.ENTERED);
        ConnectionResult result = connectWithAuthorizationValue(vaultDNS, authorizationValue,
                Vault.AuthenticationType.API_TOKEN, saveToken, () -> apiAccessTokenSession = tokenSession);
        if (!result.isConnected()) {
            return describeRejectedToken(result, expirationDate);
        }
        if (expirationDate == null) {
            detectTokenExpirationFromVault();
        }
        invokeConnectionListeners();
        ApiAccessTokenRenewal.promptIfRenewalDue(this);
        return result;
    }

    /**
     * Rewrites a failed token sign-in into a message about the token. Vault answers an unknown, expired, deleted,
     * or other-Vault token with the same "Invalid or expired session ID" error it uses for sessions, which is
     * misleading when no session ID was entered.
     *
     * @param result         the failed connection result
     * @param expirationDate the token's last valid day, or {@code null} when unknown
     * @return the result to show the user
     */
    private static ConnectionResult describeRejectedToken(ConnectionResult result, LocalDate expirationDate) {
        String vaultMessage = result.getErrorMessage() != null ? result.getErrorMessage() : "";
        boolean rejectedAsSession = vaultMessage.toLowerCase(Locale.ROOT).contains("session id");
        if (ApiAccessTokens.isExpired(expirationDate, LocalDate.now())) {
            return new ConnectionResult("Vault did not accept this API access token. It expired on " + expirationDate
                    + ". Generate a new token from your user profile in Vault and sign in with it.");
        }
        if (rejectedAsSession) {
            return new ConnectionResult("Vault did not accept this API access token. Check that it was copied"
                    + " completely and belongs to this Vault; tokens work only on the Vault that issued them."
                    + " It may also have expired or been deleted from your user profile in Vault.");
        }
        return result;
    }

    /**
     * Fills in the current token's expiration date and name from Vault when the user has exactly one token that
     * can still sign in. Expired tokens are skipped even though Vault may still report them as active, because
     * the sign-in that just succeeded cannot have used them. With several such tokens Vault cannot say which one
     * is in use, so nothing is changed. Failures are logged and ignored, because the date is only used to offer
     * a renewal.
     */
    private void detectTokenExpirationFromVault() {
        ApiAccessTokenSession tokenSession = apiAccessTokenSession;
        VaultClient client = vaultClient;
        if (tokenSession == null || client == null) {
            return;
        }
        try {
            String userId = getCurrentUserId();
            QueryResponse response = client.newRequest(ApiAccessTokenRequest.class)
                    .findActiveTokensOfUser(client.getVaultDNS(), userId);
            if (!ApiAccessTokenRequest.hasQueryResults(response) || response.getData() == null) {
                return;
            }
            java.time.ZoneId zone = java.time.ZoneId.systemDefault();
            List<ApiAccessTokenRecord> activeTokens = new java.util.ArrayList<>();
            for (QueryResponse.QueryResult row : response.getData()) {
                activeTokens.add(ApiAccessTokenRecord.fromQueryRow(row.getVaultModelData(), zone));
            }
            ApiAccessTokenRecord.findOnlyUsableToken(activeTokens, java.time.LocalDate.now(zone))
                    .filter(onlyToken -> onlyToken.getExpirationDate() != null)
                    .ifPresent(onlyToken -> apiAccessTokenSession = tokenSession.withExpiration(
                            onlyToken.getName(), onlyToken.getExpirationDate(),
                            ApiAccessTokenSession.ExpirationSource.DETECTED_FROM_VAULT));
        } catch (Exception lookupFailure) {
            logger.debug("Could not read API access token expiration from Vault", lookupFailure);
        }
    }

    /**
     * Gets the numeric ID of the signed-in Vault user, from the sign-in response or, failing that, from Vault.
     * Makes a network call in the second case, so call it off the event dispatch thread.
     *
     * @return the user ID, or {@code null} when not connected or it cannot be determined
     */
    public String getCurrentUserId() {
        VaultClient client = vaultClient;
        if (client == null) {
            return null;
        }
        AuthenticationResponse authenticationResponse = client.getAuthenticationResponse();
        String userId = authenticationResponse != null ? authenticationResponse.getUserId() : null;
        if (userId == null || userId.isBlank()) {
            User currentUser = getVaultUser();
            userId = currentUser != null && currentUser.getId() != null ? String.valueOf(currentUser.getId()) : null;
        }
        return userId;
    }

    /**
     * Gets the API access token behind the current connection.
     *
     * @return the token details, or {@code null} when not connected or connected with a password or session ID
     */
    public ApiAccessTokenSession getApiAccessTokenSession() {
        return isConnected() ? apiAccessTokenSession : null;
    }

    /**
     * Replaces the details of the token behind the current connection, for example after the user
     * corrects its expiration date. Does nothing when the connection does not use an API access token.
     *
     * @param updatedSession the new details, which must carry the same {@code Authorization} value
     */
    public void updateApiAccessTokenSession(ApiAccessTokenSession updatedSession) {
        ApiAccessTokenSession current = apiAccessTokenSession;
        if (current != null && updatedSession != null
                && current.getAuthorizationValue().equals(updatedSession.getAuthorizationValue())) {
            apiAccessTokenSession = updatedSession;
            notifyApiAccessTokenListeners();
        }
    }

    /**
     * Registers a listener that is called on the event dispatch thread when the current API token's name or
     * expiration date changes without a new sign-in, for example after the user corrects the date.
     *
     * @param listener the listener
     */
    public void addApiAccessTokenListener(Runnable listener) {
        apiAccessTokenListeners.add(listener);
    }

    /**
     * Calls the API token listeners on the event dispatch thread.
     */
    private void notifyApiAccessTokenListeners() {
        if (apiAccessTokenListeners.isEmpty()) {
            return;
        }
        ApplicationManager.getApplication().invokeLater(
                () -> apiAccessTokenListeners.forEach(Runnable::run), com.intellij.openapi.application.ModalityState.any());
    }

    /**
     * Connects to Vault with a session ID, or an API access token with or without the {@code Bearer} keyword,
     * using the matching VAPIL authentication type. The value is checked with the Vault API before it is used.
     * Connection listeners are not notified, so the caller can finish its own bookkeeping first.
     *
     * @param vaultDNS           the DNS of the Vault.
     * @param authorizationValue the {@code Authorization} header value.
     * @param authenticationType the type recorded for this Vault in the project settings.
     * @param saveSecret         whether to persist the secret.
     * @param onConnected        runs after the client is set and before the result is returned, only on success.
     * @return a ConnectionResult indicating success or failure.
     */
    private ConnectionResult connectWithAuthorizationValue(String vaultDNS, String authorizationValue,
                                                           Vault.AuthenticationType authenticationType,
                                                           boolean saveSecret, Runnable onConnected) {
        try {
            if (AppSettings.restartRequired) {
                return new ConnectionResult("IntelliJ requires restart.");
            } else {

                forceResetVapilClient();

                AppSettings.AppState appState = Objects.requireNonNull(AppSettings.getInstance().getState());
                String exactDns = vaultDNS.trim();
                if (isVaultPVMDomain(exactDns) && !appState.allowAllCertificates) {
                    return new ConnectionResult("SSL certificate verification failed.");
                }
                boolean needsCertificateBypass = appState.allowAllCertificates;

                ApiVersionChoice apiVersionChoice = new ApiVersionChoice();
                ExecutorService executor = Executors.newSingleThreadExecutor();
                Future<VaultClient> future = executor.submit(() -> {
                    var builder = VaultSignIn.builderFor(authorizationValue)
                            .withVaultClientId(ToolboxProject.CLIENT_ID)
                            .withVaultDNS(exactDns);

                    if (needsCertificateBypass) {
                        builder.withAllowAllCertificates(true);
                    }
                    return withSavedApiVersion(VaultSignIn.build(builder), exactDns, apiVersionChoice);
                });

                VaultClient candidateClient;
                int timeoutSeconds = (appState.connectionTimeout > 0) ? appState.connectionTimeout : 15;
                try {
                    candidateClient = future.get(timeoutSeconds, TimeUnit.SECONDS);
                } catch (TimeoutException timedOut) {
                    future.cancel(true);
                    return new ConnectionResult("Connection timed out after " + timeoutSeconds + " seconds.");
                } catch (java.util.concurrent.ExecutionException clientBuildFailure) {
                    Throwable cause = clientBuildFailure.getCause();
                    if (cause instanceof Exception) {
                        throw (Exception) cause;
                    }
                    throw clientBuildFailure;
                } finally {
                    executor.shutdownNow();
                }

                if (VaultSignIn.isSignedIn(candidateClient)) {
                    vaultClient = candidateClient;
                    vaultUser = null;
                    vaultId = null;
                    vaultRelease = null;
                    supportedApiVersions = apiVersionChoice.supportedVersions;
                    supportedApiVersionsFailure = null;
                    unsupportedSavedApiVersion = null;
                    domainInformation = null;
                    onConnected.run();

                    vaultSettings.addVault(new Vault(
                            authenticationType,
                            exactDns.toLowerCase(Locale.ROOT),
                            saveSecret, true));
                    forgetUnsupportedSavedApiVersion(exactDns.toLowerCase(Locale.ROOT), apiVersionChoice);

                    logger.debug("Connected to Vault");
                    return new ConnectionResult(true);
                } else {
                    if (candidateClient != null) {
                        AuthenticationResponse authenticationResponse = candidateClient.getAuthenticationResponse();
                        if (authenticationResponse != null && authenticationResponse.getErrors() != null
                                && !authenticationResponse.getErrors().isEmpty()) {
                            return new ConnectionResult(authenticationResponse.getErrors().get(0).getMessage());
                        }
                    }
                }
            }
            return new ConnectionResult("Unknown Error");
        } catch (Exception connectionFailure) {
            logger.error(connectionFailure.getMessage(), connectionFailure);
            return handleConnectionException(connectionFailure);
        }
    }

    /**
     * Invokes all registered connection listeners to notify them of a successful connection.
     */
    private void invokeConnectionListeners() {
        try {
            if (!connectionListeners.isEmpty()) {
                for (ConnectionListener connectionListener : connectionListeners) {
                    logger.debug("Invoking connect listener " + connectionListener);
                    connectionListener.connected();
                }
            } else {
                logger.debug("No connection listener found");
            }
        } catch (Exception listenerFailure) {
            logger.error(listenerFailure.getMessage(), listenerFailure);
        }
    }

    /**
     * Intercepts a Vault API response to check for session expiration.
     * If expired, prompts the user to log in again.
     *
     * @param response the VaultResponse to check.
     * @return true if the session was expired and handled.
     */
    public boolean handleSessionExpiration(VaultResponse response) {
        if (response != null && response.isFailure() && response.getErrors() != null) {
            boolean isExpired = response.getErrors().stream()
                    .anyMatch(error -> "INVALID_SESSION_ID".equalsIgnoreCase(error.getType()));

            if (isExpired) {
                handleExpirationUI();
                return true;
            }
        }
        return false;
    }

    /**
     * Intercepts an exception to check for session expiration.
     *
     * @param exception the Exception to check.
     * @return true if the session was expired and handled.
     */
    public boolean handleSessionExpiration(Exception exception) {
        if (exception != null && exception.getMessage() != null && exception.getMessage().contains("INVALID_SESSION_ID")) {
            handleExpirationUI();
            return true;
        }
        return false;
    }

    /**
     * Displays a session expiration warning and prompts the user to re-authenticate.
     * Uses an atomic boolean to ensure only one expiration dialog is shown at a time.
     */
    private void handleExpirationUI() {
        if (!handlingSessionExpiration.compareAndSet(false, true)) {
            return;
        }
        ApiAccessTokenSession expiredTokenSession = apiAccessTokenSession;
        String expiredVaultDns = getVaultDNS();
        disconnect();
        ApplicationManager.getApplication().invokeLater(() -> {
            try {
                if (expiredTokenSession != null) {
                    int choice = com.intellij.openapi.ui.Messages.showDialog(project,
                            "Vault no longer accepts your API access token for " + expiredVaultDns + "."
                                    + " It may have expired or been deleted.\n\n"
                                    + "Create a new token by signing in once with your username and password,"
                                    + " or sign in again another way.",
                            "API Access Token Rejected",
                            new String[]{"Create New Token", "Sign In Again", com.intellij.openapi.ui.Messages.getCancelButton()},
                            0, com.intellij.openapi.ui.Messages.getWarningIcon());
                    if (choice == 0 && expiredVaultDns != null) {
                        com.veeva.vault.toolbox.intellij.ui.ApiAccessTokenRenewal.recoverWithPassword(
                                this, expiredVaultDns, expiredTokenSession);
                        return;
                    }
                    if (choice != 1) {
                        return;
                    }
                } else {
                    com.intellij.openapi.ui.Messages.showWarningDialog(project,
                            "Your Veeva Vault session has expired. Please log in again to continue.",
                            "Session Expired");
                }

                connectWithDialog();

                if (isConnected()) {
                    invokeConnectionListeners();
                }
            } finally {
                handlingSessionExpiration.set(false);
            }
        }, com.intellij.openapi.application.ModalityState.any());
    }

    /**
     * Gets the DNS of the currently connected Vault.
     *
     * @return the Vault DNS, or null if not connected.
     */
    public String getVaultDNS() {
        try {
            return vaultClient != null ? vaultClient.getVaultDNS() : null;
        } catch (Exception dnsLookupFailure) {
            logger.error(dnsLookupFailure.getMessage(), dnsLookupFailure);
            return null;
        }
    }

    /**
     * Retrieves the current Vault user, validating the session if necessary.
     *
     * @return the current User, or null if not connected.
     */
    public User getVaultUser() {
        if (vaultUser == null && isConnected()) {
            UserRetrieveResponse response = getVaultClient()
                    .newRequest(UserRequest.class).validateSessionUser();
            if (response != null && !response.isFailure()) {
                vaultUser = response.getUsers().get(0).getUser();
                vaultId = response.getHeaderVaultId();
            }
        }
        return vaultUser;
    }

    /**
     * Retrieves the ID of the currently connected Vault. The first lookup reads the signed-in user, whose response
     * carries the Vault ID, so the user and the ID cost one call together.
     *
     * @return the Vault ID, or null if not connected.
     */
    public Integer getVaultId() {
        if (vaultId == null && isConnected()) {
            getVaultUser();
        }
        if (vaultId == null && isConnected()) {
            VaultResponse response = verifyConnection();
            if (response != null && !response.isFailure()) {
                vaultId = response.getHeaderVaultId();
            }
        }
        return vaultId;
    }

    /**
     * Retrieves the release of the connected Vault from the highest API version it supports, such as
     * {@code 26R3 (API v26.3)}. The answer is kept until the connection changes. Makes a network call the first
     * time, so do not call it on the event dispatch thread.
     *
     * @return the release, or {@code null} when not connected or the versions could not be read
     */
    public String getVaultRelease() {
        if (vaultRelease == null && isConnected()) {
            vaultRelease = VaultDisplayNames.describeRelease(getSupportedApiVersions().stream().findFirst()).orElse(null);
        }
        return vaultRelease;
    }

    /**
     * Retrieves the API versions the connected Vault supports, newest first, with Retrieve API Versions. The answer
     * is kept until the connection changes. Makes a network call the first time, so do not call it on the event
     * dispatch thread.
     *
     * @return the versions, or an empty list when not connected or Vault could not be asked; then
     *         {@link #getSupportedApiVersionsFailure()} says why
     */
    public List<VaultApiVersion> getSupportedApiVersions() {
        List<VaultApiVersion> known = supportedApiVersions;
        VaultClient client = vaultClient;
        if (known != null || client == null || !isConnected()) {
            return known != null ? known : List.of();
        }
        try {
            ApiVersionResponse response = ApiVersionsRequest.fetch(client);
            List<VaultApiVersion> versions = ApiVersionsRequest.supportedVersions(response);
            if (client != vaultClient) {
                return versions;
            }
            if (versions.isEmpty()) {
                supportedApiVersionsFailure = ApiVersionsRequest.describeFailure(response);
            } else {
                supportedApiVersions = versions;
                supportedApiVersionsFailure = null;
            }
            return versions;
        } catch (Exception lookupFailure) {
            logger.warn("Could not retrieve the Vault API versions", lookupFailure);
            supportedApiVersionsFailure = lookupFailure.getMessage() != null
                    ? lookupFailure.getMessage() : lookupFailure.getClass().getSimpleName();
            return List.of();
        }
    }

    /**
     * Says why the last read of the supported API versions returned nothing.
     *
     * @return the reason, or {@code null} when the last read succeeded or none was made
     */
    public String getSupportedApiVersionsFailure() {
        return supportedApiVersionsFailure;
    }

    /**
     * Gets the Vault API version the connection sends requests to.
     *
     * @return the version; VAPIL's version when not connected
     */
    public VaultApiVersion getApiVersion() {
        return vaultClient instanceof VersionedVaultClient versionedClient
                ? versionedClient.getApiVersion() : VersionedVaultClient.DEFAULT_VERSION;
    }

    /**
     * Sends every later request of this connection to another Vault API version, and remembers the choice for this
     * Vault in this project, so the next sign-in to it uses the same version. Choosing VAPIL's version clears the
     * choice, so a future VAPIL upgrade moves the connection along with it. Listeners registered with
     * {@link #addApiVersionListener(Runnable)} are called on the event dispatch thread.
     *
     * @param apiVersion the version, which should be one of {@link #getSupportedApiVersions()}
     * @return {@code true} when the connection now uses the version, {@code false} when not connected
     */
    public boolean changeApiVersion(VaultApiVersion apiVersion) {
        if (!(vaultClient instanceof VersionedVaultClient versionedClient) || !isConnected()) {
            return false;
        }
        versionedClient.setApiVersion(apiVersion);
        unsupportedSavedApiVersion = null;
        Vault savedVault = vaultSettings != null && versionedClient.getVaultDNS() != null
                ? vaultSettings.getVault(versionedClient.getVaultDNS().trim().toLowerCase(Locale.ROOT)) : null;
        if (savedVault != null) {
            savedVault.setApiVersion(versionedClient.usesDefaultVersion() ? null : apiVersion.toString());
        }
        logger.info("Vault API version changed to {}", apiVersion);
        notifyApiVersionListeners();
        return true;
    }

    /**
     * Registers a listener that is called on the event dispatch thread when the API version of the connection
     * changes without a new sign-in.
     *
     * @param listener the listener
     */
    public void addApiVersionListener(Runnable listener) {
        apiVersionListeners.add(listener);
    }

    /**
     * Gets the API version saved for the connected Vault that the Vault did not support at sign-in. The default is
     * used instead until the user picks a version.
     *
     * @return the unsupported saved version, or {@code null} when there is none
     */
    public VaultApiVersion getUnsupportedSavedApiVersion() {
        return isConnected() ? unsupportedSavedApiVersion : null;
    }

    /**
     * Calls the API version listeners on the event dispatch thread.
     */
    private void notifyApiVersionListeners() {
        if (apiVersionListeners.isEmpty()) {
            return;
        }
        ApplicationManager.getApplication().invokeLater(
                () -> apiVersionListeners.forEach(Runnable::run), ModalityState.any());
    }

    /**
     * What applying the saved API version found while signing in, filled on the sign-in thread and read after it.
     */
    private static final class ApiVersionChoice {
        /** The versions the Vault supports, when they were read during sign-in; otherwise {@code null}. */
        volatile List<VaultApiVersion> supportedVersions;
        /** The saved version, when the Vault does not support it and VAPIL's version is used instead. */
        volatile VaultApiVersion unsupportedSavedVersion;
    }

    /**
     * Wraps a newly signed-in client so its requests go to the API version saved for the Vault in this project, or
     * to VAPIL's version when none is saved. A saved version is first checked against the versions the Vault
     * supports, because a project can point at a Vault on an older release than the one the choice was made on; an
     * unsupported version is not used and is reported in {@code choice}. When the versions cannot be read, the
     * saved version is used, since the user chose it. Runs on the sign-in thread.
     *
     * @param signedInClient the client VAPIL's builder created
     * @param vaultDns       the Vault DNS as entered
     * @param choice         receives the supported versions and an unsupported saved version
     * @return the wrapping client, or the given client when the sign-in failed
     */
    private VaultClient withSavedApiVersion(VaultClient signedInClient, String vaultDns, ApiVersionChoice choice) {
        if (!VaultSignIn.isSignedIn(signedInClient)) {
            return signedInClient;
        }
        VersionedVaultClient client = VersionedVaultClient.wrap(signedInClient, VersionedVaultClient.DEFAULT_VERSION);
        Vault savedVault = vaultSettings != null ? vaultSettings.getVault(vaultDns.trim().toLowerCase(Locale.ROOT)) : null;
        VaultApiVersion savedVersion = savedVault != null
                ? VaultApiVersion.parse(savedVault.getApiVersion()).orElse(null) : null;
        if (savedVersion == null || savedVersion.equals(VersionedVaultClient.DEFAULT_VERSION)) {
            return client;
        }
        List<VaultApiVersion> supported = List.of();
        try {
            supported = ApiVersionsRequest.supportedVersions(ApiVersionsRequest.fetch(client));
        } catch (Exception lookupFailure) {
            logger.warn("Could not check the saved Vault API version {}", savedVersion, lookupFailure);
        }
        if (!supported.isEmpty()) {
            choice.supportedVersions = supported;
        }
        if (supported.isEmpty() || supported.contains(savedVersion)) {
            client.setApiVersion(savedVersion);
        } else {
            choice.unsupportedSavedVersion = savedVersion;
        }
        return client;
    }

    /**
     * Clears a saved API version that the Vault turned out not to support during sign-in, and tells the user that
     * VAPIL's version is used instead.
     *
     * @param storageDns the Vault DNS as stored in the project settings
     * @param choice     what applying the saved version found
     */
    private void forgetUnsupportedSavedApiVersion(String storageDns, ApiVersionChoice choice) {
        VaultApiVersion unsupported = choice.unsupportedSavedVersion;
        if (unsupported == null) {
            return;
        }
        Vault savedVault = vaultSettings.getVault(storageDns);
        if (savedVault != null) {
            savedVault.setApiVersion(null);
        }
        unsupportedSavedApiVersion = unsupported;
        ApiVersionPicker.notifyUnsupportedSavedVersion(project, storageDns, unsupported, choice.supportedVersions);
    }

    /**
     * Checks that Vault still accepts the current connection, for example before a long download. A session ID is
     * checked with Session Keep Alive, which also keeps the session from timing out. An API access token has no
     * session, and Vault answers Session Keep Alive for it with {@code INVALID_SESSION_ID}, which would look like a
     * rejected token; a token is checked with Validate Session User instead. Both responses carry the Vault ID header.
     *
     * @return the response, or {@code null} when not connected; pass it to {@link #handleSessionExpiration(VaultResponse)}
     */
    public VaultResponse verifyConnection() {
        VaultClient client = vaultClient;
        if (client == null) {
            return null;
        }
        if (apiAccessTokenSession != null) {
            return client.newRequest(UserRequest.class).validateSessionUser();
        }
        return client.newRequest(AuthenticationRequest.class).sessionKeepAlive();
    }

    /**
     * Retrieves the domain information of the signed-in user, including each Vault's applications. Vault Name,
     * Domain Type, Vault Family, and Vault Application all come from this one response, which is kept until the
     * connection changes. Makes a network call the first time, so do not call it on the event dispatch thread.
     *
     * @return the domain information, or {@code null} when not connected or Vault did not return it
     */
    private DomainResponse getDomainInformation() {
        VaultClient client = vaultClient;
        if (domainInformation == null && client != null && isConnected()) {
            try {
                DomainResponse response = client.newRequest(DomainRequest.class)
                        .setIncludeApplications(true)
                        .retrieveDomainInformation();
                if (response != null && !response.isFailure() && response.getDomain() != null) {
                    domainInformation = response;
                }
            } catch (Exception domainRequestFailure) {
                logger.error("Error retrieving domain information: {}", domainRequestFailure.getMessage());
            }
        }
        return domainInformation;
    }

    /**
     * Finds the connected Vault in the domain information.
     *
     * @return the Vault's entry, or {@code null} when it cannot be found
     */
    private DomainResponse.Domain.DomainVault findConnectedDomainVault() {
        DomainResponse response = getDomainInformation();
        Integer connectedVaultId = getVaultId();
        if (response == null || connectedVaultId == null || response.getDomain().getVaults() == null) {
            return null;
        }
        for (DomainResponse.Domain.DomainVault vault : response.getDomain().getVaults()) {
            if (String.valueOf(connectedVaultId).equals(String.valueOf(vault.getId()))) {
                return vault;
            }
        }
        return null;
    }

    /**
     * Retrieves the name of the currently connected Vault from domain information.
     *
     * @return the Vault name, or "Unknown" if it cannot be retrieved.
     */
    public String getVaultName() {
        DomainResponse.Domain.DomainVault vault = isConnected() ? findConnectedDomainVault() : null;
        String name = vault != null ? vault.getVaultName() : null;
        return name != null && !name.isEmpty() ? name : "Unknown";
    }

    /**
     * Retrieves the domain type of the currently connected Vault.
     *
     * @return the domain type (e.g., "PRODUCTION", "SANDBOX"), or "Unknown" if it cannot be retrieved.
     */
    public String getDomainType() {
        DomainResponse response = isConnected() ? getDomainInformation() : null;
        String domainType = response != null ? response.getDomain().getDomainType() : null;
        return domainType != null ? domainType : "Unknown";
    }

    /**
     * Retrieves the family of the currently connected Vault.
     *
     * @return the Vault family label, or "Unknown" if it cannot be retrieved.
     */
    public String getVaultFamily() {
        DomainResponse.Domain.DomainVault vault = isConnected() ? findConnectedDomainVault() : null;
        if (vault == null || vault.getVaultFamily() == null || vault.getVaultFamily().getLabel() == null) {
            return "Unknown";
        }
        return vault.getVaultFamily().getLabel();
    }

    /**
     * Retrieves the applications associated with the currently connected Vault.
     *
     * @return a comma-separated list of application labels, or "Unknown" if they cannot be retrieved.
     */
    public String getVaultApplication() {
        DomainResponse.Domain.DomainVault vault = isConnected() ? findConnectedDomainVault() : null;
        List<DomainResponse.Domain.DomainVault.VaultApplication> applications = vault != null ? vault.getVaultApplication() : null;
        if (applications == null || applications.isEmpty()) {
            return "Unknown";
        }
        String labels = applications.stream()
                .map(application -> {
                    String label = application.getString("label");
                    return label == null || label.isEmpty() ? application.getString("name") : label;
                })
                .filter(Objects::nonNull)
                .collect(Collectors.joining(", "));
        return labels.isEmpty() ? "Unknown" : labels;
    }

    /**
     * Forcibly resets the VAPIL OkHttpClient singleton via reflection.
     * This is used to allow SSL context changes mid-session without restarting the IDE.
     */
    private void forceResetVapilClient() {
        try {
            Field clientField = HttpRequestConnector.class.getDeclaredField("clientInstance");
            clientField.setAccessible(true);
            clientField.set(null, null);
            logger.debug("Successfully reset VAPIL OkHttpClient (clientInstance).");
        } catch (Exception reflectionFailure) {
            logger.warn("Reflection reset failed (VAPIL structure may have changed): " + reflectionFailure.getMessage());
        }
    }

    /**
     * Converts an absolute path to a project-relative path. The project base path always uses forward
     * slashes, so the given path is normalized first; otherwise a Windows {@code java.io.File} path would
     * never match it.
     *
     * @param fullPath the absolute file path.
     * @return the relative path, with forward slashes.
     */
    public String getRelativePath(String fullPath) {
        String basePath = project.getBasePath();
        if (fullPath != null) {
            fullPath = FileUtil.toSystemIndependentName(fullPath);
        }
        if (fullPath != null && basePath != null && fullPath.startsWith(basePath)) {
            return fullPath.substring(basePath.length());
        }
        return fullPath;
    }

    /**
     * Converts a VirtualFile path to a project-relative path.
     *
     * @param virtualFile the virtual file.
     * @return the relative path.
     */
    public String getRelativePath(VirtualFile virtualFile) {
        return getRelativePath(virtualFile.getPath());
    }

    /**
     * Includes a file in the project's linked files.
     *
     * @param localPath the local path of the file.
     */
    public void includeFile(String localPath) {
        includeFile(localPath, null);
    }

    /**
     * Includes a file in the project's linked files with a remote MD5 checksum.
     *
     * @param localPath  the local path of the file.
     * @param remoteMd5  the remote MD5 checksum.
     */
    public void includeFile(String localPath, String remoteMd5) {
        if (fileSettings != null) {
            String relativePath = getRelativePath(localPath);
            fileSettings.addLinkedFile(relativePath, remoteMd5);
        }
    }

    /**
     * Checks if a file is linked to the project.
     *
     * @param localPath the local path of the file.
     * @return true if the file is linked.
     */
    public boolean isLinkedFile(String localPath) {
        if (fileSettings != null) {
            String relativePath = getRelativePath(localPath);
            return fileSettings.getLinkedFile(relativePath) != null;
        }
        return false;
    }

    /**
     * Gets the linked file information for a local path.
     *
     * @param localPath the local path of the file.
     * @return the linked file information, or null if not linked.
     */
    public ToolboxFile getFile(String localPath) {
        if (fileSettings != null) {
            String relativePath = getRelativePath(localPath);
            return fileSettings.getLinkedFile(relativePath);
        }
        return null;
    }

    /**
     * Removes a file from the project's linked files.
     *
     * @param localPath the local path of the file.
     */
    public void removeFile(String localPath) {
        if (fileSettings != null) {
            String relativePath = getRelativePath(localPath);
            fileSettings.removeLinkedFile(relativePath);
        }
    }

    /**
     * One Toolbox project per IDE project. Concurrent, because the instance is looked up from the event dispatch
     * thread and from background threads, such as the one the IDE creates status bar widgets on.
     */
    private static final Map<Project, ToolboxProject> vaultProjects = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Initializes and returns a ToolboxProject instance for the given IntelliJ project. Synchronized, so two
     * threads asking for a new project at once get the same instance; otherwise both would build one, sign in
     * twice, and listeners registered on the discarded instance would never hear about sign-ins.
     *
     * @param project the IntelliJ project.
     * @return the project instance.
     */
    public static synchronized ToolboxProject initInstance(Project project) {
        if (project == null) {
            return null;
        }
        try {
            if (!vaultProjects.containsKey(project)) {
                logger.debug("Initializing Toolbox Project " + project.getName());
                vaultProjects.put(project, new ToolboxProject(project));
            }
            return vaultProjects.get(project);
        } catch (Exception initializationFailure) {
            logger.error(initializationFailure.getMessage(), initializationFailure);
            return null;
        }
    }

    /**
     * Gets the ToolboxProject instance for the given project, initializing it if necessary.
     *
     * @param project the IntelliJ project.
     * @return the project instance.
     */
    public static ToolboxProject getInstance(Project project) {
        if (project == null) {
            return null;
        }
        try {
            ToolboxProject vaultProject = vaultProjects.get(project);
            if (vaultProject == null) {
                return initInstance(project);
            }
            return vaultProject;
        } catch (Exception instanceLookupFailure) {
            logger.error(instanceLookupFailure.getMessage(), instanceLookupFailure);
            return null;
        }
    }

    /**
     * Closes and removes all active project instances. This is called on plugin unload
     * so that the static map is drained before the plugin class loader is garbage collected.
     */
    public static void disposeAllInstances() {
        List<Project> projects = new ArrayList<>(vaultProjects.keySet());
        for (Project project : projects) {
            closeInstance(project);
        }
    }

    /**
     * Closes the project instance and removes it from the cache.
     *
     * @param project the IntelliJ project.
     */
    public static void closeInstance(Project project) {
        try {
            ToolboxProject toolboxProject = vaultProjects.remove(project);
            if (toolboxProject != null) {
                logger.debug("Closing Toolbox Project " + project.getName());
            }
        } catch (Exception closeFailure) {
            logger.error(closeFailure.getMessage(), closeFailure);
        }
    }

    /**
     * Checks if a virtual file corresponds to the root of the project.
     *
     * @param file    the file to check.
     * @param project the project.
     * @return true if the file is the project root.
     */
    public static boolean isProjectFile(VirtualFile file, Project project) {
        logger.debug("Checking if project file " + file.getPath() + " exists in project " + project.getName());
        return Objects.equals(project.getBasePath(), file.getPath());
    }
}
