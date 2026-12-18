package com.veeva.vault.toolbox.intellij.ui;

import com.intellij.notification.Notification;
import com.intellij.notification.NotificationAction;
import com.intellij.notification.NotificationGroupManager;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.options.ShowSettingsUtil;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import com.veeva.vault.toolbox.core.auth.ApiAccessTokenRecord;
import com.veeva.vault.toolbox.core.auth.ApiAccessTokenRequest;
import com.veeva.vault.toolbox.core.auth.ApiAccessTokens;
import com.veeva.vault.toolbox.core.auth.GeneratedApiAccessTokenResponse;
import com.veeva.vault.toolbox.intellij.credentials.ApiAccessTokenSession;
import com.veeva.vault.toolbox.intellij.credentials.UserApiAccessTokens;
import com.veeva.vault.toolbox.intellij.credentials.VaultCredentialManager;
import com.veeva.vault.toolbox.intellij.project.ToolboxProject;
import com.veeva.vault.toolbox.intellij.settings.AppSettings;
import com.veeva.vault.toolbox.intellij.settings.AppSettingsConfigurable;
import com.veeva.vault.toolbox.intellij.settings.SavedCredential;
import com.veeva.vault.toolbox.intellij.settings.Vault;
import com.veeva.vault.vapil.api.client.VaultClient;
import com.veeva.vault.vapil.api.model.response.QueryResponse;
import com.veeva.vault.vapil.api.model.response.VaultResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Offers to renew an API access token that is about to expire, and generates new tokens on request.
 * <p>
 * After a sign-in with a token that expires in fewer than {@link ApiAccessTokens#RENEWAL_WINDOW_DAYS} days,
 * a balloon notification asks whether to renew it, at most once per token per IDE session. Renewing generates
 * a new token on the same Vault with the name and expiration date the user picks, signs in with it, stores it
 * in the saved credential that held the old token, and shows the new value once so it can be copied.
 */
public final class ApiAccessTokenRenewal {

    private static final Logger logger = LoggerFactory.getLogger(ApiAccessTokenRenewal.class);

    /** ID of the notification group registered in {@code plugin.xml}. */
    private static final String NOTIFICATION_GROUP_ID = "Vault Toolbox";

    /** Tokens already offered a renewal in this IDE session, keyed by Vault, a hash of the token, and its expiration date. */
    private static final Set<String> OFFERED_RENEWALS = ConcurrentHashMap.newKeySet();

    /** Whether the reminder about saved tokens has been shown in this IDE session. */
    private static final AtomicBoolean SAVED_TOKENS_REMINDER_SHOWN = new AtomicBoolean(false);

    /**
     * Prevents instantiation of this utility class.
     */
    private ApiAccessTokenRenewal() {
    }

    /**
     * Shows a renewal notification when the current connection uses an API access token that expires in fewer
     * than {@link ApiAccessTokens#RENEWAL_WINDOW_DAYS} days and has not been offered a renewal yet in this
     * IDE session. Safe to call from any thread.
     *
     * @param toolboxProject the project whose connection to check
     */
    public static void promptIfRenewalDue(ToolboxProject toolboxProject) {
        ApiAccessTokenSession tokenSession = toolboxProject.getApiAccessTokenSession();
        String vaultDns = toolboxProject.getVaultDNS();
        LocalDate today = LocalDate.now();
        if (tokenSession == null || vaultDns == null || !tokenSession.isRenewalDue(today)) {
            return;
        }
        String renewalKey = vaultDns.toLowerCase(Locale.ROOT) + "|"
                + Integer.toHexString(tokenSession.getAuthorizationValue().hashCode()) + "|"
                + tokenSession.getExpirationDate();
        if (!OFFERED_RENEWALS.add(renewalKey)) {
            return;
        }
        ApplicationManager.getApplication().invokeLater(
                () -> showRenewalNotification(toolboxProject, vaultDns, tokenSession, today), ModalityState.nonModal());
    }

    /**
     * Shows one reminder per IDE session when saved API access tokens expire within
     * {@link ApiAccessTokens#RENEWAL_WINDOW_DAYS} days or have already expired, based on the expiration dates
     * stored with the saved credentials. Vault is not contacted. The credential used for automatic sign-in is left
     * out, because signing in with it offers a renewal on its own. Safe to call from any thread.
     *
     * @param project                 the project to show the reminder in
     * @param autoConnectCredentialId the ID of the saved credential used for automatic sign-in, or {@code null}
     */
    public static void remindAboutSavedTokens(Project project, String autoConnectCredentialId) {
        AppSettings.AppState appState = AppSettings.getInstance().getState();
        if (appState == null) {
            return;
        }
        LocalDate today = LocalDate.now();
        List<String> expiredLines = new ArrayList<>();
        List<String> expiringLines = new ArrayList<>();
        for (SavedCredential savedCredential : appState.savedCredentials) {
            if (savedCredential.authenticationType != Vault.AuthenticationType.API_TOKEN
                    || (autoConnectCredentialId != null && autoConnectCredentialId.equals(savedCredential.id))) {
                continue;
            }
            LocalDate expirationDate = ToolboxProject.parseSavedExpirationDate(savedCredential);
            boolean expired = ApiAccessTokens.isExpired(expirationDate, today);
            if (!expired && !ApiAccessTokens.isRenewalDue(expirationDate, today)) {
                continue;
            }
            String label = savedCredential.label != null && !savedCredential.label.isBlank()
                    ? savedCredential.label : savedCredential.vaultDNS;
            String line = "<b>" + escapeHtml(label) + "</b>: " + ApiAccessTokens.describeRemainingTime(expirationDate, today);
            (expired ? expiredLines : expiringLines).add(line);
        }
        if (expiredLines.isEmpty() && expiringLines.isEmpty()) {
            return;
        }
        if (!SAVED_TOKENS_REMINDER_SHOWN.compareAndSet(false, true)) {
            return;
        }
        List<String> lines = new ArrayList<>(expiredLines);
        lines.addAll(expiringLines);
        int tokenCount = lines.size();
        String title = tokenCount == 1 ? "A saved API access token needs attention"
                : tokenCount + " saved API access tokens need attention";
        String content = String.join("<br>", lines)
                + "<br>Sign in with a credential to renew its token, or use Create a new one with your password on the"
                + " API Token sign-in tab when it has expired.";
        ApplicationManager.getApplication().invokeLater(() -> {
            if (project.isDisposed()) {
                return;
            }
            Notification notification = NotificationGroupManager.getInstance()
                    .getNotificationGroup(NOTIFICATION_GROUP_ID)
                    .createNotification(title, content, expiredLines.isEmpty() ? NotificationType.INFORMATION : NotificationType.WARNING);
            notification.addAction(NotificationAction.createSimpleExpiring("Open Settings", () ->
                    ShowSettingsUtil.getInstance().showSettingsDialog(project, AppSettingsConfigurable.class)));
            notification.addAction(NotificationAction.createSimpleExpiring("Dismiss", () -> { }));
            notification.notify(project);
        }, ModalityState.nonModal());
    }

    /**
     * Shows the balloon that offers to renew the token.
     *
     * @param toolboxProject the project whose connection uses the token
     * @param vaultDns       the Vault the token belongs to
     * @param tokenSession   the token that is about to expire
     * @param today          the current date
     */
    private static void showRenewalNotification(ToolboxProject toolboxProject, String vaultDns,
                                                ApiAccessTokenSession tokenSession, LocalDate today) {
        LocalDate expirationDate = tokenSession.getExpirationDate();
        String tokenLabel = tokenSession.getTokenName().isEmpty()
                ? "Your API access token"
                : "Your API access token \"" + escapeHtml(tokenSession.getTokenName()) + "\"";
        String content = tokenLabel + " for <b>" + escapeHtml(vaultDns) + "</b> expires on <b>" + expirationDate
                + "</b> (" + ApiAccessTokens.describeRemainingTime(expirationDate, today) + ")."
                + " Would you like to renew it now?";
        Notification notification = NotificationGroupManager.getInstance()
                .getNotificationGroup(NOTIFICATION_GROUP_ID)
                .createNotification("API access token expires soon", content, NotificationType.INFORMATION);
        notification.addAction(NotificationAction.createSimpleExpiring("Renew token",
                () -> renewIfStillConnectedWith(toolboxProject, vaultDns, tokenSession)));
        notification.addAction(NotificationAction.createSimpleExpiring("Not now", () -> { }));
        notification.notify(toolboxProject.getProject());
    }

    /**
     * Starts a renewal from the reminder only when the project is still signed in to the same Vault with the same
     * token. The balloon can be clicked long after it appeared, when the user may have signed in elsewhere, and
     * renewing then would act on a different Vault or token.
     *
     * @param toolboxProject the project the reminder was shown for
     * @param vaultDns       the Vault the reminder named
     * @param tokenSession   the token the reminder named
     */
    private static void renewIfStillConnectedWith(ToolboxProject toolboxProject, String vaultDns,
                                                  ApiAccessTokenSession tokenSession) {
        ApiAccessTokenSession currentToken = toolboxProject.getApiAccessTokenSession();
        boolean sameConnection = currentToken != null
                && vaultDns.equalsIgnoreCase(toolboxProject.getVaultDNS())
                && currentToken.getAuthorizationValue().equals(tokenSession.getAuthorizationValue());
        if (!sameConnection) {
            Messages.showInfoMessage(toolboxProject.getProject(),
                    "Vault Toolbox is no longer signed in to " + vaultDns + " with that API access token."
                            + " Sign in with the token again to renew it, or choose Renew API Token from the Vault Toolbox tool window's options menu (⋮).",
                    "Renew API Access Token");
            return;
        }
        startRenewal(toolboxProject);
    }

    /**
     * Renews the token behind the current connection, or generates a first token when the user signed in with a
     * password or session ID. Warns first when the user already has as many tokens as Vault allows, then asks
     * for the new token's name and expiration date, generates it, and reports the result.
     * Must be called on the event dispatch thread.
     *
     * @param toolboxProject the project whose connection is used to generate the token
     */
    public static void startRenewal(ToolboxProject toolboxProject) {
        startRenewal(toolboxProject, true);
    }

    /**
     * Renews the token behind the current connection, or generates a first token, optionally checking Vault's
     * per-user token limit first. Must be called on the event dispatch thread.
     *
     * @param toolboxProject  the project whose connection is used to generate the token
     * @param checkTokenLimit whether to count the user's tokens and warn when the limit is reached; callers that
     *                        already show the count, such as {@link MyApiAccessTokensDialog}, pass {@code false}
     */
    public static void startRenewal(ToolboxProject toolboxProject, boolean checkTokenLimit) {
        Project project = toolboxProject.getProject();
        VaultClient client = toolboxProject.getVaultClient();
        String vaultDns = toolboxProject.getVaultDNS();
        if (client == null || vaultDns == null) {
            Messages.showInfoMessage(project, "Sign in to a Vault first, then try again.", "API Access Token");
            return;
        }
        if (checkTokenLimit && !confirmRoomForAnotherToken(toolboxProject)) {
            return;
        }
        ApiAccessTokenSession currentToken = toolboxProject.getApiAccessTokenSession();
        RenewApiAccessTokenDialog dialog = new RenewApiAccessTokenDialog(project, vaultDns, currentToken);
        if (!dialog.showAndGet()) {
            return;
        }
        boolean renewing = currentToken != null;
        runGeneration(toolboxProject, client, vaultDns, currentToken, renewing, dialog.getTokenName(),
                dialog.getExpirationDate(), renewing ? "Renew API Access Token" : "Generate API Access Token");
    }

    /**
     * Recovers from an API access token that Vault no longer accepts: asks for the user's password once, signs in
     * with it, generates a new token, switches the connection to it, and stores it in the saved credential that
     * held the old token. The password is not saved. Must be called on the event dispatch thread.
     *
     * @param toolboxProject the project to sign in
     * @param vaultDns       the Vault the old token belonged to
     * @param rejectedToken  the token Vault rejected, used to find the saved credential to update and to suggest a
     *                       name; {@code null} when unknown
     */
    public static void recoverWithPassword(ToolboxProject toolboxProject, String vaultDns, ApiAccessTokenSession rejectedToken) {
        Project project = toolboxProject.getProject();
        if (vaultDns == null || vaultDns.isBlank()) {
            Messages.showInfoMessage(project, "Enter the Vault DNS first, then try again.", "Create a New API Access Token");
            return;
        }
        String trimmedDns = vaultDns.trim();
        String username = suggestUsername(trimmedDns);
        String tokenName = null;
        String expirationText = null;
        String signInError = null;
        while (true) {
            RenewApiAccessTokenDialog dialog = RenewApiAccessTokenDialog.forPasswordRecovery(project, trimmedDns,
                    rejectedToken, username, tokenName, expirationText, signInError);
            if (!dialog.showAndGet()) {
                return;
            }
            String password = dialog.getPassword();
            ToolboxProject.ConnectionResult[] signIn = new ToolboxProject.ConnectionResult[1];
            ProgressManager.getInstance().runProcessWithProgressSynchronously(
                    () -> signIn[0] = toolboxProject.connectWithBasic(trimmedDns, dialog.getUsername(), password, false),
                    "Signing in to " + trimmedDns, false, project);
            if (signIn[0] != null && signIn[0].isConnected()) {
                runGeneration(toolboxProject, toolboxProject.getVaultClient(), trimmedDns, rejectedToken, true,
                        dialog.getTokenName(), dialog.getExpirationDate(), "Create a New API Access Token");
                return;
            }
            username = dialog.getUsername();
            tokenName = dialog.getTokenName();
            expirationText = dialog.getExpirationText();
            signInError = signIn[0] != null && signIn[0].getErrorMessage() != null
                    ? signIn[0].getErrorMessage() : "Sign-in failed.";
        }
    }

    /**
     * Suggests the username to sign in with: the username of a saved password credential for the Vault, or the
     * default username from the settings.
     *
     * @param vaultDns the Vault DNS
     * @return the username, or an empty string when none is known
     */
    private static String suggestUsername(String vaultDns) {
        AppSettings.AppState appState = AppSettings.getInstance().getState();
        if (appState == null) {
            return "";
        }
        for (SavedCredential savedCredential : appState.savedCredentials) {
            if (vaultDns.equalsIgnoreCase(savedCredential.vaultDNS)
                    && savedCredential.authenticationType == Vault.AuthenticationType.BASIC
                    && savedCredential.username != null && !savedCredential.username.isBlank()) {
                return savedCredential.username;
            }
        }
        return appState.username != null ? appState.username : "";
    }

    /**
     * Checks how many tokens the user already has and, when Vault's limit is reached, asks whether to manage them,
     * continue anyway, or cancel. When the count cannot be read, generation goes ahead and Vault decides.
     *
     * @param toolboxProject the project whose connection is used
     * @return {@code true} to go on with generating a token
     */
    private static boolean confirmRoomForAnotherToken(ToolboxProject toolboxProject) {
        UserApiAccessTokens.ListResult[] listing = new UserApiAccessTokens.ListResult[1];
        ProgressManager.getInstance().runProcessWithProgressSynchronously(
                () -> listing[0] = UserApiAccessTokens.list(toolboxProject),
                "Checking your API access tokens", true, toolboxProject.getProject());
        if (listing[0] == null || !listing[0].isSuccessful()
                || listing[0].getTokens().size() < UserApiAccessTokens.TOKEN_LIMIT) {
            return true;
        }
        int choice = Messages.showDialog(toolboxProject.getProject(),
                "You have " + listing[0].getTokens().size() + " API access tokens on " + toolboxProject.getVaultDNS()
                        + ", and Vault allows " + UserApiAccessTokens.TOKEN_LIMIT + " per user."
                        + " Delete expired or unused tokens first, or Vault may refuse to create a new one.",
                "API Access Token Limit",
                new String[]{"Manage Tokens", "Continue Anyway", Messages.getCancelButton()}, 0, Messages.getWarningIcon());
        if (choice == 0) {
            new MyApiAccessTokensDialog(toolboxProject).show();
            return false;
        }
        return choice == 1;
    }

    /**
     * Generates a token under a modal progress indicator and reports the outcome.
     *
     * @param toolboxProject      the project whose connection is used
     * @param client              the signed-in client used to generate the token
     * @param vaultDns            the Vault to generate the token on
     * @param replacedToken       the token being replaced, or {@code null} when there is none or it is unknown
     * @param switchToNewToken    whether to sign in with the new token afterwards
     * @param tokenName           the new token's name
     * @param requestedExpiration the requested last valid day, or {@code null} for no expiration
     * @param title               the title for error messages
     */
    private static void runGeneration(ToolboxProject toolboxProject, VaultClient client, String vaultDns,
                                      ApiAccessTokenSession replacedToken, boolean switchToNewToken, String tokenName,
                                      LocalDate requestedExpiration, String title) {
        GenerationOutcome outcome = new GenerationOutcome();
        ProgressManager.getInstance().runProcessWithProgressSynchronously(
                () -> generateAndApply(toolboxProject, client, vaultDns, replacedToken, switchToNewToken, tokenName,
                        requestedExpiration, outcome),
                "Generating API access token", false, toolboxProject.getProject());
        if (outcome.errorMessage != null) {
            Messages.showErrorDialog(toolboxProject.getProject(), "Vault did not create the token:\n" + outcome.errorMessage, title);
            return;
        }
        finishOnEventThread(toolboxProject, vaultDns, replacedToken, switchToNewToken, tokenName, outcome);
    }

    /**
     * Generates the token, reads back the expiration date Vault set, and, when switching to it, stores it in the
     * saved credential that held the replaced token, signs in with it, and looks for the replaced token so the
     * user can be offered to delete it. Runs on a background thread.
     *
     * @param toolboxProject      the project whose connection is used
     * @param client              the signed-in client used to generate the token
     * @param vaultDns            the Vault to generate the token on
     * @param replacedToken       the token being replaced, or {@code null} when there is none or it is unknown
     * @param switchToNewToken    whether to sign in with the new token afterwards
     * @param tokenName           the new token's name
     * @param requestedExpiration the requested last valid day, or {@code null} for no expiration
     * @param outcome             receives the new token, the saved credential that was updated, and any errors
     */
    private static void generateAndApply(ToolboxProject toolboxProject, VaultClient client, String vaultDns,
                                         ApiAccessTokenSession replacedToken, boolean switchToNewToken, String tokenName,
                                         LocalDate requestedExpiration, GenerationOutcome outcome) {
        try {
            ApiAccessTokenRequest request = client.newRequest(ApiAccessTokenRequest.class);
            GeneratedApiAccessTokenResponse response = request.generateMyToken(vaultDns, tokenName, requestedExpiration);
            if (response == null) {
                outcome.errorMessage = "No response was received. Check your network or VPN connection.";
                return;
            }
            GeneratedApiAccessTokenResponse.GeneratedToken generated = response.getData();
            if (!response.isSuccessful() || generated == null || !ApiAccessTokens.isApiAccessToken(generated.getToken())) {
                outcome.errorMessage = describeFailure(response);
                return;
            }
            outcome.authorizationValue = ApiAccessTokens.toAuthorizationValue(generated.getToken());
            outcome.newTokenId = generated.getId();
            outcome.expirationDate = readActualExpiration(request, vaultDns, generated.getId(), requestedExpiration);

            if (!switchToNewToken) {
                return;
            }
            if (replacedToken != null) {
                outcome.savedCredential = findSavedCredentialHolding(vaultDns, replacedToken.getAuthorizationValue());
                if (outcome.savedCredential != null) {
                    VaultCredentialManager.setApiTokenById(outcome.savedCredential.id, outcome.authorizationValue);
                }
            }
            ToolboxProject.ConnectionResult result = toolboxProject.connectWithApiToken(
                    vaultDns, outcome.authorizationValue, tokenName, outcome.expirationDate, true);
            if (!result.isConnected()) {
                outcome.signInError = result.getErrorMessage();
                return;
            }
            ApiAccessTokenSession newSession = toolboxProject.getApiAccessTokenSession();
            if (newSession != null && outcome.expirationDate != null) {
                toolboxProject.updateApiAccessTokenSession(newSession.withExpiration(
                        tokenName, outcome.expirationDate, ApiAccessTokenSession.ExpirationSource.GENERATED));
            }
            if (replacedToken != null) {
                UserApiAccessTokens.ListResult listing = UserApiAccessTokens.list(toolboxProject);
                if (listing.isSuccessful()) {
                    outcome.replacedTokenRecord = ApiAccessTokenRecord.findUniqueActiveToken(listing.getTokens(),
                            outcome.newTokenId, replacedToken.getTokenName(), replacedToken.getExpirationDate()).orElse(null);
                }
            }
        } catch (Exception unexpected) {
            logger.error("Generating an API access token failed", unexpected);
            outcome.errorMessage = unexpected.getMessage() != null ? unexpected.getMessage() : unexpected.toString();
        }
    }

    /**
     * Reads the expiration date Vault actually set on a new token, which can be earlier than requested when the
     * user's security policy has a shorter limit. Falls back to the requested date when it cannot be read.
     *
     * @param request             the request bound to the signed-in client
     * @param vaultDns            the Vault the token was generated on
     * @param tokenId             the new token's record ID
     * @param requestedExpiration the date that was requested, or {@code null}
     * @return the expiration date, or {@code null} when the token never expires or nothing is known
     */
    private static LocalDate readActualExpiration(ApiAccessTokenRequest request, String vaultDns, String tokenId,
                                                  LocalDate requestedExpiration) {
        try {
            QueryResponse tokenRecord = request.findTokenById(vaultDns, tokenId);
            if (ApiAccessTokenRequest.hasQueryResults(tokenRecord) && tokenRecord.getData() != null
                    && tokenRecord.getData().size() == 1) {
                Object expiry = tokenRecord.getData().get(0).get("expiry_date__sys");
                if (expiry == null) {
                    return null;
                }
                return ApiAccessTokens.parseVaultDate(expiry.toString(), ZoneId.systemDefault()).orElse(requestedExpiration);
            }
        } catch (Exception lookupFailure) {
            logger.debug("Could not read the new API access token's expiration date", lookupFailure);
        }
        return requestedExpiration;
    }

    /**
     * Finds the saved credential for a Vault that holds a given token.
     *
     * @param vaultDns           the Vault DNS
     * @param authorizationValue the token as an {@code Authorization} header value
     * @return the saved credential, or {@code null} when the token is not saved
     */
    private static SavedCredential findSavedCredentialHolding(String vaultDns, String authorizationValue) {
        AppSettings.AppState appState = AppSettings.getInstance().getState();
        if (appState == null || authorizationValue == null) {
            return null;
        }
        for (SavedCredential savedCredential : appState.savedCredentials) {
            if (!vaultDns.equalsIgnoreCase(savedCredential.vaultDNS)) {
                continue;
            }
            String storedSecret = VaultCredentialManager.getSecretById(savedCredential.id, savedCredential.authenticationType);
            boolean holdsToken = savedCredential.authenticationType == Vault.AuthenticationType.API_TOKEN
                    || savedCredential.authenticationType == Vault.AuthenticationType.SESSION_ID;
            if (holdsToken && ApiAccessTokens.isApiAccessToken(storedSecret)
                    && authorizationValue.equals(ApiAccessTokens.toAuthorizationValue(storedSecret))) {
                return savedCredential;
            }
        }
        return null;
    }

    /**
     * Records the new token's details in the saved credential, shows the new value, offers to delete the replaced
     * token when it could be identified, and offers to save the new token when no saved credential held the old one.
     *
     * @param toolboxProject   the project whose connection was used
     * @param vaultDns         the Vault the token was generated on
     * @param replacedToken    the token that was replaced, or {@code null} when there was none or it is unknown
     * @param switchToNewToken whether the connection was switched to the new token
     * @param tokenName        the new token's name
     * @param outcome          what the background work produced
     */
    private static void finishOnEventThread(ToolboxProject toolboxProject, String vaultDns, ApiAccessTokenSession replacedToken,
                                            boolean switchToNewToken, String tokenName, GenerationOutcome outcome) {
        List<String> outcomeLines = new ArrayList<>();
        if (switchToNewToken) {
            if (outcome.signInError == null) {
                outcomeLines.add("Signed in to " + escapeHtml(vaultDns) + " with the new token.");
            } else {
                outcomeLines.add("The token was created, but signing in with it failed: " + escapeHtml(outcome.signInError));
            }
        }
        if (outcome.savedCredential != null) {
            outcome.savedCredential.authenticationType = Vault.AuthenticationType.API_TOKEN;
            outcome.savedCredential.apiTokenName = tokenName;
            outcome.savedCredential.apiTokenExpirationDate = outcome.expirationDate != null ? outcome.expirationDate.toString() : "";
            ApplicationManager.getApplication().saveSettings();
            String label = outcome.savedCredential.label != null && !outcome.savedCredential.label.isEmpty()
                    ? outcome.savedCredential.label : outcome.savedCredential.vaultDNS;
            outcomeLines.add("Saved credential \"" + escapeHtml(label) + "\" updated.");
        } else {
            outcomeLines.add("Next, you can save the token as a credential.");
        }
        if (replacedToken != null && outcome.replacedTokenRecord == null && outcome.signInError == null) {
            outcomeLines.add("To delete the previous token, use Manage API Tokens in the tool window menu (⋮).");
        }

        String expirationText = outcome.expirationDate != null
                ? outcome.expirationDate + " (" + ApiAccessTokens.describeRemainingTime(outcome.expirationDate, LocalDate.now()) + ")"
                : "No expiration";
        new NewApiAccessTokenDialog(toolboxProject.getProject(), ApiAccessTokens.stripBearer(outcome.authorizationValue),
                expirationText, outcomeLines).show();

        if (outcome.replacedTokenRecord != null) {
            offerToDeleteReplacedToken(toolboxProject, vaultDns, outcome.replacedTokenRecord);
        }
        if (outcome.savedCredential == null) {
            toolboxProject.promptToSaveCredential(new LoginPanel.PendingCredentialSave(vaultDns,
                    Vault.AuthenticationType.API_TOKEN, "", "", "", outcome.authorizationValue, tokenName,
                    outcome.expirationDate, null, null));
        }
    }

    /**
     * Asks whether to delete the token a renewal replaced and deletes it under a modal progress indicator when the
     * user agrees, so a token list reloaded afterwards no longer shows it.
     *
     * @param toolboxProject the project whose connection is used
     * @param vaultDns       the Vault the token belongs to
     * @param replacedToken  the replaced token
     */
    private static void offerToDeleteReplacedToken(ToolboxProject toolboxProject, String vaultDns, ApiAccessTokenRecord replacedToken) {
        String expiresText = replacedToken.getExpirationDate() != null
                ? "expires on " + replacedToken.getExpirationDate() : "never expires";
        int choice = Messages.showOkCancelDialog(toolboxProject.getProject(),
                "Delete the previous token \"" + replacedToken.getName() + "\" (" + expiresText + ") on " + vaultDns + " now?\n\n"
                        + "Vault Toolbox no longer uses it. Anything else still using it, such as scripts or CI jobs,"
                        + " stops working immediately.",
                "Delete Previous API Access Token", "Delete", "Keep It", Messages.getQuestionIcon());
        if (choice != Messages.OK) {
            return;
        }
        String[] failure = new String[1];
        ProgressManager.getInstance().runProcessWithProgressSynchronously(
                () -> failure[0] = UserApiAccessTokens.delete(toolboxProject, List.of(replacedToken.getId())),
                "Deleting the previous API access token", false, toolboxProject.getProject());
        if (failure[0] != null) {
            Messages.showErrorDialog(toolboxProject.getProject(),
                    "The previous token was not deleted:\n" + failure[0], "Delete Previous API Access Token");
            return;
        }
        NotificationGroupManager.getInstance().getNotificationGroup(NOTIFICATION_GROUP_ID)
                .createNotification("Previous API access token deleted",
                        "\"" + escapeHtml(replacedToken.getName()) + "\" on " + escapeHtml(vaultDns) + " no longer works.",
                        NotificationType.INFORMATION)
                .notify(toolboxProject.getProject());
    }

    /**
     * Lets the user enter or correct the expiration date of the token behind the current connection. The date is
     * kept for the connection and stored with the saved credential that holds the token, and a renewal is offered
     * right away when the new date is within {@link ApiAccessTokens#RENEWAL_WINDOW_DAYS} days.
     * Must be called on the event dispatch thread.
     *
     * @param toolboxProject the project whose connection uses the token
     * @param onChanged      runs on the event dispatch thread after the date was changed
     */
    public static void changeExpirationDate(ToolboxProject toolboxProject, Runnable onChanged) {
        ApiAccessTokenSession tokenSession = toolboxProject.getApiAccessTokenSession();
        String vaultDns = toolboxProject.getVaultDNS();
        if (tokenSession == null || vaultDns == null) {
            return;
        }
        ChangeExpirationDateDialog dialog = new ChangeExpirationDateDialog(toolboxProject.getProject(),
                tokenSession.getExpirationDate());
        if (!dialog.showAndGet()) {
            return;
        }
        LocalDate newExpiration = dialog.getExpirationDate();
        ApiAccessTokenSession updatedSession = tokenSession.withExpiration(null, newExpiration,
                ApiAccessTokenSession.ExpirationSource.ENTERED);
        toolboxProject.updateApiAccessTokenSession(updatedSession);
        onChanged.run();
        promptIfRenewalDue(toolboxProject);

        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            SavedCredential savedCredential = findSavedCredentialHolding(vaultDns, tokenSession.getAuthorizationValue());
            if (savedCredential == null) {
                return;
            }
            ApplicationManager.getApplication().invokeLater(() -> {
                savedCredential.apiTokenExpirationDate = newExpiration != null ? newExpiration.toString() : "";
                ApplicationManager.getApplication().saveSettings();
            }, ModalityState.any());
        });
    }

    /**
     * Builds a readable message from a failed Vault response.
     *
     * @param response the failed response
     * @return the first error's type and message, or a generic message when Vault sent none
     */
    private static String describeFailure(VaultResponse response) {
        if (response.getErrors() != null && !response.getErrors().isEmpty()) {
            VaultResponse.APIResponseError firstError = response.getErrors().get(0);
            String message = firstError.getMessage() != null ? firstError.getMessage() : "";
            String description = firstError.getType() != null ? firstError.getType() + ": " + message : message;
            if (message.toLowerCase(Locale.ROOT).contains("not enabled")) {
                description += "\n\nAn Admin can turn on API access tokens in Admin > Settings > General Settings > User Object.";
            } else if ("UNEXPECTED_ERROR".equalsIgnoreCase(firstError.getType())) {
                description += "\n\nThis is often temporary. Try again in a moment.";
            }
            return description;
        }
        if (response.getResponseMessage() != null) {
            return response.getResponseMessage();
        }
        return "Vault returned an unexpected response. API access tokens require Vault 26R2 or later"
                + " and the API access permission.";
    }

    /**
     * Escapes text for display inside the HTML of a notification or label.
     *
     * @param text the text to escape
     * @return the escaped text
     */
    private static String escapeHtml(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    /**
     * Collects what the background part of a renewal produced, for the event dispatch thread to report.
     */
    private static final class GenerationOutcome {
        /** The new token as an {@code Authorization} header value. */
        private String authorizationValue;
        /** The expiration date Vault set, or {@code null} when the token never expires. */
        private LocalDate expirationDate;
        /** The saved credential that held the old token and now holds the new one, or {@code null}. */
        private SavedCredential savedCredential;
        /** Why Vault did not create the token, or {@code null} when it did. */
        private String errorMessage;
        /** Why signing in with the new token failed, or {@code null} when it succeeded or was not attempted. */
        private String signInError;
        /** The new token's record ID. */
        private String newTokenId;
        /** The active token that was replaced, when it could be identified with certainty; otherwise {@code null}. */
        private ApiAccessTokenRecord replacedTokenRecord;
    }
}
