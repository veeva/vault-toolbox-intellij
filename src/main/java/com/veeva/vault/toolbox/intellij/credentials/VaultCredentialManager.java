package com.veeva.vault.toolbox.intellij.credentials;

import com.intellij.credentialStore.CredentialAttributes;
import com.intellij.credentialStore.CredentialAttributesKt;
import com.intellij.credentialStore.Credentials;
import com.intellij.ide.passwordSafe.PasswordSafe;
import com.veeva.vault.toolbox.intellij.settings.Vault;

/**
 * Manager for handling Vault credentials using IntelliJ's PasswordSafe.
 * This class provides methods to securely store and retrieve usernames, passwords, session IDs, and API access tokens.
 */
public class VaultCredentialManager {

    /**
     * Creates IntelliJ CredentialAttributes for a given key.
     *
     * @param key the key identifying the credential
     * @return the CredentialAttributes
     */
    private static CredentialAttributes createCredentialAttributes(String key) {
        return new CredentialAttributes(
                CredentialAttributesKt.generateServiceName("VaultToolbox", key)
        );
    }

    /**
     * Retrieves username and password credentials for a saved credential by its ID.
     *
     * @param credentialId the unique ID of the saved credential
     * @return a BasicAuth object, or null if not found
     */
    public static BasicAuth getUsernamePasswordById(String credentialId) {
        CredentialAttributes attributes = createCredentialAttributes(getBasicAuthKeyById(credentialId));
        Credentials credentials = PasswordSafe.getInstance().get(attributes);
        if (credentials != null) {
            return new BasicAuth(credentials.getUserName(), credentials.getPasswordAsString());
        }
        return null;
    }

    /**
     * Stores username and password credentials for a saved credential by its ID.
     *
     * @param credentialId the unique ID of the saved credential
     * @param username     the Vault username
     * @param password     the Vault password
     */
    public static void setUsernamePasswordById(String credentialId, String username, String password) {
        CredentialAttributes attributes = createCredentialAttributes(getBasicAuthKeyById(credentialId));
        PasswordSafe.getInstance().set(attributes, new Credentials(username, password));
    }

    /**
     * Retrieves a stored session ID for a saved credential by its ID.
     *
     * @param credentialId the unique ID of the saved credential
     * @return the session ID, or null if not found
     */
    public static String getSessionIdById(String credentialId) {
        return PasswordSafe.getInstance().getPassword(
                createCredentialAttributes(getSessionKeyById(credentialId)));
    }

    /**
     * Stores a session ID for a saved credential by its ID.
     *
     * @param credentialId the unique ID of the saved credential
     * @param sessionId    the session ID to store
     */
    public static void setSessionIdById(String credentialId, String sessionId) {
        PasswordSafe.getInstance().setPassword(
                createCredentialAttributes(getSessionKeyById(credentialId)), sessionId);
    }

    /**
     * Retrieves a stored API access token for a saved credential by its ID.
     *
     * @param credentialId the unique ID of the saved credential
     * @return the token as an {@code Authorization} header value, such as {@code Bearer veeva-vault-...}, or null if not found
     */
    public static String getApiTokenById(String credentialId) {
        return PasswordSafe.getInstance().getPassword(
                createCredentialAttributes(getApiTokenKeyById(credentialId)));
    }

    /**
     * Stores an API access token for a saved credential by its ID.
     *
     * @param credentialId the unique ID of the saved credential
     * @param apiToken     the token as an {@code Authorization} header value, such as {@code Bearer veeva-vault-...}
     */
    public static void setApiTokenById(String credentialId, String apiToken) {
        PasswordSafe.getInstance().setPassword(
                createCredentialAttributes(getApiTokenKeyById(credentialId)), apiToken);
    }

    /**
     * Stores the secret for a saved credential in the PasswordSafe slot that matches its authentication type.
     * Blank secrets are ignored so an unchanged, empty form field never erases a stored secret.
     *
     * @param credentialId       the unique ID of the saved credential
     * @param authenticationType the credential's authentication type, which selects the slot
     * @param username           the Vault username, used only for basic authentication
     * @param secret             the password, session ID, or API access token
     */
    public static void storeSecretById(String credentialId, Vault.AuthenticationType authenticationType,
                                       String username, String secret) {
        if (secret == null || secret.isEmpty()) {
            return;
        }
        if (authenticationType == Vault.AuthenticationType.API_TOKEN) {
            setApiTokenById(credentialId, secret);
        } else if (authenticationType == Vault.AuthenticationType.SESSION_ID) {
            setSessionIdById(credentialId, secret);
        } else {
            setUsernamePasswordById(credentialId, username, secret);
        }
    }

    /**
     * Reads the secret stored for a saved credential from the PasswordSafe slot that matches its authentication type.
     *
     * @param credentialId       the unique ID of the saved credential
     * @param authenticationType the credential's authentication type, which selects the slot
     * @return the password, session ID, or API access token, or null if none is stored
     */
    public static String getSecretById(String credentialId, Vault.AuthenticationType authenticationType) {
        if (authenticationType == Vault.AuthenticationType.API_TOKEN) {
            return getApiTokenById(credentialId);
        }
        if (authenticationType == Vault.AuthenticationType.SESSION_ID) {
            return getSessionIdById(credentialId);
        }
        BasicAuth basicAuth = getUsernamePasswordById(credentialId);
        return basicAuth != null ? basicAuth.getPassword() : null;
    }

    /**
     * Removes all PasswordSafe entries associated with a saved credential ID.
     *
     * @param credentialId the unique ID of the saved credential
     */
    public static void deleteCredentialById(String credentialId) {
        PasswordSafe.getInstance().set(createCredentialAttributes(getBasicAuthKeyById(credentialId)), null);
        PasswordSafe.getInstance().set(createCredentialAttributes(getSessionKeyById(credentialId)), null);
        PasswordSafe.getInstance().set(createCredentialAttributes(getApiTokenKeyById(credentialId)), null);
    }

    /**
     * Generates the key used for basic authentication credentials by ID.
     *
     * @param credentialId the unique ID of the saved credential
     * @return the formatted key
     */
    private static String getBasicAuthKeyById(String credentialId) {
        return "cred." + credentialId + ".BasicAuth";
    }

    /**
     * Generates the key used for session ID storage by ID.
     *
     * @param credentialId the unique ID of the saved credential
     * @return the formatted key
     */
    private static String getSessionKeyById(String credentialId) {
        return "cred." + credentialId + ".SessionId";
    }

    /**
     * Generates the key used for API access token storage by ID.
     *
     * @param credentialId the unique ID of the saved credential
     * @return the formatted key
     */
    private static String getApiTokenKeyById(String credentialId) {
        return "cred." + credentialId + ".ApiToken";
    }
}
