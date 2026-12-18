package com.veeva.vault.toolbox.core.api;

import com.veeva.vault.vapil.api.client.VaultClient;
import com.veeva.vault.vapil.api.model.response.AuthenticationResponse;
import com.veeva.vault.vapil.api.request.QueryRequest;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * Tests for {@link VersionedVaultClient}, which sends VAPIL requests to a chosen API version.
 */
public class VersionedVaultClientTest {

    /** The placeholder Vault the clients point at. */
    private static final String VAULT_DNS = "myvault.veevavault.com";

    /**
     * Creates a client in the state VAPIL's builder leaves it after a successful sign-in, without calling Vault.
     *
     * @return the client
     */
    private static VaultClient signedInClient() {
        AuthenticationResponse authenticationResponse = new AuthenticationResponse();
        authenticationResponse.setSessionId("placeholder-session");
        return new VaultClient() {
            {
                setVaultDNS(VAULT_DNS);
                setVaultClientId("vault-toolbox-test");
                setAllowAllCertificates(true);
                setAuthenticationResponse(authenticationResponse);
            }
        };
    }

    /** The wrapper keeps the Vault, client ID, certificate setting, and session of the signed-in client. */
    @Test
    public void copiesTheSignedInSession() {
        VersionedVaultClient client = VersionedVaultClient.wrap(signedInClient(), new VaultApiVersion(25, 3));
        assertEquals(VAULT_DNS, client.getVaultDNS());
        assertEquals("vault-toolbox-test", client.getVaultClientId());
        assertTrue(client.getAllowAllCertificates());
        assertTrue(client.hasSessionId());
        assertEquals("placeholder-session", client.getSessionId());
    }

    /** The wrapper keeps the API access token of a client that signed in with one. */
    @Test
    public void copiesTheApiAccessToken() {
        AuthenticationResponse authenticationResponse = new AuthenticationResponse();
        authenticationResponse.setResponseStatus("SUCCESS");
        VaultClient tokenClient = new VaultClient() {
            {
                setVaultDNS(VAULT_DNS);
                setVaultClientId("vault-toolbox-test");
                setVaultApiAccessToken("veeva-vault-placeholder-token");
                setAuthenticationResponse(authenticationResponse);
            }
        };
        VersionedVaultClient client = VersionedVaultClient.wrap(tokenClient, new VaultApiVersion(26, 2));
        assertTrue(client.hasApiAccessToken());
        assertEquals("veeva-vault-placeholder-token", client.getVaultApiAccessToken());
        assertFalse(client.hasSessionId());
        assertTrue(VaultSignIn.isSignedIn(client));
    }

    /** Versioned URLs use the chosen version, and follow a change at once. */
    @Test
    public void buildsUrlsForTheChosenVersion() {
        VersionedVaultClient client = VersionedVaultClient.wrap(signedInClient(), new VaultApiVersion(25, 3));
        assertEquals("https://" + VAULT_DNS + "/api/v25.3/query", client.getAPIEndpoint("/query"));
        assertEquals("https://" + VAULT_DNS + "/api/v25.3", client.getAPIEndpoint(true));

        client.setApiVersion(new VaultApiVersion(26, 2));
        assertEquals("https://" + VAULT_DNS + "/api/v26.2/metadata/objects", client.getAPIEndpoint("/metadata/objects"));
        assertFalse(client.usesDefaultVersion());
    }

    /** URLs without a version, such as the next_page links Vault returns, keep the version Vault put in them. */
    @Test
    public void followsNextPageLinksAsReturned() {
        VersionedVaultClient client = VersionedVaultClient.wrap(signedInClient(), new VaultApiVersion(25, 3));
        assertEquals("https://" + VAULT_DNS + "/api/v25.3/query/00Q?pagesize=1000",
                client.getPaginationEndpoint("/api/v25.3/query/00Q?pagesize=1000"));
    }

    /** VAPIL request classes created from the wrapper are bound to it, so they use its URLs. */
    @Test
    public void vapilRequestsUseTheWrapper() {
        VersionedVaultClient client = VersionedVaultClient.wrap(signedInClient(), VersionedVaultClient.DEFAULT_VERSION);
        assertNotNull(client.newRequest(QueryRequest.class));
        assertTrue(client.usesDefaultVersion());
        assertEquals(VaultClient.VAULT_API_VERSION, VersionedVaultClient.DEFAULT_VERSION.toString());
    }

    /** Wrapping an already wrapped client changes its version instead of nesting wrappers. */
    @Test
    public void rewrapsInPlace() {
        VersionedVaultClient client = VersionedVaultClient.wrap(signedInClient(), new VaultApiVersion(25, 3));
        assertSame(client, VersionedVaultClient.wrap(client, new VaultApiVersion(26, 2)));
        assertEquals(new VaultApiVersion(26, 2), client.getApiVersion());
    }
}
