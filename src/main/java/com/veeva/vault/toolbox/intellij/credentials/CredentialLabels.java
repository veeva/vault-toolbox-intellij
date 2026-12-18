package com.veeva.vault.toolbox.intellij.credentials;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.veeva.vault.toolbox.intellij.settings.AppSettings;
import com.veeva.vault.toolbox.intellij.settings.SavedCredential;
import com.veeva.vault.toolbox.intellij.settings.Vault;
import com.veeva.vault.vapil.api.client.VaultClient;
import com.veeva.vault.vapil.api.model.common.User;
import com.veeva.vault.vapil.api.model.response.DomainResponse;
import com.veeva.vault.vapil.api.model.response.UserRetrieveResponse;
import com.veeva.vault.vapil.api.request.DomainRequest;
import com.veeva.vault.vapil.api.request.UserRequest;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * Suggests labels for new saved credentials in the form {@code Vault name · user}, such as
 * {@code PromoMats Sandbox · jdoe}. Every suggestion follows the same pattern whatever order credentials were saved
 * in, and a suggestion is never a label that is already taken, so accepting it never overwrites another saved
 * credential. When the same Vault and user are saved another way, the sign-in method is added, such as
 * {@code PromoMats Sandbox · jdoe (API token)}; a number is the last resort.
 */
public final class CredentialLabels {

    private static final Logger logger = LoggerFactory.getLogger(CredentialLabels.class);

    /**
     * Separates the Vault name from the user in a suggested label.
     */
    static final String SEPARATOR = " · ";

    /**
     * Prevents instantiation of this utility class.
     */
    private CredentialLabels() {
    }

    /**
     * Suggests a label that no saved credential uses yet.
     *
     * @param vaultName          the Vault name from Vault, or {@code null} or "Unknown" when not known
     * @param vaultDns           the Vault DNS, used when the Vault name is not known
     * @param username           the signed-in username, or {@code null} when not known
     * @param authenticationType how the user signed in
     * @param takenLabels        the labels of the saved credentials; compared without regard to case
     * @return the suggested label
     */
    public static String suggest(@Nullable String vaultName, String vaultDns, @Nullable String username,
                                 Vault.AuthenticationType authenticationType, Collection<String> takenLabels) {
        String vaultPart = vaultName != null && !vaultName.isBlank() && !"Unknown".equals(vaultName.trim())
                ? vaultName.trim()
                : shortDns(vaultDns);
        String userPart = userPart(username);
        String plainLabel = userPart.isEmpty() ? vaultPart : vaultPart + SEPARATOR + userPart;
        if (!isTaken(plainLabel, takenLabels)) {
            return plainLabel;
        }
        String labelWithMethod = plainLabel + " (" + describeMethod(authenticationType) + ")";
        if (!isTaken(labelWithMethod, takenLabels)) {
            return labelWithMethod;
        }
        int number = 2;
        while (isTaken(labelWithMethod + " (" + number + ")", takenLabels)) {
            number++;
        }
        return labelWithMethod + " (" + number + ")";
    }

    /**
     * Suggests a label right away from what is known without asking Vault: the first part of the DNS and, for a
     * username and password sign-in, the username.
     *
     * @param vaultDns           the Vault DNS
     * @param username           the username, or {@code null}
     * @param authenticationType how the user signed in
     * @return the suggested label
     */
    public static String suggestWithoutVault(String vaultDns, @Nullable String username,
                                             Vault.AuthenticationType authenticationType) {
        String knownUsername = authenticationType == Vault.AuthenticationType.BASIC ? username : null;
        return suggest(null, vaultDns, knownUsername, authenticationType, savedLabels());
    }

    /**
     * Asks Vault for the Vault name and the signed-in user on a pooled thread, then hands the suggested label to
     * the callback on the event dispatch thread. Nothing is handed over when the client is missing or Vault cannot
     * be reached; the caller keeps the label from {@link #suggestWithoutVault}.
     *
     * @param client             a client signed in to the Vault being saved, or {@code null}
     * @param vaultDns           the Vault DNS
     * @param username           the username typed at sign-in, or {@code null}
     * @param authenticationType how the user signed in
     * @param onSuggested        receives the label on the event dispatch thread
     */
    public static void suggestFromVault(@Nullable VaultClient client, String vaultDns, @Nullable String username,
                                        Vault.AuthenticationType authenticationType, Consumer<String> onSuggested) {
        if (client == null) {
            return;
        }
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            try {
                UserRetrieveResponse userResponse = client.newRequest(UserRequest.class).validateSessionUser();
                if (userResponse == null || userResponse.isFailure()
                        || userResponse.getUsers() == null || userResponse.getUsers().isEmpty()) {
                    return;
                }
                User user = userResponse.getUsers().get(0).getUser();
                String signedInUsername = user != null && user.getUserName() != null ? user.getUserName() : username;
                String vaultName = findVaultName(client, userResponse.getHeaderVaultId());
                ApplicationManager.getApplication().invokeLater(() -> onSuggested.accept(
                        suggest(vaultName, vaultDns, signedInUsername, authenticationType, savedLabels())),
                        ModalityState.any());
            } catch (Exception lookupFailure) {
                logger.debug("Could not read the Vault name for a credential label suggestion", lookupFailure);
            }
        });
    }

    /**
     * Finds the name of a Vault in the domain information of the signed-in user.
     *
     * @param client  a signed-in client
     * @param vaultId the Vault ID, or {@code null}
     * @return the Vault name, or {@code null} when it cannot be found
     */
    private static @Nullable String findVaultName(VaultClient client, @Nullable Integer vaultId) {
        if (vaultId == null) {
            return null;
        }
        DomainResponse response = client.newRequest(DomainRequest.class).retrieveDomainInformation();
        if (response == null || response.isFailure() || response.getDomain() == null
                || response.getDomain().getVaults() == null) {
            return null;
        }
        for (DomainResponse.Domain.DomainVault vault : response.getDomain().getVaults()) {
            if (String.valueOf(vaultId).equals(String.valueOf(vault.getId()))) {
                return vault.getVaultName();
            }
        }
        return null;
    }

    /**
     * Returns the labels of the saved credentials.
     *
     * @return the labels; empty when the settings are not available
     */
    private static List<String> savedLabels() {
        List<String> labels = new ArrayList<>();
        AppSettings.AppState state = AppSettings.getInstance().getState();
        if (state != null) {
            for (SavedCredential credential : state.savedCredentials) {
                labels.add(credential.label);
            }
        }
        return labels;
    }

    /**
     * Returns the first part of a Vault DNS, such as {@code myvault} for {@code myvault.veevavault.com}.
     *
     * @param vaultDns the Vault DNS
     * @return the first part, the whole value when it has no dot, or "Vault" when it is blank
     */
    static String shortDns(@Nullable String vaultDns) {
        if (vaultDns == null || vaultDns.isBlank()) {
            return "Vault";
        }
        String trimmed = vaultDns.trim();
        int firstDot = trimmed.indexOf('.');
        return firstDot > 0 ? trimmed.substring(0, firstDot) : trimmed;
    }

    /**
     * Returns the part of a username before the {@code @}, such as {@code jdoe} for {@code jdoe@example.com}.
     *
     * @param username the username, or {@code null}
     * @return the part before the {@code @}, the whole username when it has none, or an empty string
     */
    static String userPart(@Nullable String username) {
        if (username == null || username.isBlank()) {
            return "";
        }
        String trimmed = username.trim();
        int atSignIndex = trimmed.indexOf('@');
        return atSignIndex > 0 ? trimmed.substring(0, atSignIndex) : trimmed;
    }

    /**
     * Names a sign-in method for a label, such as {@code API token}.
     *
     * @param authenticationType the sign-in method
     * @return the name
     */
    static String describeMethod(Vault.AuthenticationType authenticationType) {
        return switch (authenticationType) {
            case API_TOKEN -> "API token";
            case SESSION_ID -> "session ID";
            default -> "password";
        };
    }

    /**
     * Tells whether a label is already used, without regard to case.
     *
     * @param label       the label
     * @param takenLabels the labels in use
     * @return {@code true} when a saved credential already uses the label
     */
    private static boolean isTaken(String label, Collection<String> takenLabels) {
        String wanted = label.toLowerCase(Locale.ROOT);
        for (String taken : takenLabels) {
            if (taken != null && taken.trim().toLowerCase(Locale.ROOT).equals(wanted)) {
                return true;
            }
        }
        return false;
    }
}
