package com.veeva.vault.toolbox.intellij.settings;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

/**
 * Application-level persistent state component that stores user preferences
 * for the Vault Toolbox plugin (default Vault DNS, authentication type,
 * timeouts, and similar global settings).
 */
@State(
        name = "com.veeva.vault.toolbox.intellij.settings.AppSettings",
        storages = @Storage("VaultToolbox.xml")
)
public final class AppSettings implements PersistentStateComponent<AppSettings.AppState> {

    /**
     * Indicates that a setting requiring an IDE restart has been changed during
     * the current session. Consumers may surface a restart prompt to the user.
     */
    public static boolean restartRequired = false;

    /**
     * Serializable container for the application-level settings.
     */
    public static class AppState {
        public boolean autoConnect = false;
        public String vaultDNS = "";
        public String username = "";
        public boolean allowAllCertificates = false;
        public int csvMaxRows = 100;
        public boolean openLogsInDesktop = true;
        public Vault.AuthenticationType authenticationType = Vault.AuthenticationType.BASIC;
        public int connectionTimeout = 15;
        public List<SavedCredential> savedCredentials = new ArrayList<>();
        /** Maximum number of rows written when exporting VQL Console results to CSV. */
        public int vqlMaxExportRows = 50000;
        /** Most-recently-run VQL Console queries, newest first. */
        public List<String> vqlHistory = new ArrayList<>();
        /** Named VQL Console queries the user saved, in the order they were saved. */
        public List<SavedVqlQuery> vqlSavedQueries = new ArrayList<>();
        /**
         * Package format for new Design Packages and for Build SDK VPK. Unordered (26R3+) by default;
         * settings saved before this option existed load with this default.
         */
        public com.veeva.vault.toolbox.core.models.VpkBuildManifest.Format defaultVpkFormat =
                com.veeva.vault.toolbox.core.models.VpkBuildManifest.Format.UNORDERED;
    }

    /**
     * A VQL query the user saved by name in the VQL Console. At most one is marked to load
     * into the editor when the console opens.
     */
    public static class SavedVqlQuery {
        /** The name shown in the Saved menu, unique ignoring case. */
        public String name = "";
        /** The query text. */
        public String query = "";
        /** Whether this query loads into the editor when the console opens. */
        public boolean openOnStart = false;

        /**
         * Creates an empty saved query, as the settings serializer requires.
         */
        public SavedVqlQuery() {
        }

        /**
         * Creates a saved query.
         *
         * @param name  the name shown in the Saved menu
         * @param query the query text
         */
        public SavedVqlQuery(String name, String query) {
            this.name = name;
            this.query = query;
        }
    }

    private AppState state = new AppState();

    /**
     * @return the application-wide {@link AppSettings} service instance
     */
    public static AppSettings getInstance() {
        return ApplicationManager.getApplication().getService(AppSettings.class);
    }

    /**
     * @return the configured default VPK format, never {@code null} (Unordered if unset)
     */
    public static com.veeva.vault.toolbox.core.models.VpkBuildManifest.Format getDefaultVpkFormat() {
        AppState appState = getInstance() != null ? getInstance().getState() : null;
        return appState != null && appState.defaultVpkFormat != null
                ? appState.defaultVpkFormat
                : com.veeva.vault.toolbox.core.models.VpkBuildManifest.Format.UNORDERED;
    }

    /**
     * Returns the first {@link SavedCredential} whose DNS matches {@code vaultDNS},
     * preferring the one marked as default. Returns {@code null} if none match.
     *
     * @param vaultDNS the DNS to search for
     * @return the matching SavedCredential, or null if none found
     */
    public static SavedCredential findCredentialByDns(String vaultDNS) {
        if (vaultDNS == null) return null;
        AppState state = getInstance().getState();
        if (state == null) return null;
        SavedCredential firstMatch = null;
        for (SavedCredential credential : state.savedCredentials) {
            if (!vaultDNS.equalsIgnoreCase(credential.vaultDNS)) continue;
            if (credential.isDefault) return credential;
            if (firstMatch == null) firstMatch = credential;
        }
        return firstMatch;
    }

    /**
     * Gets the current state of the application settings.
     *
     * @return the current AppState
     */
    @Override
    public AppState getState() {
        return state;
    }

    /**
     * Loads the given state into the application settings.
     *
     * @param state the state to load
     */
    @Override
    public void loadState(@NotNull AppState state) {
        this.state = state;
    }
}
