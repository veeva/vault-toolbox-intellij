package com.veeva.vault.toolbox.intellij.credentials;

import com.veeva.vault.toolbox.core.auth.ApiAccessTokenRecord;
import com.veeva.vault.toolbox.core.auth.ApiAccessTokenRequest;
import com.veeva.vault.toolbox.intellij.project.ToolboxProject;
import com.veeva.vault.vapil.api.client.VaultClient;
import com.veeva.vault.vapil.api.model.response.ObjectRecordBulkResponse;
import com.veeva.vault.vapil.api.model.response.ObjectRecordResponse;
import com.veeva.vault.vapil.api.model.response.QueryResponse;
import com.veeva.vault.vapil.api.model.response.VaultResponse;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Lists and deletes the signed-in user's API access tokens on the connected Vault.
 * Every method makes network calls, so call them off the event dispatch thread.
 */
public final class UserApiAccessTokens {

    /** Number of tokens Vault allows per user. Vault Help counts inactive tokens toward it as well. */
    public static final int TOKEN_LIMIT = 25;

    /**
     * Prevents instantiation of this utility class.
     */
    private UserApiAccessTokens() {
    }

    /**
     * The outcome of listing the user's tokens: the tokens, or why they could not be read.
     */
    public static final class ListResult {
        private final List<ApiAccessTokenRecord> tokens;
        private final String errorMessage;

        /**
         * Creates a listing outcome.
         *
         * @param tokens       the tokens, empty when the listing failed
         * @param errorMessage why the listing failed, or {@code null} on success
         */
        private ListResult(List<ApiAccessTokenRecord> tokens, String errorMessage) {
            this.tokens = tokens;
            this.errorMessage = errorMessage;
        }

        /**
         * @return the tokens: active ones first, then by expiration date with the latest first and never-expiring
         *         tokens at the top of each group
         */
        public List<ApiAccessTokenRecord> getTokens() {
            return tokens;
        }

        /**
         * @return why the tokens could not be read, or {@code null} when they were read
         */
        public String getErrorMessage() {
            return errorMessage;
        }

        /**
         * @return {@code true} when the tokens were read
         */
        public boolean isSuccessful() {
            return errorMessage == null;
        }
    }

    /**
     * Reads all of the signed-in user's tokens on the connected Vault.
     *
     * @param toolboxProject the project whose connection to use
     * @return the tokens, or the reason they could not be read
     */
    public static ListResult list(ToolboxProject toolboxProject) {
        VaultClient client = toolboxProject.getVaultClient();
        String vaultDns = toolboxProject.getVaultDNS();
        if (client == null || vaultDns == null) {
            return new ListResult(List.of(), "Not signed in to a Vault.");
        }
        String userId = toolboxProject.getCurrentUserId();
        if (userId == null) {
            return new ListResult(List.of(), "Could not determine the signed-in Vault user.");
        }
        QueryResponse response = client.newRequest(ApiAccessTokenRequest.class).findAllTokensOfUser(vaultDns, userId);
        if (response == null) {
            return new ListResult(List.of(), "No response was received. Check your network or VPN connection.");
        }
        if (!ApiAccessTokenRequest.hasQueryResults(response)) {
            return new ListResult(List.of(), describeErrors(response));
        }
        List<ApiAccessTokenRecord> tokens = new ArrayList<>();
        ZoneId zone = ZoneId.systemDefault();
        if (response.getData() != null) {
            for (QueryResponse.QueryResult row : response.getData()) {
                tokens.add(ApiAccessTokenRecord.fromQueryRow(row.getVaultModelData(), zone));
            }
        }
        LocalDate today = LocalDate.now(zone);
        tokens.sort(Comparator.comparing((ApiAccessTokenRecord token) -> !token.isUsable(today))
                .thenComparing(ApiAccessTokenRecord::getExpirationDate,
                        Comparator.nullsFirst(Comparator.<LocalDate>reverseOrder())));
        return new ListResult(tokens, null);
    }

    /**
     * Deletes tokens on the connected Vault, which stops them from working immediately.
     *
     * @param toolboxProject the project whose connection to use
     * @param tokenIds       the record IDs of the tokens to delete
     * @return {@code null} when every token was deleted, otherwise a description of what failed
     */
    public static String delete(ToolboxProject toolboxProject, List<String> tokenIds) {
        VaultClient client = toolboxProject.getVaultClient();
        String vaultDns = toolboxProject.getVaultDNS();
        if (client == null || vaultDns == null) {
            return "Not signed in to a Vault.";
        }
        ObjectRecordBulkResponse response = client.newRequest(ApiAccessTokenRequest.class).deleteTokens(vaultDns, tokenIds);
        if (response == null) {
            return "No response was received. Check your network or VPN connection.";
        }
        if (!response.isSuccessful()) {
            return describeErrors(response);
        }
        List<String> failures = new ArrayList<>();
        if (response.getData() != null) {
            for (ObjectRecordResponse recordResult : response.getData()) {
                if (!recordResult.isSuccessful()) {
                    failures.add(describeErrors(recordResult));
                }
            }
        }
        return failures.isEmpty() ? null : String.join("\n", failures);
    }

    /**
     * Builds a readable message from a failed Vault response.
     *
     * @param response the failed response
     * @return the first error's type and message, or a generic message when Vault sent none
     */
    private static String describeErrors(VaultResponse response) {
        if (response.getErrors() != null && !response.getErrors().isEmpty()) {
            VaultResponse.APIResponseError firstError = response.getErrors().get(0);
            String message = firstError.getMessage() != null ? firstError.getMessage() : "";
            return firstError.getType() != null ? firstError.getType() + ": " + message : message;
        }
        return response.getResponseMessage() != null ? response.getResponseMessage() : "Vault returned an unexpected response.";
    }
}
