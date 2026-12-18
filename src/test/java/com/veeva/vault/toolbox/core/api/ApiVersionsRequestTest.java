package com.veeva.vault.toolbox.core.api;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.veeva.vault.vapil.api.model.response.ApiVersionResponse;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Tests for {@link ApiVersionsRequest}, which reads Retrieve API Versions into VAPIL's {@link ApiVersionResponse}.
 */
public class ApiVersionsRequestTest {

    /**
     * Reads a response body the way VAPIL does.
     *
     * @param json the body
     * @return the response
     * @throws Exception if the body is not valid JSON
     */
    private static ApiVersionResponse read(String json) throws Exception {
        return new ObjectMapper()
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
                .readValue(json, ApiVersionResponse.class);
    }

    /**
     * The versions of a successful response are listed newest first.
     *
     * @throws Exception if the body cannot be read
     */
    @Test
    public void listsVersionsNewestFirst() throws Exception {
        ApiVersionResponse response = read("{\"responseStatus\":\"SUCCESS\",\"values\":{"
                + "\"v25.3\":\"https://myvault.veevavault.com/api/v25.3\","
                + "\"v26.10\":\"https://myvault.veevavault.com/api/v26.10\","
                + "\"v26.1\":\"https://myvault.veevavault.com/api/v26.1\"}}");
        assertEquals("[v26.10, v26.1, v25.3]", ApiVersionsRequest.supportedVersions(response).toString());
    }

    /**
     * A failed or missing response lists no versions, and its error is described for the user.
     *
     * @throws Exception if the body cannot be read
     */
    @Test
    public void describesFailures() throws Exception {
        ApiVersionResponse failure = read("{\"responseStatus\":\"FAILURE\",\"errors\":[{\"type\":\"INVALID_SESSION_ID\","
                + "\"message\":\"Invalid or expired session ID.\"}]}");
        assertTrue(ApiVersionsRequest.supportedVersions(failure).isEmpty());
        assertEquals("INVALID_SESSION_ID: Invalid or expired session ID.", ApiVersionsRequest.describeFailure(failure));

        assertTrue(ApiVersionsRequest.supportedVersions(null).isEmpty());
        assertTrue(ApiVersionsRequest.describeFailure(null).startsWith("Vault did not respond"));
    }

    /** Without a client nothing is sent. */
    @Test
    public void needsAClient() {
        assertNull(ApiVersionsRequest.fetch(null));
    }
}
