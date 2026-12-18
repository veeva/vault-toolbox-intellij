package com.veeva.vault.toolbox.core.auth;

import com.veeva.vault.vapil.api.model.response.ObjectRecordBulkResponse;
import com.veeva.vault.vapil.api.model.response.QueryResponse;
import com.veeva.vault.vapil.api.request.VaultRequest;
import com.veeva.vault.vapil.connector.HttpRequestConnector;
import com.veeva.vault.vapil.connector.HttpRequestConnector.HttpMethod;

import java.time.LocalDate;
import java.util.List;

/**
 * Calls the Vault API endpoints for the signed-in user's own API access tokens.
 * <p>
 * Access tokens arrived in Vault 26R2. VAPIL 26.3 adds {@code UserRequest.generateMyApiAccessToken}, but like
 * every VAPIL request it uses the client's API version, and users can choose a version older than v26.2 for their
 * Vault, where the token endpoints and the {@code api_access_token__sys} query target do not exist. Every call in
 * this class therefore names {@link #API_VERSION} in its URL instead of using the client's version.
 * Requests go through the client's current credentials, so they work whether the user signed in with a
 * password, a session ID, or an existing access token.
 */
public class ApiAccessTokenRequest extends VaultRequest<ApiAccessTokenRequest> {

    /** First Vault API version that has the API access token endpoints and the {@code api_access_token__sys} query target. */
    public static final String API_VERSION = "v26.2";

    /** Path, relative to the versioned API root, of the Generate My API Access Token endpoint. */
    private static final String GENERATE_MY_TOKEN_PATH = "/objects/users/me/api_access_token__sys";

    /** Path, relative to the versioned API root, of the {@code api_access_token__sys} object records. */
    private static final String TOKEN_OBJECT_PATH = "/vobjects/api_access_token__sys";

    /** Path, relative to the versioned API root, of the VQL query endpoint. */
    private static final String QUERY_PATH = "/query";

    /**
     * Generates a new access token for the signed-in user.
     *
     * @param vaultDns       the Vault DNS, for example {@code myvault.veevavault.com}
     * @param tokenName      the name shown for the token on the user's Vault profile
     * @param expirationDate the last day the token is valid, or {@code null} to ask for a token that never expires,
     *                       which Vault allows only when the user's security policy permits it
     * @return the response holding the new token's ID and value, or {@code null} when no response was received
     */
    public GeneratedApiAccessTokenResponse generateMyToken(String vaultDns, String tokenName, LocalDate expirationDate) {
        HttpRequestConnector request = new HttpRequestConnector(versionedUrl(vaultDns, GENERATE_MY_TOKEN_PATH));
        request.addHeaderParam(HttpRequestConnector.HTTP_HEADER_CONTENT_TYPE, HttpRequestConnector.HTTP_CONTENT_TYPE_XFORM);
        request.addHeaderParam("Accept", "application/json");
        request.addBodyParam("name__v", tokenName);
        if (expirationDate != null) {
            request.addBodyParam("expiry_date__v", ApiAccessTokens.formatExpirationForApi(expirationDate));
        }
        return send(HttpMethod.POST, request, GeneratedApiAccessTokenResponse.class);
    }

    /**
     * Lists the active access tokens that belong to one user, with their names and expiration dates.
     * Token values are never returned by Vault after creation, so the result cannot say which token is in use.
     *
     * @param vaultDns the Vault DNS, for example {@code myvault.veevavault.com}
     * @param userId   the numeric Vault user ID; the filter is needed because Admins can read every user's tokens
     * @return the query response with {@code id}, {@code name__v}, {@code status__v} and {@code expiry_date__sys} for each token,
     *         or {@code null} when the user ID is not numeric or no response was received
     */
    public QueryResponse findActiveTokensOfUser(String vaultDns, String userId) {
        if (userId == null || !userId.trim().matches("\\d+")) {
            return null;
        }
        return query(vaultDns, "SELECT id, name__v, status__v, expiry_date__sys FROM api_access_token__sys"
                + " WHERE user__sys = '" + userId.trim() + "' AND status__v = 'active__v'");
    }

    /**
     * Lists every access token of one user, active or not. Inactive tokens are included
     * because Vault Help counts them toward the 25-token limit.
     *
     * @param vaultDns the Vault DNS, for example {@code myvault.veevavault.com}
     * @param userId   the numeric Vault user ID
     * @return the query response with {@code id}, {@code name__v}, {@code status__v}, {@code expiry_date__sys}
     *         and {@code last_used_date__sys}, or {@code null} when the user ID is not numeric or no response was received
     */
    public QueryResponse findAllTokensOfUser(String vaultDns, String userId) {
        if (userId == null || !userId.trim().matches("\\d+")) {
            return null;
        }
        return query(vaultDns, "SELECT id, name__v, status__v, expiry_date__sys, last_used_date__sys"
                + " FROM api_access_token__sys WHERE user__sys = '" + userId.trim() + "'");
    }

    /**
     * Deletes access tokens, which stops them from working immediately.
     *
     * @param vaultDns the Vault DNS, for example {@code myvault.veevavault.com}
     * @param tokenIds the record IDs of the tokens to delete; IDs that are not alphanumeric are skipped
     * @return the response with one result per deleted ID, or {@code null} when no valid ID was given
     *         or no response was received
     */
    public ObjectRecordBulkResponse deleteTokens(String vaultDns, List<String> tokenIds) {
        StringBuilder csv = new StringBuilder("id\n");
        int validIds = 0;
        for (String tokenId : tokenIds) {
            if (tokenId != null && tokenId.trim().matches("[A-Za-z0-9]+")) {
                csv.append(tokenId.trim()).append('\n');
                validIds++;
            }
        }
        if (validIds == 0) {
            return null;
        }
        HttpRequestConnector request = new HttpRequestConnector(versionedUrl(vaultDns, TOKEN_OBJECT_PATH));
        request.addHeaderParam(HttpRequestConnector.HTTP_HEADER_CONTENT_TYPE, "text/csv");
        request.addHeaderParam("Accept", "application/json");
        request.addRawString("text/csv", csv.toString());
        return send(HttpMethod.DELETE, request, ObjectRecordBulkResponse.class);
    }

    /**
     * Reads the name and expiration date of one access token by its record ID. Used right after generating a
     * token, because Vault may shorten the requested expiration to fit the user's security policy.
     *
     * @param vaultDns the Vault DNS, for example {@code myvault.veevavault.com}
     * @param tokenId  the token's record ID, as returned when it was generated
     * @return the query response with {@code id}, {@code name__v} and {@code expiry_date__sys},
     *         or {@code null} when the ID is not alphanumeric or no response was received
     */
    public QueryResponse findTokenById(String vaultDns, String tokenId) {
        if (tokenId == null || !tokenId.trim().matches("[A-Za-z0-9]+")) {
            return null;
        }
        return query(vaultDns, "SELECT id, name__v, expiry_date__sys FROM api_access_token__sys"
                + " WHERE id = '" + tokenId.trim() + "'");
    }

    /**
     * Runs a VQL query against the {@link #API_VERSION} query endpoint.
     *
     * @param vaultDns the Vault DNS
     * @param vql      the query, built only from constants and validated identifiers
     * @return the query response, or {@code null} when no response was received
     */
    private QueryResponse query(String vaultDns, String vql) {
        HttpRequestConnector request = new HttpRequestConnector(versionedUrl(vaultDns, QUERY_PATH));
        request.addHeaderParam(HttpRequestConnector.HTTP_HEADER_CONTENT_TYPE, HttpRequestConnector.HTTP_CONTENT_TYPE_XFORM);
        request.addHeaderParam("Accept", "application/json");
        request.addBodyParam("q", vql);
        return send(HttpMethod.POST, request, QueryResponse.class);
    }

    /**
     * Builds an absolute URL under the {@link #API_VERSION} API root of a Vault.
     *
     * @param vaultDns the Vault DNS
     * @param path     the endpoint path starting with a slash
     * @return the full URL, for example {@code https://myvault.veevavault.com/api/v26.2/query}
     */
    private static String versionedUrl(String vaultDns, String path) {
        return "https://" + vaultDns.trim() + "/api/" + API_VERSION + path;
    }

    /**
     * Tells whether a query returned usable rows. Vault answers a query repeated within a short time with
     * {@code WARNING} and a {@code DUPLICATE} warning, yet still returns the rows, while VAPIL's
     * {@code isSuccessful()} accepts only {@code SUCCESS}. Refreshing a token list or signing in twice in a row
     * with the same token repeats a query, so both statuses are accepted here.
     *
     * @param response the query response, or {@code null} when nothing was received
     * @return {@code true} when the status is {@code SUCCESS} or {@code WARNING}
     */
    public static boolean hasQueryResults(QueryResponse response) {
        return response != null && (response.isSuccessful() || response.isWarning());
    }
}
