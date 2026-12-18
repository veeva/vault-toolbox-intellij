package com.veeva.vault.toolbox.core.api;

import com.veeva.vault.vapil.api.client.VaultClient;
import com.veeva.vault.vapil.api.model.response.ApiVersionResponse;

import java.util.Objects;

/**
 * A VAPIL {@link VaultClient} that sends requests to a chosen Vault API version instead of the one VAPIL was built
 * for, so users can pick the API version as they can in the Vault Toolbox Chrome extension.
 *
 * <p>VAPIL fixes the version in {@link VaultClient#VAULT_API_VERSION}, a compile-time constant that
 * {@link VaultClient#getAPIEndpoint(String, boolean)} builds into every URL, and offers no setting to change it.
 * This subclass copies the session or API access token of a client that VAPIL's builder signed in, and overrides that one method. Every
 * VAPIL request class, and every plugin request that extends {@code VaultRequest}, asks the client for its URL, so
 * all of them follow the chosen version while still using VAPIL's session, client ID, retries, and connector.
 * Sign-in itself runs in VAPIL's builder at VAPIL's version, before the session is copied. Requests that name a
 * version in their own URL on purpose, such as the API access token calls, are not affected.
 *
 * <p>The version can be changed at any time, and requests sent afterwards use the new one.
 */
public class VersionedVaultClient extends VaultClient {

    /** The version VAPIL uses when nothing else is chosen. */
    public static final VaultApiVersion DEFAULT_VERSION = VaultApiVersion.parse(VAULT_API_VERSION)
            .orElseThrow(() -> new IllegalStateException("Unexpected VAPIL API version " + VAULT_API_VERSION));

    /** The version written into request URLs. Read by request threads, so changes are published right away. */
    private volatile VaultApiVersion apiVersion;

    /**
     * Copies the Vault, credentials, settings, and session or API access token of a signed-in client.
     *
     * @param signedInClient the client VAPIL's builder created
     * @param apiVersion     the version to send requests to
     */
    private VersionedVaultClient(VaultClient signedInClient, VaultApiVersion apiVersion) {
        setVaultDNS(signedInClient.getVaultDNS());
        setUsername(signedInClient.getUsername());
        setPassword(signedInClient.getPassword());
        setVaultClientId(signedInClient.getVaultClientId());
        setAllowAllCertificates(signedInClient.getAllowAllCertificates());
        setLogApiErrors(Boolean.TRUE.equals(signedInClient.isLogApiErrorsEnabled()));
        setAuthenticationResponse(signedInClient.getAuthenticationResponse());
        if (signedInClient.hasApiAccessToken()) {
            setVaultApiAccessToken(signedInClient.getVaultApiAccessToken());
        }
        this.apiVersion = Objects.requireNonNull(apiVersion, "apiVersion");
    }

    /**
     * Wraps a signed-in client so its requests go to the given version. A client that is already wrapped is
     * returned as it is, with its version changed.
     *
     * @param signedInClient the client VAPIL's builder created
     * @param apiVersion     the version to send requests to
     * @return the wrapping client
     */
    public static VersionedVaultClient wrap(VaultClient signedInClient, VaultApiVersion apiVersion) {
        Objects.requireNonNull(signedInClient, "signedInClient");
        if (signedInClient instanceof VersionedVaultClient versionedClient) {
            versionedClient.setApiVersion(apiVersion);
            return versionedClient;
        }
        return new VersionedVaultClient(signedInClient, apiVersion);
    }

    /**
     * Gets the version requests are sent to.
     *
     * @return the version
     */
    public VaultApiVersion getApiVersion() {
        return apiVersion;
    }

    /**
     * Changes the version that requests sent from now on use.
     *
     * @param apiVersion the version
     */
    public void setApiVersion(VaultApiVersion apiVersion) {
        this.apiVersion = Objects.requireNonNull(apiVersion, "apiVersion");
    }

    /**
     * Tells whether requests go to VAPIL's own version.
     *
     * @return {@code true} when the chosen version is {@link #DEFAULT_VERSION}
     */
    public boolean usesDefaultVersion() {
        return DEFAULT_VERSION.equals(apiVersion);
    }

    /**
     * Builds the URL of an endpoint. With the version included, the chosen version replaces VAPIL's; without it,
     * VAPIL's own URL is used, which is how VAPIL follows the {@code next_page} links Vault returns.
     *
     * @param endpoint       the endpoint path, such as {@code /query}
     * @param includeVersion whether the URL has a version segment after {@code /api}
     * @return the full URL, such as {@code https://myvault.veevavault.com/api/v26.3/query}
     */
    @Override
    public String getAPIEndpoint(String endpoint, boolean includeVersion) {
        if (!includeVersion) {
            return super.getAPIEndpoint(endpoint, false);
        }
        return getVaultUrl() + "/api/" + apiVersion + endpoint;
    }

    /**
     * Checks that Vault still accepts the session or API access token with Retrieve API Versions. VAPIL's own check
     * compares the answer with a URL for VAPIL's version and clears the session when they differ, which would sign
     * the user out whenever another version is chosen. This check only reads, and never changes the session.
     *
     * @return {@code true} when there is a session or token and Vault answered successfully
     */
    @Override
    public boolean validateSession() {
        if (!hasSessionId() && !hasApiAccessToken()) {
            return false;
        }
        ApiVersionResponse response = ApiVersionsRequest.fetch(this);
        return response != null && response.isSuccessful();
    }
}
