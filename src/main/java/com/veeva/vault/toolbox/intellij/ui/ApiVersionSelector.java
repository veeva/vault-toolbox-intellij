package com.veeva.vault.toolbox.intellij.ui;

import com.intellij.icons.AllIcons;
import com.intellij.ui.components.JBLabel;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import com.veeva.vault.toolbox.core.api.VaultApiVersion;
import com.veeva.vault.toolbox.core.api.VersionedVaultClient;
import com.veeva.vault.toolbox.intellij.project.ToolboxProject;

import javax.swing.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

/**
 * The API version shown at the right end of the tool window's bottom row, next to the Vault DNS, such as
 * {@code API v26.3} with a small arrow. The version is in the normal text color for the default, blue when it was
 * chosen for this Vault, and orange with a warning icon when the version saved for the Vault was not available and
 * the default is used instead. Clicking it opens the {@link ApiVersionPicker} above it.
 */
final class ApiVersionSelector extends JBLabel {

    /** The project whose connection the selector shows. */
    private final ToolboxProject toolboxProject;

    /**
     * Creates the selector. Call {@link #refresh()} whenever the connection or its API version changes.
     *
     * @param toolboxProject the project
     */
    ApiVersionSelector(ToolboxProject toolboxProject) {
        this.toolboxProject = toolboxProject;
        setOpaque(false);
        setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
        addMouseListener(new MouseAdapter() {
            /**
             * Opens the version picker.
             *
             * @param event the click
             */
            @Override
            public void mouseClicked(MouseEvent event) {
                if (SwingUtilities.isLeftMouseButton(event) && toolboxProject != null && toolboxProject.isConnected()) {
                    ApiVersionPicker.showAbove(toolboxProject, ApiVersionSelector.this);
                }
            }

            /**
             * Shows the hover background.
             *
             * @param event the mouse event
             */
            @Override
            public void mouseEntered(MouseEvent event) {
                setOpaque(true);
                setBackground(JBUI.CurrentTheme.ActionButton.hoverBackground());
                repaint();
            }

            /**
             * Removes the hover background.
             *
             * @param event the mouse event
             */
            @Override
            public void mouseExited(MouseEvent event) {
                setOpaque(false);
                repaint();
            }
        });
        refresh();
    }

    /**
     * Updates the text, color, icon, and tooltip from the connection. Reads only local state; call on the event
     * dispatch thread.
     */
    void refresh() {
        boolean connected = toolboxProject != null && toolboxProject.isConnected();
        setVisible(connected);
        if (!connected) {
            return;
        }
        VaultApiVersion apiVersion = toolboxProject.getApiVersion();
        VaultApiVersion unsupported = toolboxProject.getUnsupportedSavedApiVersion();
        boolean defaultVersion = apiVersion.equals(VersionedVaultClient.DEFAULT_VERSION);
        setText("API " + apiVersion);
        if (unsupported != null) {
            setIcon(AllIcons.General.Warning);
            setHorizontalTextPosition(SwingConstants.RIGHT);
            setForeground(VaultInfoPanel.RENEWAL_DUE_COLOR);
        } else {
            setIcon(AllIcons.General.ChevronDown);
            setHorizontalTextPosition(SwingConstants.LEFT);
            setForeground(defaultVersion ? UIUtil.getLabelForeground() : ApiVersionPicker.CHOSEN_VERSION_COLOR);
        }
        setToolTipText(describe(apiVersion, unsupported, defaultVersion));
    }

    /**
     * Builds the tooltip: which version requests use and why, and what a click does.
     *
     * @param apiVersion     the version in use
     * @param unsupported    the saved version the Vault did not support, or {@code null}
     * @param defaultVersion whether the version in use is the default
     * @return the tooltip as HTML
     */
    private static String describe(VaultApiVersion apiVersion, VaultApiVersion unsupported, boolean defaultVersion) {
        String reason;
        if (unsupported != null) {
            reason = "This Vault does not support " + unsupported + ", the version chosen for it, so requests use "
                    + apiVersion + ", the default.";
        } else if (defaultVersion) {
            reason = "Requests use " + apiVersion + ", the default.";
        } else {
            reason = "Requests use " + apiVersion + ", saved for this Vault in this project. Default is "
                    + VersionedVaultClient.DEFAULT_VERSION + ".";
        }
        return "<html>" + reason + "<br>Click to change the API version.</html>";
    }
}
