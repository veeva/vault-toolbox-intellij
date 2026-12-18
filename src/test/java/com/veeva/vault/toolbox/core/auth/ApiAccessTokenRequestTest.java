package com.veeva.vault.toolbox.core.auth;

import com.veeva.vault.vapil.api.model.response.QueryResponse;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Tests for {@link ApiAccessTokenRequest#hasQueryResults}, which decides whether a token query returned rows the
 * plugin can use.
 */
public class ApiAccessTokenRequestTest {

    /**
     * Creates a query response with a given status.
     *
     * @param status the response status
     * @return the response
     */
    private static QueryResponse responseWithStatus(String status) {
        QueryResponse response = new QueryResponse();
        response.setResponseStatus(status);
        return response;
    }

    /** A repeated query answered with {@code WARNING} still has usable rows, like a {@code SUCCESS}. */
    @Test
    public void acceptsSuccessAndDuplicateQueryWarnings() {
        assertTrue(ApiAccessTokenRequest.hasQueryResults(responseWithStatus("SUCCESS")));
        assertTrue(ApiAccessTokenRequest.hasQueryResults(responseWithStatus("WARNING")));
    }

    /** Failures, a missing status, and no response at all have no usable rows. */
    @Test
    public void rejectsFailuresAndMissingResponses() {
        assertFalse(ApiAccessTokenRequest.hasQueryResults(responseWithStatus("FAILURE")));
        assertFalse(ApiAccessTokenRequest.hasQueryResults(responseWithStatus(null)));
        assertFalse(ApiAccessTokenRequest.hasQueryResults(null));
    }
}
