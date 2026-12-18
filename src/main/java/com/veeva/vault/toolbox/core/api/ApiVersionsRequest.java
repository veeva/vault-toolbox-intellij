package com.veeva.vault.toolbox.core.api;

import com.veeva.vault.vapil.api.client.VaultClient;
import com.veeva.vault.vapil.api.model.response.ApiVersionResponse;
import com.veeva.vault.vapil.api.model.response.VaultResponse;
import com.veeva.vault.vapil.api.request.VaultRequest;
import com.veeva.vault.vapil.connector.HttpRequestConnector;
import com.veeva.vault.vapil.connector.HttpRequestConnector.HttpMethod;

import java.util.List;

/**
 * Retrieve API Versions ({@code GET https://<dns>/api}): the Vault API versions a Vault supports, read into VAPIL's
 * {@link ApiVersionResponse}. Used by the API version picker, the Vault Release shown in Vault Info, and the
 * pre-26R3 deploy guard.
 *
 * <p>VAPIL's {@code AuthenticationRequest.retrieveApiVersions()} calls {@code /api/{version}}, the client's own
 * version, rather than the documented {@code GET /api/} endpoint. That makes the answer depend on the version being
 * used, which is the very thing the picker changes. This class extends {@link VaultRequest} to call {@code /api}
 * while still using VAPIL's authenticated session, connector, and response model.
 */
public class ApiVersionsRequest extends VaultRequest<ApiVersionsRequest> {

    /**
     * Retrieves the API versions of the client's Vault.
     *
     * @param vaultClient an authenticated client
     * @return the response, or {@code null} when there is no client or Vault DNS, or no response arrived
     */
    public static ApiVersionResponse fetch(VaultClient vaultClient) {
        if (vaultClient == null || vaultClient.getVaultDNS() == null) {
            return null;
        }
        return vaultClient.newRequest(ApiVersionsRequest.class).retrieveApiVersions(vaultClient.getVaultDNS());
    }

    /**
     * Lists the versions in a Retrieve API Versions response, newest first.
     *
     * @param response the response, possibly {@code null}
     * @return the versions, or an empty list when the call failed or listed no versions
     */
    public static List<VaultApiVersion> supportedVersions(ApiVersionResponse response) {
        if (response == null || !response.isSuccessful() || response.getValues() == null) {
            return List.of();
        }
        return VaultApiVersion.newestFirst(response.getValues().getVersions());
    }

    /**
     * Describes why a Retrieve API Versions call failed, in the {@code TYPE: message} form Vault errors are shown in
     * elsewhere in the plugin.
     *
     * @param response the response, possibly {@code null}
     * @return the description
     */
    public static String describeFailure(VaultResponse response) {
        if (response == null) {
            return "Vault did not respond. Check your network or VPN connection.";
        }
        if (response.getErrors() != null && !response.getErrors().isEmpty()) {
            VaultResponse.APIResponseError error = response.getErrors().get(0);
            return error.getType() + ": " + error.getMessage();
        }
        if (response.isSuccessful()) {
            return "Vault did not list any API versions.";
        }
        return "Vault returned " + response.getResponseStatus() + ".";
    }

    /**
     * Sends the {@code GET /api} request through this request's authenticated session.
     *
     * @param vaultDns the Vault DNS, for example {@code myvault.veevavault.com}
     * @return the response
     */
    private ApiVersionResponse retrieveApiVersions(String vaultDns) {
        HttpRequestConnector request = new HttpRequestConnector("https://" + vaultDns.trim() + "/api");
        return send(HttpMethod.GET, request, ApiVersionResponse.class);
    }
}
