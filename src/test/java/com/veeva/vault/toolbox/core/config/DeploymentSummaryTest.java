package com.veeva.vault.toolbox.core.config;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.veeva.vault.vapil.api.model.response.PackageDeploymentResultsResponse;
import org.junit.Test;

import java.io.InputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

/**
 * Tests for {@link VaultPackage#readDeployedCount}, the deployed-component count shown in the deploy summary.
 *
 * <p>The deploy summary used to read {@code details.get("deployed")}, which VAPIL 26.1.0 never fills
 * (it stores the value under {@code deployed_components}), so every successful deploy said
 * "0 Deployed". The fixture is a real 26R3 deploy-results response with the host and Vault ID replaced.
 */
public class DeploymentSummaryTest {

    /**
     * Reads a deploy-results JSON fixture from the test classpath, ignoring unknown properties.
     *
     * @param resource classpath path of the fixture
     * @return the response details of the parsed deploy-results response
     * @throws Exception if the fixture cannot be read or parsed
     */
    private static PackageDeploymentResultsResponse.ResponseDetails loadDetails(String resource) throws Exception {
        try (InputStream in = DeploymentSummaryTest.class.getResourceAsStream(resource)) {
            assertNotNull("missing fixture " + resource, in);
            PackageDeploymentResultsResponse response = new ObjectMapper()
                    .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
                    .readValue(in, PackageDeploymentResultsResponse.class);
            return response.getResponseDetails();
        }
    }

    /**
     * The deployed count is read from the {@code deployed_components} value of a real Vault response.
     *
     * @throws Exception if the fixture cannot be loaded
     */
    @Test
    public void deployedCountComesFromVaultResponse() throws Exception {
        PackageDeploymentResultsResponse.ResponseDetails details = loadDetails("/fixtures/vault/deploy-results-unordered.json");

        assertEquals("3", VaultPackage.readDeployedCount(details));
    }

    /** Response details without any deployed count report "0". */
    @Test
    public void deployedCountFallsBackToZero() {
        assertEquals("0", VaultPackage.readDeployedCount(new PackageDeploymentResultsResponse.ResponseDetails()));
    }
}
