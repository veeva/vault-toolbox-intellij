package com.veeva.vault.toolbox.core.api;

import com.veeva.vault.vapil.api.client.VaultClient;
import com.veeva.vault.vapil.api.model.response.AuthenticationResponse;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Tests for {@link VaultSignIn}, which picks the VAPIL authentication type for a pasted session ID or API access token.
 */
public class VaultSignInTest {

    /** The placeholder Vault the clients point at. */
    private static final String VAULT_DNS = "myvault.veevavault.com";

    /** A made-up API access token value. */
    private static final String PLACEHOLDER_TOKEN = "veeva-vault-placeholder-token";

    /**
     * Creates a client holding an API access token, with a sign-in response in the given state.
     *
     * @param responseStatus the status of the sign-in response, or {@code null} when Vault was not asked
     * @return the client
     */
    private static VaultClient tokenClient(String responseStatus) {
        AuthenticationResponse authenticationResponse = new AuthenticationResponse();
        authenticationResponse.setResponseStatus(responseStatus);
        return new VaultClient() {
            {
                setVaultDNS(VAULT_DNS);
                setVaultClientId("vault-toolbox-test");
                setVaultApiAccessToken(PLACEHOLDER_TOKEN);
                setAuthenticationResponse(authenticationResponse);
            }
        };
    }

    /** A pasted token, with the Bearer keyword, becomes a VAPIL API access token client holding the bare token. */
    @Test
    public void tokenUsesVapilApiAccessTokenAuthentication() {
        VaultClient client = VaultSignIn.builderFor("Bearer " + PLACEHOLDER_TOKEN)
                .withVaultDNS(VAULT_DNS)
                .withVaultClientId("vault-toolbox-test")
                .build();
        assertTrue(client.hasApiAccessToken());
        assertEquals(PLACEHOLDER_TOKEN, client.getVaultApiAccessToken());
        assertFalse(client.hasSessionId());
    }

    /** A token client counts as signed in only after Vault accepted the token. */
    @Test
    public void tokenClientNeedsVaultToAcceptTheToken() {
        assertFalse(VaultSignIn.isSignedIn(tokenClient(null)));
        assertFalse(VaultSignIn.isSignedIn(tokenClient("FAILURE")));
        assertTrue(VaultSignIn.isSignedIn(tokenClient("SUCCESS")));
    }

    /** A missing client, or one without a session or token, is not signed in. */
    @Test
    public void clientWithoutCredentialsIsNotSignedIn() {
        assertFalse(VaultSignIn.isSignedIn(null));
        assertFalse(VaultSignIn.isSignedIn(new VaultClient() {
        }));
    }
}
