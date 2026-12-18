package com.veeva.vault.toolbox.intellij.ui;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.ui.ColoredListCellRenderer;
import com.intellij.ui.SimpleTextAttributes;
import com.intellij.util.ui.EmptyIcon;
import com.veeva.vault.toolbox.core.auth.ApiAccessTokens;
import com.veeva.vault.toolbox.intellij.settings.SavedCredential;
import com.veeva.vault.toolbox.intellij.settings.Vault;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.awt.*;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Popup that lists the saved credentials under the login form's picker button. Each entry shows its label and,
 * in gray, the Vault DNS, the sign-in method or username, and for API tokens how long the token stays valid, in
 * orange inside the renewal window and red once expired. The loaded entry has a check mark. "New Credential" at
 * the top clears the form. Used by the login panel and, through it, by Compare Vaults.
 */
final class SavedCredentialPicker {

    /**
     * Separates the details shown after a label.
     */
    private static final String DETAIL_SEPARATOR = "  ·  ";

    /**
     * Prevents instantiation of this utility class.
     */
    private SavedCredentialPicker() {
    }

    /**
     * One entry of the popup: a saved credential, or "New Credential" when {@code credential} is {@code null}.
     *
     * @param credential the saved credential, or {@code null} for "New Credential"
     */
    private record Choice(@Nullable SavedCredential credential) {
    }

    /**
     * Shows the popup below a component.
     *
     * @param invoker      the component the popup opens under
     * @param credentials  the saved credentials
     * @param loaded       the credential loaded in the form, or {@code null} when the form holds a new credential
     * @param onLoad       receives the credential the user picks
     * @param onNew        runs when the user picks "New Credential"
     */
    static void show(Component invoker, List<SavedCredential> credentials, @Nullable SavedCredential loaded,
                     Consumer<SavedCredential> onLoad, Runnable onNew) {
        List<Choice> choices = new ArrayList<>();
        choices.add(new Choice(null));
        Choice loadedChoice = choices.get(0);
        for (SavedCredential credential : credentials) {
            Choice choice = new Choice(credential);
            choices.add(choice);
            if (credential == loaded) {
                loadedChoice = choice;
            }
        }
        JBPopupFactory.getInstance()
                .createPopupChooserBuilder(choices)
                .setRenderer(new ChoiceRenderer(loaded, LocalDate.now()))
                .setSelectedValue(loadedChoice, true)
                .setNamerForFiltering(choice -> choice.credential() == null ? "New Credential" : labelOf(choice.credential()))
                .setItemChosenCallback(choice -> {
                    if (choice.credential() == null) {
                        onNew.run();
                    } else {
                        onLoad.accept(choice.credential());
                    }
                })
                .createPopup()
                .showUnderneathOf(invoker);
    }

    /**
     * Returns the label of a saved credential, or its DNS when it has no label.
     *
     * @param credential the saved credential
     * @return the text to show
     */
    static String labelOf(SavedCredential credential) {
        return credential.label != null && !credential.label.isBlank() ? credential.label : credential.vaultDNS;
    }

    /**
     * Describes who or how a saved credential signs in: the username for a password, otherwise the method.
     *
     * @param credential the saved credential
     * @return the description, such as {@code jdoe@example.com} or {@code API token}
     */
    static String describeSignIn(SavedCredential credential) {
        if (credential.authenticationType == Vault.AuthenticationType.API_TOKEN) {
            return "API token";
        }
        if (credential.authenticationType == Vault.AuthenticationType.SESSION_ID) {
            return "Session ID";
        }
        return credential.username != null && !credential.username.isBlank() ? credential.username : "Password";
    }

    /**
     * Reads the expiration date of a saved API token.
     *
     * @param credential the saved credential
     * @return the date, or {@code null} when the credential is not a token or its date is unknown or invalid
     */
    private static @Nullable LocalDate tokenExpiration(SavedCredential credential) {
        if (credential.authenticationType != Vault.AuthenticationType.API_TOKEN) {
            return null;
        }
        try {
            return ApiAccessTokens.parseExpirationDate(credential.apiTokenExpirationDate).orElse(null);
        } catch (DateTimeException invalidDate) {
            return null;
        }
    }

    /**
     * Draws a popup entry: a check mark for the loaded entry, the label, and the details in gray.
     */
    private static final class ChoiceRenderer extends ColoredListCellRenderer<Choice> {

        private final SavedCredential loaded;
        private final LocalDate today;

        /**
         * Creates the renderer.
         *
         * @param loaded the credential loaded in the form, or {@code null}
         * @param today  the current date, for token expiry
         */
        ChoiceRenderer(@Nullable SavedCredential loaded, LocalDate today) {
            this.loaded = loaded;
            this.today = today;
        }

        /**
         * Fills in one entry.
         *
         * @param list     the popup list
         * @param choice   the entry
         * @param index    the row
         * @param selected whether the row is selected
         * @param hasFocus whether the row has focus
         */
        @Override
        protected void customizeCellRenderer(JList<? extends Choice> list, Choice choice, int index,
                                             boolean selected, boolean hasFocus) {
            SavedCredential credential = choice.credential();
            boolean isLoaded = credential == loaded;
            if (credential == null) {
                setIcon(isLoaded ? AllIcons.Actions.Checked : AllIcons.General.Add);
                append("New Credential", isLoaded ? SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES
                        : SimpleTextAttributes.REGULAR_ATTRIBUTES);
                setToolTipText(null);
                return;
            }
            setIcon(isLoaded ? AllIcons.Actions.Checked : EmptyIcon.ICON_16);
            append(labelOf(credential), isLoaded ? SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES
                    : SimpleTextAttributes.REGULAR_ATTRIBUTES);
            append("    ");
            append(credential.vaultDNS + DETAIL_SEPARATOR + describeSignIn(credential),
                    SimpleTextAttributes.GRAYED_ATTRIBUTES);
            LocalDate expiration = tokenExpiration(credential);
            if (expiration != null) {
                append(DETAIL_SEPARATOR, SimpleTextAttributes.GRAYED_ATTRIBUTES);
                append(describeExpiry(expiration), expiryAttributes(expiration));
            }
            setToolTipText(credential.vaultDNS);
        }

        /**
         * Words how long a token stays valid, the same way as the Vault Info panel.
         *
         * @param expiration the token's last valid day
         * @return text such as {@code 12 days left}, {@code Expires today}, or {@code Expired}
         */
        private String describeExpiry(LocalDate expiration) {
            long remainingDays = ApiAccessTokens.daysUntilExpiration(expiration, today);
            if (remainingDays < 0) {
                return "Expired";
            }
            if (remainingDays == 0) {
                return "Expires today";
            }
            return remainingDays + (remainingDays == 1 ? " day left" : " days left");
        }

        /**
         * Colors the token expiry: red once expired, orange inside the renewal window, gray otherwise.
         *
         * @param expiration the token's last valid day
         * @return the text attributes
         */
        private SimpleTextAttributes expiryAttributes(LocalDate expiration) {
            if (ApiAccessTokens.isExpired(expiration, today)) {
                return new SimpleTextAttributes(SimpleTextAttributes.STYLE_PLAIN, VaultInfoPanel.EXPIRED_COLOR);
            }
            if (ApiAccessTokens.isRenewalDue(expiration, today)) {
                return new SimpleTextAttributes(SimpleTextAttributes.STYLE_PLAIN, VaultInfoPanel.RENEWAL_DUE_COLOR);
            }
            return SimpleTextAttributes.GRAYED_ATTRIBUTES;
        }
    }
}
