package com.veeva.vault.toolbox.core.auth;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.veeva.vault.vapil.api.model.VaultModel;
import com.veeva.vault.vapil.api.model.response.VaultResponse;

/**
 * Response of the Generate My API Access Token endpoint,
 * {@code POST /api/{version}/objects/users/me/api_access_token__sys}.
 * <p>
 * On success the body holds the new token's record ID and its value. Vault shows the value only in this
 * response, so the caller must store it before discarding the response.
 */
public class GeneratedApiAccessTokenResponse extends VaultResponse {

    /**
     * Gets the generated token's record ID and value.
     *
     * @return the {@code data} object, or {@code null} when the request failed
     */
    @JsonProperty("data")
    public GeneratedToken getData() {
        return (GeneratedToken) this.get("data");
    }

    /**
     * Sets the generated token's record ID and value.
     *
     * @param data the {@code data} object from the response body
     */
    public void setData(GeneratedToken data) {
        this.set("data", data);
    }

    /**
     * The {@code data} object of a successful Generate My API Access Token response.
     */
    public static class GeneratedToken extends VaultModel {

        /**
         * Gets the record ID of the new {@code api_access_token__sys} record.
         *
         * @return the record ID, for example {@code V8T000000002001}
         */
        @JsonProperty("id")
        public String getId() {
            return this.getString("id");
        }

        /**
         * Sets the record ID of the new {@code api_access_token__sys} record.
         *
         * @param id the record ID
         */
        public void setId(String id) {
            this.set("id", id);
        }

        /**
         * Gets the new token's value, which starts with {@code veeva-vault-} and has no {@code Bearer} keyword.
         *
         * @return the token value
         */
        @JsonProperty("token__sys")
        public String getToken() {
            return this.getString("token__sys");
        }

        /**
         * Sets the new token's value.
         *
         * @param token the token value
         */
        public void setToken(String token) {
            this.set("token__sys", token);
        }
    }
}
