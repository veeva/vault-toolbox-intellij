package com.veeva.vault.toolbox.core.config;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.veeva.vault.toolbox.core.results.DeploymentResult;
import com.veeva.vault.vapil.api.model.response.JobStatusResponse;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Tests for {@link VaultPackage#confirmJobFinished}, which decides whether a polled import or
 * deployment job finished, and otherwise tells the user why not instead of reporting success.
 */
public class DeploymentJobStatusTest {

    /**
     * Builds a job status response the way VAPIL reads it from Vault.
     *
     * @param status the job status, for example {@code RUNNING}
     * @return the parsed response
     * @throws Exception if the JSON cannot be parsed
     */
    private static JobStatusResponse jobStatus(String status) throws Exception {
        String json = "{\"responseStatus\":\"SUCCESS\",\"data\":{\"id\":42,\"status\":\"" + status + "\"}}";
        return new ObjectMapper()
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
                .readValue(json, JobStatusResponse.class);
    }

    /**
     * A finished job is confirmed and adds no message.
     *
     * @throws Exception if the response cannot be built
     */
    @Test
    public void finishedJobIsConfirmed() throws Exception {
        DeploymentResult result = new DeploymentResult();

        assertTrue(VaultPackage.confirmJobFinished(jobStatus("SUCCESS"), 42, "Import", result));
        assertTrue(result.getErrorMessages().isEmpty());
        assertTrue(result.getWarnMessages().isEmpty());
    }

    /**
     * A job still running when polling ends is a warning that points to Vault for the result.
     *
     * @throws Exception if the response cannot be built
     */
    @Test
    public void runningJobIsAWarning() throws Exception {
        DeploymentResult result = new DeploymentResult();

        assertFalse(VaultPackage.confirmJobFinished(jobStatus("RUNNING"), 42, "Deployment", result));
        assertEquals(1, result.getWarnMessages().size());
        assertTrue(result.getWarnMessages().get(0).contains("still running the deployment job (Job ID 42)"));
        assertTrue(result.getErrorMessages().isEmpty());
    }

    /**
     * A job Vault cancelled is an error that names the status.
     *
     * @throws Exception if the response cannot be built
     */
    @Test
    public void cancelledJobIsAnError() throws Exception {
        DeploymentResult result = new DeploymentResult();

        assertFalse(VaultPackage.confirmJobFinished(jobStatus("CANCELLED"), 42, "Import", result));
        assertEquals(1, result.getErrorMessages().size());
        assertTrue(result.getErrorMessages().get(0).contains("stopped the import job (Job ID 42) with status CANCELLED"));
    }

    /** An interrupted wait, which leaves no status, is reported instead of failing with an exception. */
    @Test
    public void interruptedWaitIsAWarning() {
        DeploymentResult result = new DeploymentResult();

        assertFalse(VaultPackage.confirmJobFinished(null, 42, "Import", result));
        assertEquals(1, result.getWarnMessages().size());
    }
}
