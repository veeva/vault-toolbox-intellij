package com.veeva.vault.toolbox.intellij.ui;

import com.intellij.icons.AllIcons;
import com.intellij.ide.DataManager;
import com.intellij.ui.EditorNotificationPanel;
import com.intellij.ui.InlineBanner;
import com.intellij.ui.JBColor;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.fields.ExtendableTextField;
import com.intellij.ui.components.fields.ExtendableTextComponent;
import com.intellij.util.ui.FormBuilder;
import com.intellij.util.ui.JBUI;
import com.intellij.openapi.ui.MessageType;
import com.intellij.openapi.ui.popup.Balloon;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.ui.awt.RelativePoint;
import com.veeva.vault.toolbox.core.auth.ApiAccessTokens;
import com.veeva.vault.toolbox.core.utils.VaultDisplayNames;
import com.veeva.vault.toolbox.intellij.credentials.ApiAccessTokenSession;
import com.veeva.vault.toolbox.intellij.project.ToolboxProject;
import com.veeva.vault.vapil.api.model.common.User;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.*;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;

/**
 * Panel that displays information about the currently connected Vault.
 */
public class VaultInfoPanel extends ToolboxPanel {
    private static final Logger logger = LoggerFactory.getLogger(VaultInfoPanel.class);

    /** Label for the Vault Name field. */
    JBLabel vaultNameLabel = new JBLabel("Vault Name:");
    /** Text field for displaying the Vault Name. */
    ExtendableTextField vaultNameValue = new ExtendableTextField();
    
    /** Label for the Vault DNS field. */
    JBLabel vaultDnsLabel = new JBLabel("Vault DNS:");
    /** Text field for displaying the Vault DNS. */
    ExtendableTextField vaultDnsValue = new ExtendableTextField();
    
    /** Label for the Vault ID field. */
    JBLabel vaultIdLabel = new JBLabel("Vault ID:");
    /** Text field for displaying the Vault ID. */
    ExtendableTextField vaultIdValue = new ExtendableTextField();
    
    /** Label for the Vault Release field. */
    JBLabel vaultReleaseLabel = new JBLabel("Vault Release:");
    /** Text field for displaying the Vault release and its API version, such as {@code 26R3 (API v26.3)}. */
    ExtendableTextField vaultReleaseValue = new ExtendableTextField();

    /** Label for the Vault Family field. */
    JBLabel vaultFamilyLabel = new JBLabel("Vault Family:");
    /** Text field for displaying the Vault Family. */
    ExtendableTextField vaultFamilyValue = new ExtendableTextField();
    
    /** Label for the Vault Application field. */
    JBLabel vaultApplicationLabel = new JBLabel("Vault Application:");
    /** Text field for displaying the Vault Application. */
    ExtendableTextField vaultApplicationValue = new ExtendableTextField();
    
    /** Label for the Domain Type field. */
    JBLabel domainTypeLabel = new JBLabel("Domain Type:");
    /** Text field for displaying the Domain Type. */
    ExtendableTextField domainTypeValue = new ExtendableTextField();
    
    /** Label for the User field. */
    JBLabel userLabel = new JBLabel("User:");
    /** Text field for displaying the User. */
    ExtendableTextField userValue = new ExtendableTextField();

    /** Label for the Security Profile field. */
    JBLabel securityProfileLabel = new JBLabel("Security Profile:");
    /** Text field for displaying the user's security profile, and whether the user is a domain admin. */
    ExtendableTextField securityProfileValue = new ExtendableTextField();

    /** Label for the authentication method of the current connection. */
    JBLabel authenticationLabel = new JBLabel("Authentication:");
    /** Shows how the current connection authenticated; for an API token, a status pill shows its expiration. */
    ExtendableTextField authenticationValue = new ExtendableTextField();

    /** Holds the banner shown above the details when the API token needs attention; hidden otherwise. */
    JPanel tokenBannerHolder = new JPanel(new BorderLayout());

    /** Counts refreshes, so results of an earlier refresh that arrive late are ignored. Used on the EDT only. */
    private int refreshGeneration;

    /** Banners the user closed in this panel, keyed by Vault, token, and expiration date. */
    private final java.util.Set<String> dismissedTokenBanners = new java.util.HashSet<>();

    /** Formats dates the way the user's locale expects, such as {@code Mar 11, 2027}. */
    private static final DateTimeFormatter DISPLAY_DATE_FORMAT = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM);

    /** Pill color for a token that is valid for longer than the renewal window. */
    static final JBColor VALID_COLOR = new JBColor(new Color(0x3F8F4F), new Color(0x5FB865));
    /** Pill and text color for a token inside the renewal window. */
    static final JBColor RENEWAL_DUE_COLOR = new JBColor(new Color(0xB86E00), new Color(0xE0A04D));
    /** Pill color for a token whose expiration date has passed. */
    static final JBColor EXPIRED_COLOR = new JBColor(new Color(0xC7222D), new Color(0xF75464));

    /**
     * Initializes the Vault Info Panel with the specified project.
     *
     * @param project The toolbox project context.
     */
    public VaultInfoPanel(ToolboxProject project) {
        super(project);
        init();
    }

    /**
     * Configures the layout and components of the panel.
     */
    private void init() {
        this.setLayout(new BorderLayout());

        vaultNameValue.setDisabledTextColor(vaultDnsLabel.getForeground());
        vaultDnsValue.setDisabledTextColor(vaultDnsLabel.getForeground());
        vaultIdValue.setDisabledTextColor(vaultDnsLabel.getForeground());
        vaultReleaseValue.setDisabledTextColor(vaultDnsLabel.getForeground());
        vaultFamilyValue.setDisabledTextColor(vaultDnsLabel.getForeground());
        vaultApplicationValue.setDisabledTextColor(vaultDnsLabel.getForeground());
        domainTypeValue.setDisabledTextColor(vaultDnsLabel.getForeground());
        userValue.setDisabledTextColor(vaultDnsLabel.getForeground());
        securityProfileValue.setDisabledTextColor(vaultDnsLabel.getForeground());

        styleReadOnlyField(authenticationValue);
        tokenBannerHolder.setOpaque(false);
        tokenBannerHolder.setBorder(JBUI.Borders.emptyBottom(12));
        tokenBannerHolder.setVisible(false);
        if (toolboxProject != null) {
            toolboxProject.addApiAccessTokenListener(this::refreshAuthenticationInfo);
        }

        JPanel formPanel = FormBuilder.createFormBuilder()
                .addComponent(tokenBannerHolder, 0)
                .addLabeledComponent(vaultNameLabel, addInlineCopyIcon(vaultNameValue), 1, true)
                .addLabeledComponent(vaultDnsLabel, addInlineCopyIcon(vaultDnsValue), 1, true)
                .addLabeledComponent(vaultIdLabel, addInlineCopyIcon(vaultIdValue), 1, true)
                .addLabeledComponent(vaultReleaseLabel, addInlineCopyIcon(vaultReleaseValue), 1, true)
                .addLabeledComponent(vaultFamilyLabel, addInlineCopyIcon(vaultFamilyValue), 1, true)
                .addLabeledComponent(vaultApplicationLabel, addInlineCopyIcon(vaultApplicationValue), 1, true)
                .addLabeledComponent(domainTypeLabel, addInlineCopyIcon(domainTypeValue), 1, true)
                .addLabeledComponent(userLabel, addInlineCopyIcon(userValue), 1, true)
                .addLabeledComponent(securityProfileLabel, addInlineCopyIcon(securityProfileValue), 1, true)
                .addLabeledComponent(authenticationLabel, authenticationValue, 1, true)
                .getPanel();

        JPanel contentPanel = new JPanel(new GridBagLayout());
        contentPanel.setBorder(JBUI.Borders.empty(20, 20, 10, 20));

        GridBagConstraints constraints = new GridBagConstraints();
        constraints.fill = GridBagConstraints.HORIZONTAL;

        constraints.gridx = 0; constraints.gridy = 0; constraints.weightx = 0.05; constraints.weighty = 1.0;
        contentPanel.add(new JPanel(), constraints);
        constraints.gridx = 2; constraints.gridy = 0; constraints.weightx = 0.05; constraints.weighty = 1.0;
        contentPanel.add(new JPanel(), constraints);

        constraints.gridx = 1; constraints.weightx = 0.90; constraints.weighty = 1.0;
        constraints.anchor = GridBagConstraints.NORTH; constraints.insets = JBUI.emptyInsets();
        contentPanel.add(formPanel, constraints);

        this.add(contentPanel, BorderLayout.CENTER);
    }

    /**
     * Extension for ExtendableTextComponent that provides a copy-to-clipboard action.
     */
    private abstract static class CopyExtension implements ExtendableTextComponent.Extension {
        Icon currentIcon = AllIcons.Actions.Copy;
        String tooltip = "Copy to clipboard";

        private final Icon unhoveredIcon = new Icon() {
            /**
             * Paints the icon.
             *
             * @param component the component painted on
             * @param graphics  the graphics context
             * @param left      the left edge
             * @param top       the top edge
             */
            @Override
            public void paintIcon(Component component, Graphics graphics, int left, int top) {
                currentIcon.paintIcon(component, graphics, left, top);
            }

            /**
             * Gets the icon width.
             *
             * @return the icon width
             */
            @Override
            public int getIconWidth() {
                return currentIcon.getIconWidth();
            }

            /**
             * Gets the icon height.
             *
             * @return the icon height
             */
            @Override
            public int getIconHeight() {
                return currentIcon.getIconHeight();
            }
        };

        private final Icon hoveredIcon = new Icon() {
            /**
             * Paints the icon.
             *
             * @param component the component painted on
             * @param graphics  the graphics context
             * @param left      the left edge
             * @param top       the top edge
             */
            @Override
            public void paintIcon(Component component, Graphics graphics, int left, int top) {
                Graphics2D graphics2d = (Graphics2D) graphics.create();
                graphics2d.setColor(new com.intellij.ui.JBColor(new java.awt.Color(0, 0, 0, 20), new java.awt.Color(255, 255, 255, 30)));
                graphics2d.fillRoundRect(left - 2, top - 2, getIconWidth() + 4, getIconHeight() + 4, 4, 4);
                graphics2d.dispose();
                currentIcon.paintIcon(component, graphics, left, top);
            }

            /**
             * Gets the icon width.
             *
             * @return the icon width
             */
            @Override
            public int getIconWidth() {
                return currentIcon.getIconWidth();
            }

            /**
             * Gets the icon height.
             *
             * @return the icon height
             */
            @Override
            public int getIconHeight() {
                return currentIcon.getIconHeight();
            }
        };

        /**
         * Gets the icon to display.
         *
         * @param hovered whether the mouse is hovering over the icon
         * @return the icon
         */
        @Override
        public Icon getIcon(boolean hovered) {
            return hovered ? hoveredIcon : unhoveredIcon;
        }

        /**
         * Gets the tooltip text for the icon.
         *
         * @return the tooltip text
         */
        @Override
        public String getTooltip() {
            return "<html>" + tooltip + "</html>";
        }

        /**
         * Resets the icon and tooltip to their default state.
         */
        public void reset() {
            currentIcon = AllIcons.Actions.Copy;
            tooltip = "Copy to clipboard";
        }
    }

    /** The currently active copy extension. */
    private static CopyExtension activeExtension = null;
    
    /** The currently active extendable text field. */
    private static ExtendableTextField activeField = null;
    
    /** Timer to revert the copy icon to its default state. */
    private static final javax.swing.Timer revertTimer = new javax.swing.Timer(2000, event -> {
        if (activeExtension != null) {
            activeExtension.reset();
            if (activeField != null) {
                activeField.repaint();
            }
            activeExtension = null;
            activeField = null;
        }
    });
    static {
        revertTimer.setRepeats(false);
    }

    /**
     * Gives a text field the read-only look shared by every value in this panel.
     *
     * @param field the field to style
     */
    private void styleReadOnlyField(ExtendableTextField field) {
        field.setEditable(false);
        field.setBackground(com.intellij.util.ui.UIUtil.getPanelBackground());
        field.setForeground(vaultDnsLabel.getForeground());
        field.setDisabledTextColor(vaultDnsLabel.getForeground());
    }

    /**
     * Adds an inline copy icon to the end of a text field.
     *
     * @param field The text field to decorate.
     * @return The decorated text field wrapped in a JPanel.
     */
    private JPanel addInlineCopyIcon(ExtendableTextField field) {
        styleReadOnlyField(field);

        CopyExtension extension = new CopyExtension() {
            /**
             * Returns the click action that copies the field text to the system clipboard, shows
             * the checked icon and a "Copied to clipboard" balloon, resets any other field that was
             * showing its copied state, and starts the timer that reverts the icon.
             *
             * @return the copy action run when the icon is clicked
             */
            @Override
            public Runnable getActionOnClick() {
                return () -> {
                    String text = field.getText();
                    if (text != null && !text.isEmpty()) {
                        StringSelection selection = new StringSelection(text);
                        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(selection, selection);

                        if (activeExtension != null && activeExtension != this) {
                            activeExtension.reset();
                            if (activeField != null) {
                                activeField.repaint();
                            }
                        }

                        currentIcon = AllIcons.Actions.Checked;
                        tooltip = "Copied";
                        field.repaint();

                        JBPopupFactory.getInstance()
                                .createHtmlTextBalloonBuilder("Copied to clipboard", MessageType.INFO, null)
                                .setFadeoutTime(1000)
                                .setAnimationCycle(200)
                                .createBalloon()
                                .show(new RelativePoint(field, new Point(field.getWidth() - 12, field.getHeight() / 2)), Balloon.Position.above);

                        activeExtension = this;
                        activeField = field;

                        revertTimer.restart();
                    }
                };
            }
        };

        field.addExtension(extension);

        JPanel wrapper = new JPanel(new BorderLayout());
        wrapper.setOpaque(false);
        wrapper.add(field, BorderLayout.CENTER);

        return wrapper;
    }

    /**
     * Refreshes the details of the connected Vault. The DNS and the authentication method are known right away.
     * The rest comes from Vault in stages, and each field is filled as soon as its data arrives instead of after
     * every lookup: the signed-in user (User, Vault ID, Security Profile), then the domain information (Vault
     * Name, Vault Family, Vault Application, Domain Type), and, in parallel, the Vault release. Fields still waiting
     * show "Loading". Results that arrive after the connection changed are dropped.
     */
    public void refreshVaultInfo() {
        int generation = ++refreshGeneration;
        for (ExtendableTextField field : remoteFields()) {
            field.setText("");
            field.setToolTipText(null);
            field.getEmptyText().setText("");
        }
        vaultDnsValue.setText("");

        if (activeExtension != null) {
            activeExtension.reset();
            if (activeField != null) {
                activeField.repaint();
            }
            activeExtension = null;
            activeField = null;
        }

        refreshAuthenticationInfo();
        if (toolboxProject == null || !toolboxProject.isConnected()) return;

        vaultDnsValue.setText(toolboxProject.getVaultDNS());
        for (ExtendableTextField field : remoteFields()) {
            field.getEmptyText().setText("Loading");
        }

        com.intellij.openapi.application.ApplicationManager.getApplication().executeOnPooledThread(() -> {
            User user = toolboxProject.getVaultUser();
            Integer vaultId = toolboxProject.getVaultId();
            showWhenCurrent(generation, () -> {
                showValue(vaultIdValue, vaultId != null ? vaultId.toString() : "Unknown");
                if (user != null) {
                    showValue(userValue, user.getUserName());
                    userValue.setToolTipText(describeUser(user));
                    showValue(securityProfileValue, describeSecurityProfile(user));
                    securityProfileValue.setToolTipText(user.getSecurityProfile() != null
                            ? "API name: " + user.getSecurityProfile() : null);
                } else {
                    showValue(userValue, "Unknown");
                    showValue(securityProfileValue, "Unknown");
                }
            });

            String vaultName = toolboxProject.getVaultName();
            String vaultFamily = toolboxProject.getVaultFamily();
            String vaultApplication = toolboxProject.getVaultApplication();
            String domainType = toolboxProject.getDomainType();
            showWhenCurrent(generation, () -> {
                showValue(vaultNameValue, vaultName);
                showValue(vaultFamilyValue, vaultFamily);
                showValue(vaultApplicationValue, vaultApplication);
                showValue(domainTypeValue, domainType);
            });
        });

        com.intellij.openapi.application.ApplicationManager.getApplication().executeOnPooledThread(() -> {
            String vaultRelease = toolboxProject.getVaultRelease();
            showWhenCurrent(generation, () -> showValue(vaultReleaseValue, vaultRelease));
        });
    }

    /**
     * Returns the fields whose values come from Vault, as opposed to the DNS and the authentication method, which
     * are known locally.
     *
     * @return the fields
     */
    private java.util.List<ExtendableTextField> remoteFields() {
        return java.util.List.of(vaultNameValue, vaultIdValue, vaultReleaseValue, vaultFamilyValue,
                vaultApplicationValue, domainTypeValue, userValue, securityProfileValue);
    }

    /**
     * Runs an update on the event dispatch thread unless a newer refresh has started since the data was requested,
     * so a slow answer about a previous connection never overwrites the current one.
     *
     * @param generation the refresh the data belongs to
     * @param update     the update to run
     */
    private void showWhenCurrent(int generation, Runnable update) {
        com.intellij.openapi.application.ApplicationManager.getApplication().invokeLater(() -> {
            if (generation == refreshGeneration) {
                update.run();
            }
        }, com.intellij.openapi.application.ModalityState.any());
    }

    /**
     * Shows a value in a field and removes its "Loading" placeholder.
     *
     * @param field the field
     * @param value the value, or {@code null} to show "Unknown"
     */
    private static void showValue(ExtendableTextField field, String value) {
        field.getEmptyText().setText("");
        field.setText(value != null && !value.isEmpty() ? value : "Unknown");
    }

    /**
     * Describes the user's security profile by its readable name, adding "Domain Admin" when the user administers
     * the domain, such as {@code Vault Owner · Domain Admin}.
     *
     * @param user the signed-in user
     * @return the description, or "Unknown" when Vault did not return a security profile
     */
    static String describeSecurityProfile(User user) {
        String profile = VaultDisplayNames.readableLabel(user.getSecurityProfile());
        if (profile.isEmpty()) {
            profile = "Unknown";
        }
        return Boolean.TRUE.equals(user.getIsDomainAdmin()) ? profile + " \u00B7 Domain Admin" : profile;
    }

    /**
     * Builds the tooltip of the User field: the user's full name and email, then the time zone, locale, language,
     * and license type Vault uses for this user. Time zone comes first among the details because token expiry dates
     * and log timestamps follow it. Details Vault did not return are left out.
     *
     * @param user the signed-in user
     * @return the tooltip as HTML, or {@code null} when Vault returned none of the details
     */
    static String describeUser(User user) {
        StringBuilder tooltip = new StringBuilder();
        String fullName = joinNonBlank(user.getUserFirstName(), user.getUserLastName());
        if (!fullName.isEmpty()) {
            tooltip.append("<b>").append(escapeHtml(fullName)).append("</b>");
        }
        appendTooltipLine(tooltip, null, user.getUserEmail());
        appendTooltipLine(tooltip, "Time zone", user.getUserTimezone());
        appendTooltipLine(tooltip, "Locale", user.getUserLocale());
        appendTooltipLine(tooltip, "Language", user.getUserLanguage());
        appendTooltipLine(tooltip, "License", VaultDisplayNames.readableLabel(user.getLicenseType()));
        return tooltip.isEmpty() ? null : "<html>" + tooltip + "</html>";
    }

    /**
     * Adds one line to a tooltip when the value is not blank.
     *
     * @param tooltip the tooltip being built
     * @param caption the caption shown before the value, or {@code null} for the value alone
     * @param value   the value
     */
    private static void appendTooltipLine(StringBuilder tooltip, String caption, String value) {
        if (value == null || value.isBlank()) {
            return;
        }
        if (!tooltip.isEmpty()) {
            tooltip.append("<br>");
        }
        if (caption != null) {
            tooltip.append(caption).append(": ");
        }
        tooltip.append(escapeHtml(value.trim()));
    }

    /**
     * Joins the non-blank values with a space.
     *
     * @param values the values
     * @return the joined text, or an empty string when every value is blank
     */
    private static String joinNonBlank(String... values) {
        StringBuilder joined = new StringBuilder();
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                if (!joined.isEmpty()) {
                    joined.append(' ');
                }
                joined.append(value.trim());
            }
        }
        return joined.toString();
    }

    /**
     * Escapes text for use inside an HTML tooltip.
     *
     * @param text the text
     * @return the escaped text
     */
    private static String escapeHtml(String text) {
        return com.intellij.openapi.util.text.StringUtil.escapeXmlEntities(text);
    }

    /**
     * Shows how the current connection authenticated. For an API token, a status pill in the field shows how long
     * it stays valid, and a banner above the details appears when it expires within the renewal window or its
     * date has passed. Reads only local state, so it runs on the EDT.
     */
    void refreshAuthenticationInfo() {
        boolean connected = toolboxProject != null && toolboxProject.isConnected();
        ApiAccessTokenSession tokenSession = connected ? toolboxProject.getApiAccessTokenSession() : null;
        authenticationLabel.setVisible(connected);
        authenticationValue.setVisible(connected);
        authenticationValue.setExtensions(java.util.List.of());
        refreshTokenBanner(connected ? toolboxProject.getVaultDNS() : null, tokenSession);
        if (!connected) {
            return;
        }
        if (tokenSession == null) {
            com.veeva.vault.toolbox.intellij.settings.Vault activeVault = toolboxProject.getActiveVault();
            boolean sessionId = activeVault != null
                    && activeVault.getAuthenticationType() == com.veeva.vault.toolbox.intellij.settings.Vault.AuthenticationType.SESSION_ID;
            authenticationValue.setText(sessionId ? "Session ID" : "Username & Password");
            authenticationValue.setToolTipText(null);
            return;
        }
        String tokenName = tokenSession.getTokenName();
        authenticationValue.setText("API Token");
        authenticationValue.setToolTipText(tokenName.isEmpty() ? null : "Token: " + tokenName);
        authenticationValue.setExtensions(java.util.List.of(createTokenStatusPill(tokenSession, LocalDate.now())));
    }

    /**
     * Creates the status pill for the token behind the connection. Clicking it opens the API token actions.
     *
     * @param tokenSession the token
     * @param today        the current date
     * @return the pill, shown at the end of the Authentication field
     */
    private StatusPill createTokenStatusPill(ApiAccessTokenSession tokenSession, LocalDate today) {
        LocalDate expirationDate = tokenSession.getExpirationDate();
        String namePrefix = tokenSession.getTokenName().isEmpty() ? ""
                : "<b>" + com.intellij.openapi.util.text.StringUtil.escapeXmlEntities(tokenSession.getTokenName()) + "</b><br>";
        String clickHint = "<br>Click for token actions.";
        if (expirationDate == null) {
            return new StatusPill(authenticationValue, "No expiry date", JBColor.GRAY,
                    namePrefix + "Expiration date unknown. Set it to get a renewal reminder." + clickHint,
                    this::showApiTokenActions);
        }
        String dateText = DISPLAY_DATE_FORMAT.format(expirationDate);
        String sourceNote = tokenSession.getExpirationSource() == ApiAccessTokenSession.ExpirationSource.DETECTED_FROM_VAULT
                ? " (from Vault)" : "";
        long remainingDays = ApiAccessTokens.daysUntilExpiration(expirationDate, today);
        if (remainingDays < 0) {
            return new StatusPill(authenticationValue, "Expired", EXPIRED_COLOR,
                    namePrefix + "Expired on " + dateText + sourceNote + clickHint, this::showApiTokenActions);
        }
        String text = remainingDays == 0 ? "Expires today" : remainingDays + (remainingDays == 1 ? " day left" : " days left");
        JBColor color = tokenSession.isRenewalDue(today) ? RENEWAL_DUE_COLOR : VALID_COLOR;
        return new StatusPill(authenticationValue, text, color,
                namePrefix + "Expires on " + dateText + sourceNote + clickHint, this::showApiTokenActions);
    }

    /**
     * Shows a banner above the details when the token behind the connection expires within the renewal window or
     * its expiration date has passed, unless the user closed that banner already. Otherwise hides it.
     *
     * @param vaultDns     the connected Vault, or {@code null} when not connected
     * @param tokenSession the token behind the connection, or {@code null}
     */
    private void refreshTokenBanner(String vaultDns, ApiAccessTokenSession tokenSession) {
        tokenBannerHolder.removeAll();
        tokenBannerHolder.setVisible(false);
        LocalDate today = LocalDate.now();
        LocalDate expirationDate = tokenSession != null ? tokenSession.getExpirationDate() : null;
        boolean expired = ApiAccessTokens.isExpired(expirationDate, today);
        if (vaultDns == null || expirationDate == null || (!expired && !tokenSession.isRenewalDue(today))) {
            return;
        }
        String bannerKey = vaultDns.toLowerCase(java.util.Locale.ROOT) + "|"
                + Integer.toHexString(tokenSession.getAuthorizationValue().hashCode()) + "|" + expirationDate;
        if (dismissedTokenBanners.contains(bannerKey)) {
            return;
        }
        String dateText = DISPLAY_DATE_FORMAT.format(expirationDate);
        InlineBanner banner;
        if (expired) {
            banner = new InlineBanner("API token expired on " + dateText + ".", EditorNotificationPanel.Status.Error);
            banner.addAction("Renew", () -> ApiAccessTokenRenewal.startRenewal(toolboxProject));
            banner.addAction("Fix date", () -> ApiAccessTokenRenewal.changeExpirationDate(toolboxProject, () -> { }));
        } else {
            long remainingDays = ApiAccessTokens.daysUntilExpiration(expirationDate, today);
            String when = remainingDays == 0 ? "today" : "in " + remainingDays + (remainingDays == 1 ? " day." : " days.");
            banner = new InlineBanner("API token expires " + when, EditorNotificationPanel.Status.Warning);
            banner.addAction("Renew", () -> ApiAccessTokenRenewal.startRenewal(toolboxProject));
        }
        banner.showCloseButton(true);
        banner.setCloseAction(() -> {
            dismissedTokenBanners.add(bannerKey);
            tokenBannerHolder.setVisible(false);
        });
        tokenBannerHolder.add(banner, BorderLayout.CENTER);
        tokenBannerHolder.setVisible(true);
        tokenBannerHolder.revalidate();
        tokenBannerHolder.repaint();
    }

    /**
     * Shows the API token actions, the same ones as in the tool window's options menu, below the Authentication
     * field.
     */
    private void showApiTokenActions() {
        JBPopupFactory.getInstance()
                .createActionGroupPopup(null, ApiTokenActions.createGroup(),
                        DataManager.getInstance().getDataContext(authenticationValue),
                        JBPopupFactory.ActionSelectionAid.SPEEDSEARCH, false)
                .showUnderneathOf(authenticationValue);
    }

    /**
     * A small rounded status label drawn at the end of a read-only field, such as "Valid until Mar 11, 2027".
     * Darkens on hover and runs an action when clicked.
     */
    private static final class StatusPill implements ExtendableTextComponent.Extension {

        private final JComponent owner;
        private final String text;
        private final Color color;
        private final String tooltip;
        private final Runnable onClick;

        /**
         * Creates the pill.
         *
         * @param owner   the field the pill is drawn in, used to measure the text
         * @param text    the pill text
         * @param color   the text color; the background is a translucent version of it
         * @param tooltip the tooltip as HTML body content, without {@code <html>} tags
         * @param onClick the action to run when the pill is clicked
         */
        StatusPill(JComponent owner, String text, Color color, String tooltip, Runnable onClick) {
            this.owner = owner;
            this.text = text;
            this.color = color;
            this.tooltip = tooltip;
            this.onClick = onClick;
        }

        /**
         * Returns the pill drawn as an icon.
         *
         * @param hovered whether the mouse is over the pill
         * @return the icon
         */
        @Override
        public Icon getIcon(boolean hovered) {
            return new PillIcon(hovered);
        }

        /**
         * Returns the tooltip.
         *
         * @return the tooltip
         */
        @Override
        public String getTooltip() {
            return tooltip;
        }

        /**
         * Returns the click action.
         *
         * @return the action
         */
        @Override
        public Runnable getActionOnClick() {
            return onClick;
        }

        /** Paints the pill's rounded background and text. */
        private final class PillIcon implements Icon {

            private final boolean hovered;

            /**
             * Creates the icon.
             *
             * @param hovered whether to paint the hover state
             */
            PillIcon(boolean hovered) {
                this.hovered = hovered;
            }

            /**
             * Paints the pill.
             *
             * @param component the component painted on
             * @param graphics  the graphics context
             * @param left      the left edge
             * @param top       the top edge
             */
            @Override
            public void paintIcon(Component component, Graphics graphics, int left, int top) {
                Graphics2D pillGraphics = (Graphics2D) graphics.create();
                try {
                    pillGraphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    pillGraphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                    pillGraphics.setColor(new Color(color.getRed(), color.getGreen(), color.getBlue(), hovered ? 70 : 40));
                    int height = getIconHeight();
                    pillGraphics.fillRoundRect(left, top, getIconWidth(), height, height, height);
                    pillGraphics.setFont(JBUI.Fonts.smallFont());
                    FontMetrics metrics = pillGraphics.getFontMetrics();
                    pillGraphics.setColor(color);
                    pillGraphics.drawString(text, left + JBUI.scale(8), top + (height - metrics.getHeight()) / 2 + metrics.getAscent());
                } finally {
                    pillGraphics.dispose();
                }
            }

            /**
             * Measures the pill width: the text plus padding on both sides.
             *
             * @return the width in pixels
             */
            @Override
            public int getIconWidth() {
                return owner.getFontMetrics(JBUI.Fonts.smallFont()).stringWidth(text) + JBUI.scale(16);
            }

            /**
             * Measures the pill height: the small font's line height plus a little padding.
             *
             * @return the height in pixels
             */
            @Override
            public int getIconHeight() {
                return owner.getFontMetrics(JBUI.Fonts.smallFont()).getHeight() + JBUI.scale(2);
            }
        }
    }
}
