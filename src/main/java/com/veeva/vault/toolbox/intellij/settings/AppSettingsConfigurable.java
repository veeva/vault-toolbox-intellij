package com.veeva.vault.toolbox.intellij.settings;

import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.options.Configurable;
import com.veeva.vault.toolbox.intellij.ui.AppSettingsControl;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.util.Objects;

/**
 * IntelliJ {@link Configurable} that exposes the Vault Toolbox application
 * settings page in the IDE Settings dialog and bridges UI state in
 * {@link AppSettingsControl} with persisted state in {@link AppSettings}.
 *
 * <p>This class is registered as an {@code applicationConfigurable} extension
 * and therefore must provide a public no-argument constructor (the implicit
 * default constructor satisfies that requirement).
 */
public final class AppSettingsConfigurable implements Configurable {

    private AppSettingsControl settingsControl;

    /**
     * Gets the display name of the configurable in the settings dialog.
     *
     * @return the display name
     */
    @Nls(capitalization = Nls.Capitalization.Title)
    @Override
    public String getDisplayName() {
        return "Vault Toolbox";
    }

    /**
     * Gets the component that should receive focus when the configurable is opened.
     *
     * @return the preferred focused component
     */
    @Override
    public JComponent getPreferredFocusedComponent() {
        if (settingsControl == null) {
            return null;
        }
        return settingsControl.getPreferredFocusedComponent();
    }

    /**
     * Creates the UI component for the configurable.
     *
     * @return the created JComponent
     */
    @Nullable
    @Override
    public JComponent createComponent() {
        settingsControl = new AppSettingsControl();
        reset();
        return settingsControl.getPanel();
    }

    /**
     * Reports whether the Vault SDK inspections are currently enabled, using the
     * {@code VaultSdkFileIo} inspection of the first open project's current profile
     * as the indicator.
     *
     * @return {@code true} if the inspection is enabled; {@code false} if it is disabled
     *         or no project is open
     */
    private boolean isSdkInspectionsEnabledCurrently() {
        com.intellij.openapi.project.Project[] openProjects = com.intellij.openapi.project.ProjectManager.getInstance().getOpenProjects();
        if (openProjects.length > 0) {
            com.intellij.openapi.project.Project project = openProjects[0];
            com.intellij.codeInspection.ex.InspectionProfileImpl profile = com.intellij.profile.codeInspection.InspectionProjectProfileManager.getInstance(project).getCurrentProfile();
            com.intellij.codeInspection.ex.Tools tools = profile.getToolsOrNull("VaultSdkFileIo", project);
            if (tools != null) {
                return tools.isEnabled();
            }
        }
        return false;
    }

    /**
     * Enables or disables all Vault SDK inspections in the current inspection profile
     * of the first open project. Does nothing when no project is open.
     *
     * @param enabled {@code true} to enable the inspections, {@code false} to disable them
     */
    private void applySdkInspectionsEnabled(boolean enabled) {
        com.intellij.openapi.project.Project[] openProjects = com.intellij.openapi.project.ProjectManager.getInstance().getOpenProjects();
        if (openProjects.length > 0) {
            com.intellij.openapi.project.Project project = openProjects[0];
            com.intellij.codeInspection.ex.InspectionProfileImpl profile = com.intellij.profile.codeInspection.InspectionProjectProfileManager.getInstance(project).getCurrentProfile();
            String[] tools = {"VaultSdkFileIo", "VaultSdkReflection", "VaultSdkNetwork", "VaultSdkCollections", "VaultSdkThreading", "VaultSdkStaticState"};
            for (String tool : tools) {
                profile.setToolEnabled(tool, enabled, project);
            }
        }
    }

    /**
     * Checks if the settings have been modified.
     *
     * @return true if modified, false otherwise
     */
    @Override
    public boolean isModified() {
        if (settingsControl == null) {
            return false;
        }
        AppSettings.AppState state = Objects.requireNonNull(AppSettings.getInstance().getState());
        return settingsControl.isAutoConnect() != state.autoConnect
                || !settingsControl.getVaultDns().equals(state.vaultDNS)
                || !settingsControl.getAuthenticationType().equals(state.authenticationType)
                || !settingsControl.getUsername().equals(state.username)
                || settingsControl.getCsvMaxRows() != state.csvMaxRows
                || settingsControl.isOpenLogsInDesktop() != state.openLogsInDesktop
                || settingsControl.getDefaultVpkFormat() != state.defaultVpkFormat
                || settingsControl.getConnectionTimeout() != state.connectionTimeout
                || settingsControl.isAllowAllCertificates() != state.allowAllCertificates
                || settingsControl.isSdkInspectionsEnabled() != isSdkInspectionsEnabledCurrently()
                || !settingsControl.getSavedCredentials().equals(state.savedCredentials)
                || settingsControl.hasPendingSecrets();
    }

    /**
     * Applies the modified settings.
     */
    @Override
    public void apply() {
        if (settingsControl == null) {
            return;
        }
        AppSettings.AppState appState = Objects.requireNonNull(AppSettings.getInstance().getState());

        if (settingsControl.isAllowAllCertificates() != appState.allowAllCertificates) {
            AppSettings.restartRequired = true;
            Messages.showWarningDialog(settingsControl.getPanel(),
                    "The certificate setting takes effect after you restart the IDE.",
                    "Restart Required");
        }

        appState.autoConnect = settingsControl.isAutoConnect();
        appState.vaultDNS = settingsControl.getVaultDns();
        appState.authenticationType = settingsControl.getAuthenticationType();
        appState.username = settingsControl.getUsername();
        appState.csvMaxRows = settingsControl.getCsvMaxRows();
        appState.openLogsInDesktop = settingsControl.isOpenLogsInDesktop();
        appState.defaultVpkFormat = settingsControl.getDefaultVpkFormat();
        appState.connectionTimeout = settingsControl.getConnectionTimeout();
        appState.allowAllCertificates = settingsControl.isAllowAllCertificates();
        appState.savedCredentials = mergeSavedCredentials(appState.savedCredentials, settingsControl.getSavedCredentials());
        settingsControl.storePendingSecrets();
        settingsControl.deletePendingSecrets();

        if (settingsControl.isSdkInspectionsEnabled() != isSdkInspectionsEnabledCurrently()) {
            applySdkInspectionsEnabled(settingsControl.isSdkInspectionsEnabled());
        }
    }

    /**
     * Builds the saved credential list to store from the credentials edited in the form. A credential
     * that was already saved keeps its object, updated with the edited values, so other code holding
     * that object, such as a credential loaded in the login form, keeps seeing the saved credential.
     *
     * @param savedCredentials  the credentials saved before this apply
     * @param editedCredentials the credentials from the form, in the order to store them
     * @return the credential list to store
     */
    private static java.util.List<SavedCredential> mergeSavedCredentials(java.util.List<SavedCredential> savedCredentials,
                                                                       java.util.List<SavedCredential> editedCredentials) {
        java.util.Map<String, SavedCredential> savedCredentialsById = new java.util.HashMap<>();
        for (SavedCredential savedCredential : savedCredentials) {
            savedCredentialsById.put(savedCredential.id, savedCredential);
        }
        java.util.List<SavedCredential> mergedCredentials = new java.util.ArrayList<>(editedCredentials.size());
        for (SavedCredential editedCredential : editedCredentials) {
            SavedCredential savedCredential = savedCredentialsById.remove(editedCredential.id);
            if (savedCredential == null) {
                mergedCredentials.add(editedCredential);
            } else {
                savedCredential.copyFieldsFrom(editedCredential);
                mergedCredentials.add(savedCredential);
            }
        }
        return mergedCredentials;
    }

    /**
     * Resets the settings to their saved values.
     */
    @Override
    public void reset() {
        if (settingsControl == null) {
            return;
        }
        AppSettings.AppState appState = Objects.requireNonNull(AppSettings.getInstance().getState());
        settingsControl.setAutoConnect(appState.autoConnect);
        settingsControl.setVaultDns(appState.vaultDNS);
        settingsControl.setAuthenticationType(appState.authenticationType);
        settingsControl.setUsername(appState.username);
        settingsControl.setCsvMaxRows(appState.csvMaxRows);
        settingsControl.setOpenLogsInDesktop(appState.openLogsInDesktop);
        settingsControl.setDefaultVpkFormat(appState.defaultVpkFormat);
        settingsControl.setConnectionTimeout(appState.connectionTimeout);
        settingsControl.setAllowAllCertificates(appState.allowAllCertificates);
        settingsControl.setSdkInspectionsEnabled(isSdkInspectionsEnabledCurrently());
        settingsControl.setSavedCredentials(new java.util.ArrayList<>(appState.savedCredentials));
    }

    /**
     * Disposes of the UI resources.
     */
    @Override
    public void disposeUIResources() {
        settingsControl = null;
    }
}
