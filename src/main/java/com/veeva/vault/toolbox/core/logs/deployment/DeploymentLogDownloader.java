package com.veeva.vault.toolbox.core.logs.deployment;

import com.veeva.vault.toolbox.core.results.ProgressResult;
import com.veeva.vault.toolbox.core.utils.FileIO;
import com.veeva.vault.vapil.api.client.VaultClient;
import com.veeva.vault.vapil.api.model.common.PackageLog;
import com.veeva.vault.vapil.api.model.response.PackageDeploymentResultsResponse;
import com.veeva.vault.vapil.api.model.response.VaultResponse;
import com.veeva.vault.vapil.api.request.ConfigurationMigrationRequest;
import com.veeva.vault.vapil.api.request.VaultRequest;
import com.veeva.vault.vapil.connector.HttpRequestConnector;
import com.veeva.vault.vapil.connector.HttpRequestConnector.HttpMethod;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Utility for downloading deployment logs from Vault after a package deployment.
 * Supports downloading standard deployment logs and data deployment logs, including
 * automatic extraction of ZIP archives.
 */
public class DeploymentLogDownloader {

    private static final Logger logger = LoggerFactory.getLogger(DeploymentLogDownloader.class);

    /**
     * Downloads all deployment log files for the given package and saves them to the output directory.
     * Both {@code deployment_log} and {@code data_deployment_log} entries are downloaded.
     * ZIP files are automatically extracted after download.
     *
     * @param vaultClient      authenticated Vault client
     * @param packageId        the ID of the deployed package
     * @param outputDirectory  directory where log files will be saved
     * @param progressConsumer callback to receive progress status messages
     * @return {@code true} when Vault returned the deploy results and every log file was downloaded
     */
    public boolean downloadLogs(VaultClient vaultClient, String packageId, File outputDirectory, Consumer<ProgressResult> progressConsumer) {
        progressConsumer.accept(new ProgressResult("Retrieving package deploy results"));

        PackageDeploymentResultsResponse response = vaultClient.newRequest(ConfigurationMigrationRequest.class)
                .retrievePackageDeployResults(packageId);

        if (response != null && !response.isFailure() && response.getResponseDetails() != null) {
            PackageDeploymentResultsResponse.ResponseDetails details = response.getResponseDetails();
            boolean allDownloaded = true;

            List<PackageLog> deploymentLogs = details.getDeploymentLog();
            if (deploymentLogs != null) {
                for (PackageLog log : deploymentLogs) {
                    allDownloaded &= downloadFile(vaultClient, log.getUrl(), log.getFilename(), outputDirectory, progressConsumer);
                }
            }

            Object rawDataDeploymentLogs = details.get("data_deployment_log");
            if (rawDataDeploymentLogs instanceof List) {
                List<?> dataDeploymentLogs = (List<?>) rawDataDeploymentLogs;
                for (Object item : dataDeploymentLogs) {
                    if (item instanceof Map) {
                        Map<String, Object> map = (Map<String, Object>) item;
                        String url = (String) map.get("url");
                        String filename = (String) map.get("filename");
                        if (url != null && filename != null) {
                            allDownloaded &= downloadFile(vaultClient, url, filename, outputDirectory, progressConsumer);
                        }
                    } else if (item instanceof PackageLog) {
                        PackageLog log = (PackageLog) item;
                        if (log.getUrl() != null && log.getFilename() != null) {
                            allDownloaded &= downloadFile(vaultClient, log.getUrl(), log.getFilename(), outputDirectory, progressConsumer);
                        }
                    }
                }
            }
            return allDownloaded;
        }
        progressConsumer.accept(new ProgressResult("Failed to retrieve package deploy results: "
                + (response != null ? response.getResponseMessage() : "Unknown error")));
        return false;
    }

    /**
     * Downloads a single log file from a specific URL.
     *
     * @param vaultClient      authenticated Vault client
     * @param url              the absolute URL of the log file
     * @param filename         the name to save the file as
     * @param outputDirectory  the directory to save the file in
     * @param progressConsumer callback for progress updates
     * @return {@code true} when the file was downloaded
     */
    private boolean downloadFile(VaultClient vaultClient, String url, String filename, File outputDirectory, Consumer<ProgressResult> progressConsumer) {
        progressConsumer.accept(new ProgressResult("Downloading " + filename));

        LogDownloadRequest request = vaultClient.newRequest(LogDownloadRequest.class);
        request.setLogUrl(url);

        VaultResponse response = request.download();

        if (response != null && !response.isFailure() && response.getBinaryContent() != null) {
            File logFile = new File(outputDirectory, filename);
            FileIO.makeDirectories(logFile.getParentFile());
            FileIO.writeFileContent(logFile, response.getBinaryContent());

            if (filename.toLowerCase().endsWith(".zip")) {
                progressConsumer.accept(new ProgressResult("Unzipping " + filename));
                FileIO.unzipFiles(logFile, logFile.getParentFile());
            }
            return true;
        }
        progressConsumer.accept(new ProgressResult("Failed to download " + filename + ": "
                + (response != null ? response.getResponseMessage() : "Unknown error")));
        return false;
    }

    /**
     * VAPIL request implementation that downloads binary content from an arbitrary Vault URL.
     * Used to retrieve deployment log files whose URLs are returned by the deploy results API.
     */
    public static class LogDownloadRequest extends VaultRequest<LogDownloadRequest> {
        private String logUrl;

        /**
         * Sets the URL of the log file to download.
         *
         * @param logUrl the absolute URL of the log file
         */
        public void setLogUrl(String logUrl) {
            this.logUrl = logUrl;
        }

        /**
         * Executes the download request and returns the binary response.
         *
         * @return the vault response containing the binary file content
         */
        public VaultResponse download() {
            HttpRequestConnector request = new HttpRequestConnector(logUrl);
            return sendReturnBinary(HttpMethod.GET, request, VaultResponse.class);
        }
    }
}
