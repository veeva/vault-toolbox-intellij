package com.veeva.vault.toolbox.core.api;

import com.veeva.vault.toolbox.core.auth.ApiAccessTokens;
import com.veeva.vault.vapil.api.client.VaultClient;
import com.veeva.vault.vapil.api.model.response.AuthenticationResponse;

/**
 * Signs in to Vault with a value the user pasted, which is either a session ID or an API access token, using the
 * matching VAPIL authentication type.
 *
 * <p>VAPIL's builder checks a session ID with Vault while it builds the client, but it accepts an API access token
 * without calling Vault. {@link #build(VaultClient.Builder)} closes that gap by running VAPIL's own session check
 * for token clients, which also fills in the sign-in response with the user ID and any error Vault returned.
 */
public final class VaultSignIn {

    /**
     * Prevents instantiation of this utility class.
     */
    private VaultSignIn() {
    }

    /**
     * Starts a VAPIL client builder for a pasted value. An API access token, with or without the {@code Bearer}
     * keyword, uses VAPIL's API access token authentication, which adds the keyword itself. Anything else is
     * treated as a session ID.
     *
     * @param authorizationValue the session ID or API access token
     * @return a builder with the authentication type and secret set, ready for the Vault DNS and client ID
     */
    public static VaultClient.Builder builderFor(String authorizationValue) {
        if (ApiAccessTokens.isApiAccessToken(authorizationValue)) {
            return VaultClient.newClientBuilder(VaultClient.AuthenticationType.API_ACCESS_TOKEN)
                    .withVaultApiAccessToken(ApiAccessTokens.stripBearer(authorizationValue));
        }
        return VaultClient.newClientBuilder(VaultClient.AuthenticationType.SESSION_ID)
                .withVaultSessionId(authorizationValue);
    }

    /**
     * Builds a client and, when it holds an API access token, checks the token with Vault. Calls Vault, so run it
     * off the event dispatch thread.
     *
     * @param builder the builder from {@link #builderFor(String)} or another VAPIL builder
     * @return the client; use {@link #isSignedIn(VaultClient)} to tell whether Vault accepted it
     */
    public static VaultClient build(VaultClient.Builder builder) {
        VaultClient client = builder.build();
        if (client != null && client.hasApiAccessToken() && !client.hasSessionId()) {
            client.validateSession();
        }
        return client;
    }

    /**
     * Tells whether a client is signed in: it has a session ID, or an API access token that Vault accepted.
     *
     * @param client the client, which may be {@code null}
     * @return {@code true} when requests from the client carry credentials Vault accepted at sign-in
     */
    public static boolean isSignedIn(VaultClient client) {
        if (client == null) {
            return false;
        }
        if (client.hasSessionId()) {
            return true;
        }
        AuthenticationResponse authenticationResponse = client.getAuthenticationResponse();
        return client.hasApiAccessToken() && authenticationResponse != null && authenticationResponse.isSuccessful();
    }
}
