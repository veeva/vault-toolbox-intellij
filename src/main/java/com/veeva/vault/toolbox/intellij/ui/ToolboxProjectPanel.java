package com.veeva.vault.toolbox.intellij.ui;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.project.Project;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBPanel;
import com.intellij.ui.components.JBTabbedPane;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.JBUI;
import com.veeva.vault.toolbox.intellij.credentials.CredentialLabels;
import com.veeva.vault.toolbox.intellij.listeners.ConnectionListener;
import com.veeva.vault.toolbox.intellij.metadata.MetadataService;
import com.veeva.vault.toolbox.intellij.project.ToolboxProject;
import icons.ToolboxIcons;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.*;
import java.awt.*;

/**
 * Main project-level panel for the Vault Toolbox plugin.
 * Manages the top-level navigation, login/status display, and connection state transitions.
 */
public class ToolboxProjectPanel extends JBPanel<ToolboxProjectPanel> {
    private static final Logger logger = LoggerFactory.getLogger(ToolboxProjectPanel.class);

    private final JBLabel currentVault = new JBLabel();
    private final ToolboxProject toolboxProject;
    /** The API version at the right end of the bottom row, which opens the version picker. */
    private final ApiVersionSelector apiVersionSelector;
    private final JButton logoutButton = new JButton();
    private JBPanel<?> mainPanel = new JBPanel<>();
    private JBTabbedPane navigationTabs = new JBTabbedPane();
    private JBPanel<?> topPanel = new JBPanel<>();
    private JBPanel<?> bottomPanel = new JBPanel<>();
    private JBPanel<?> infoTabPanel;
    private JBPanel<?> logTabPanel;
    private LoginPanel loginPanel;
    private VaultInfoPanel vaultInfoPanel;

    private JPanel saveBanner;
    private JPanel bannerCards;
    private JLabel bannerMessageLabel;
    private JBTextField bannerLabelField;
    private LoginPanel.PendingCredentialSave pendingSave;

    /**
     * Initializes the toolbox project panel.
     *
     * @param project The current IntelliJ project.
     */
    public ToolboxProjectPanel(Project project) {
        super(new BorderLayout());
        this.toolboxProject = ToolboxProject.getInstance(project);
        this.apiVersionSelector = new ApiVersionSelector(toolboxProject);
        toolboxProject.addApiVersionListener(apiVersionSelector::refresh);
        this.add(getTopPanel(), BorderLayout.NORTH);
        this.add(getMainPanel(), BorderLayout.CENTER);
        this.add(getBottomPanel(), BorderLayout.SOUTH);

        MetadataService metadataService = MetadataService.getInstance(project);
        toolboxProject.addConnectionListener(new ConnectionListener() {
            /**
             * Refreshes the connection status and tells the metadata service the project connected.
             */
            @Override
            public void connected() {
                refreshStatus();
                if (metadataService != null) {
                    metadataService.onConnected();
                }
            }

            /**
             * Refreshes the connection status and tells the metadata service the project disconnected.
             */
            @Override
            public void disconnected() {
                refreshStatus();
                if (metadataService != null) {
                    metadataService.onDisconnected();
                }
            }
        });
        refreshStatus();
        if (metadataService != null && toolboxProject.isConnected()) {
            metadataService.onConnected();
        }
    }

    /**
     * Refreshes the UI status based on the current connection state of the toolbox project.
     * Updates tool window icons, visibility of login/info panels, and vault DNS display.
     */
    public void refreshStatus() {
        ApplicationManager.getApplication().invokeLater(() -> {
            if (toolboxProject != null && toolboxProject.isConnected()) {
                if (toolboxProject.getToolWindow() != null) {
                    toolboxProject.getToolWindow().setIcon(ToolboxIcons.Connected);
                }
                currentVault.setText(toolboxProject.getVaultDNS());
                loginPanel.setVisible(false);
                vaultInfoPanel.setVisible(true);
                if (infoTabPanel != null && infoTabPanel.getLayout() instanceof CardLayout) {
                    ((CardLayout) infoTabPanel.getLayout()).show(infoTabPanel, "info");
                }
                topPanel.setVisible(false);
                bottomPanel.setVisible(true);
            } else {
                if (toolboxProject != null && toolboxProject.getToolWindow() != null) {
                    toolboxProject.getToolWindow().setIcon(ToolboxIcons.Disconnected);
                }
                currentVault.setText("");
                if (loginPanel != null) {
                    loginPanel.setVisible(true);
                }
                if (vaultInfoPanel != null) {
                    vaultInfoPanel.setVisible(false);
                }
                if (infoTabPanel != null && infoTabPanel.getLayout() instanceof CardLayout) {
                    ((CardLayout) infoTabPanel.getLayout()).show(infoTabPanel, "login");
                }
                topPanel.setVisible(true);
                bottomPanel.setVisible(false);
                hideSaveBanner();
            }
            apiVersionSelector.refresh();
            if (vaultInfoPanel != null) {
                vaultInfoPanel.refreshVaultInfo();
            }
        }, ModalityState.any());
    }

    /**
     * Builds the banner shown under the tool window after a successful login. It has two layouts: a question with
     * Update and Not Now for a login that matches a saved credential, and a single "Save as" row with a suggested
     * label, Save, and Not Now for a new login.
     *
     * @return the banner
     */
    private JPanel buildSaveBanner() {
        bannerMessageLabel = new JLabel();
        bannerLabelField = new JBTextField();

        JButton updateButton = new JButton("Update");
        JButton keepButton = new JButton("Not Now");
        updateButton.addActionListener(event -> onBannerUpdate());
        keepButton.addActionListener(event -> hideSaveBanner());

        JPanel askButtons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        askButtons.setOpaque(false);
        askButtons.add(updateButton);
        askButtons.add(keepButton);

        JPanel askCard = new JPanel(new BorderLayout(8, 0));
        askCard.setOpaque(false);
        askCard.add(bannerMessageLabel, BorderLayout.CENTER);
        askCard.add(askButtons, BorderLayout.EAST);

        JButton saveButton = new JButton("Save");
        JButton notNowButton = new JButton("Not Now");
        saveButton.addActionListener(event -> onBannerSave());
        notNowButton.addActionListener(event -> hideSaveBanner());
        bannerLabelField.addActionListener(event -> onBannerSave());

        JPanel labelButtons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        labelButtons.setOpaque(false);
        labelButtons.add(saveButton);
        labelButtons.add(notNowButton);

        JPanel labelLeft = new JPanel(new BorderLayout(6, 0));
        labelLeft.setOpaque(false);
        labelLeft.add(new JLabel("Save sign-in as:"), BorderLayout.WEST);
        labelLeft.add(bannerLabelField, BorderLayout.CENTER);

        JPanel labelCard = new JPanel(new BorderLayout(8, 0));
        labelCard.setOpaque(false);
        labelCard.add(labelLeft, BorderLayout.CENTER);
        labelCard.add(labelButtons, BorderLayout.EAST);

        bannerCards = new JPanel(new CardLayout());
        bannerCards.setOpaque(false);
        bannerCards.add(askCard, "ask");
        bannerCards.add(labelCard, "label");

        JPanel content = new JPanel(new BorderLayout());
        content.setOpaque(false);
        content.setBorder(JBUI.Borders.empty(8, 20, 12, 20));
        content.add(bannerCards, BorderLayout.CENTER);

        JPanel wrapper = new JPanel(new BorderLayout());
        wrapper.add(new JSeparator(), BorderLayout.NORTH);
        wrapper.add(content, BorderLayout.CENTER);
        return wrapper;
    }

    /**
     * Shows the banner for a successful login. A login that matches a saved credential gets the update question.
     * A new login gets the "Save as" row with a label suggested from the DNS and username right away, replaced by
     * one built from the Vault name and the signed-in user once Vault answers, unless the user has edited it.
     *
     * @param pending the login to save
     */
    public void showSaveCredentialPrompt(LoginPanel.PendingCredentialSave pending) {
        this.pendingSave = pending;
        toolboxProject.attachClientIfSameVault(pending);

        if (pending.matchedCredential != null) {
            bannerMessageLabel.setText(LoginPanel.describeUpdate(pending));
            ((CardLayout) bannerCards.getLayout()).show(bannerCards, "ask");
        } else {
            String initialLabel = CredentialLabels.suggestWithoutVault(pending.vaultDns, pending.username,
                    pending.authenticationType);
            bannerLabelField.setText(initialLabel);
            CredentialLabels.suggestFromVault(pending.signedInClient, pending.vaultDns, pending.username,
                    pending.authenticationType, suggestedLabel -> {
                        if (pendingSave == pending && bannerLabelField.getText().equals(initialLabel)) {
                            bannerLabelField.setText(suggestedLabel);
                        }
                    });
            ((CardLayout) bannerCards.getLayout()).show(bannerCards, "label");
        }
        saveBanner.setVisible(true);
        revalidate();
    }

    /**
     * Handles Update on the banner: copies the login into the matched saved credential.
     */
    private void onBannerUpdate() {
        if (pendingSave == null || pendingSave.matchedCredential == null) return;
        pendingSave.applyTo(pendingSave.matchedCredential);
        ApplicationManager.getApplication().saveSettings();
        hideSaveBanner();
    }

    /**
     * Handles Save on the banner: stores the login as a new saved credential under the entered label, asking
     * first when another saved credential already uses that label.
     */
    private void onBannerSave() {
        if (pendingSave == null) return;
        if (LoginPanel.saveAsNewCredential(this, pendingSave, bannerLabelField.getText())) {
            hideSaveBanner();
        }
    }

    /**
     * Hides the save credential banner.
     */
    private void hideSaveBanner() {
        pendingSave = null;
        if (saveBanner != null) {
            saveBanner.setVisible(false);
        }
        revalidate();
    }

    /**
     * Gets the top panel.
     *
     * @return The top JPanel.
     */
    private JBPanel<?> getTopPanel() {
        topPanel = new JBPanel<>(new BorderLayout());
        return topPanel;
    }

    /**
     * Gets the main panel.
     *
     * @return The main JPanel.
     */
    private JBPanel<?> getMainPanel() {
        mainPanel = new JBPanel<>(new BorderLayout());
        navigationTabs = new JBTabbedPane();
        navigationTabs.setTabPlacement(JBTabbedPane.TOP);

        navigationTabs.addTab("", ToolboxIcons.Operations, getActionPanel(), "Actions");
        navigationTabs.addTab("", ToolboxIcons.Stack, new SchemaExplorerPanel(toolboxProject), "Schema Explorer");
        navigationTabs.addTab("", ToolboxIcons.Terminal, new VqlConsolePanel(toolboxProject), "VQL Console");
        navigationTabs.addTab("", ToolboxIcons.User, getVaultInfoTabPanel(), "Vault Info");

        logoutButton.setIcon(ToolboxIcons.SignOut);
        logoutButton.setToolTipText("Logout");

        mainPanel.add(navigationTabs, BorderLayout.CENTER);

        saveBanner = buildSaveBanner();
        saveBanner.setVisible(false);
        mainPanel.add(saveBanner, BorderLayout.SOUTH);

        return mainPanel;
    }
    /**
     * Gets the bottom panel.
     *
     * @return The bottom JPanel.
     */
    private JBPanel<?> getBottomPanel() {
        bottomPanel = new JBPanel<>(new BorderLayout());
        JBTabbedPane logoutTabbedPane = new JBTabbedPane();
        logoutTabbedPane.setTabPlacement(JBTabbedPane.LEFT);
        JBPanel<?> logoutPanel = new JBPanel<>(new BorderLayout());
        logoutPanel.setPreferredSize(new Dimension(0, 0));

        logoutTabbedPane.addTab("", ToolboxIcons.SignOut, logoutPanel, "Logout");
        logoutTabbedPane.setSelectedIndex(-1);
        logoutTabbedPane.addChangeListener(event -> {
            if (logoutTabbedPane.getSelectedIndex() == -1 && toolboxProject != null) {
                if (toolboxProject.isConnected()) {
                    toolboxProject.disconnect();
                }
            }
            logoutTabbedPane.setSelectedIndex(-1);
        });

        javax.swing.border.Border topBorder = com.intellij.ui.IdeBorderFactory.createBorder(com.intellij.ui.SideBorder.TOP);
        logoutTabbedPane.setBorder(topBorder);
        currentVault.setBorder(JBUI.Borders.compound(topBorder, JBUI.Borders.emptyLeft(8)));
        apiVersionSelector.setBorder(JBUI.Borders.compound(topBorder, JBUI.Borders.empty(0, 8)));

        bottomPanel.add(logoutTabbedPane, BorderLayout.WEST);
        bottomPanel.add(currentVault, BorderLayout.CENTER);
        bottomPanel.add(apiVersionSelector, BorderLayout.EAST);

        return bottomPanel;
    }

    /**
     * Gets the Vault info tab panel.
     *
     * @return The Vault info tab JPanel.
     */
    private JBPanel<?> getVaultInfoTabPanel() {
        infoTabPanel = new JBPanel<>(new CardLayout());

        loginPanel = new LoginPanel(toolboxProject, true);
        vaultInfoPanel = new VaultInfoPanel(toolboxProject);
        loginPanel.setCredentialSaveHandler(pending -> this.showSaveCredentialPrompt(pending));
        loginPanel.setTokenRecoveryHandler((vaultDns, enteredToken) ->
                ApiAccessTokenRenewal.recoverWithPassword(toolboxProject, vaultDns, enteredToken));
        toolboxProject.setCredentialSavePromptHandler(pending -> this.showSaveCredentialPrompt(pending));
        toolboxProject.setLoginTabSwitchHandler(() -> {
            if (navigationTabs != null && infoTabPanel != null) {
                navigationTabs.setSelectedComponent(infoTabPanel);
            }
        });

        infoTabPanel.add(loginPanel, "login");
        infoTabPanel.add(vaultInfoPanel, "info");

        return infoTabPanel;
    }

    /**
     * Creates the main actions panel containing the tree-based operation list.
     *
     * @return Panel containing the toolbox action tree.
     */
    private JBPanel<?> getActionPanel() {
        logTabPanel = new JBPanel<>(new BorderLayout());
        ToolboxActionPanel logOptionPanel = new ToolboxActionPanel(toolboxProject);
        logTabPanel.add(logOptionPanel, BorderLayout.CENTER);
        return logTabPanel;
    }
}
