package com.veeva.vault.toolbox.intellij.tasks;

import com.veeva.vault.toolbox.intellij.ui.FailureText;
import com.intellij.ide.diff.DirDiffSettings;
import com.intellij.ide.diff.VirtualFileDiffElement;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diff.DirDiffManager;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.veeva.vault.toolbox.core.utils.FileIO;
import com.veeva.vault.toolbox.intellij.settings.AppSettings;
import com.veeva.vault.toolbox.intellij.ui.CompareEnvironmentsDialog.ComparisonType;
import com.veeva.vault.toolbox.intellij.ui.CompareEnvironmentsDialog.MdlFilter;
import com.veeva.vault.toolbox.intellij.ui.Message;
import com.veeva.vault.vapil.api.client.VaultClient;
import com.veeva.vault.vapil.api.model.response.VaultResponse;
import com.veeva.vault.vapil.api.model.response.ComponentQueryResponse;
import com.veeva.vault.vapil.api.model.response.SDKResponse;
import com.veeva.vault.vapil.api.request.ConfigurationMigrationRequest;
import com.veeva.vault.vapil.api.request.SDKRequest;
import org.apache.commons.io.FileUtils;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Background task that downloads the selected content types (MDL and/or SDK) from two Vault
 * environments into temporary directories and opens IntelliJ's directory diff viewer for each.
 * The MDL download respects the {@link MdlFilter} so only custom, standard, or all components
 * are written depending on the user's selection.
 */
public class CompareEnvironmentsTask extends ToolboxTask {
    private static final Logger logger = LoggerFactory.getLogger(CompareEnvironmentsTask.class);
    private static final String MDL_QUERY =
            "SELECT component_name__v, component_type__v, mdl_definition__v FROM vault_component__v";
    private static final String SDK_QUERY =
            "SELECT component_name__v FROM vault_component__v" +
            " WHERE component_name__v LIKE 'com.veeva.vault.custom%'";

    private final Set<ComparisonType> comparisonTypes;
    private final MdlFilter mdlFilter;
    private final String sourceDns;
    private final VaultClient sourceClient;
    private final String targetDns;
    private final VaultClient targetClient;

    private final Map<ComparisonType, File> sourceDirectories = new HashMap<>();
    private final Map<ComparisonType, File> targetDirectories = new HashMap<>();

    @Nullable
    private final Consumer<Map<ComparisonType, File[]>> resultsCallback;

    @Nullable
    private final Runnable cancelCallback;

    private volatile File taskBaseDirectory;

    /**
     * Constructs a new CompareEnvironmentsTask.
     *
     * @param project         the IDE project
     * @param comparisonTypes the types of comparisons to perform
     * @param mdlFilter       the MDL filter
     * @param sourceDns       the DNS of the source Vault
     * @param sourceClient    the Vault API client for the source Vault
     * @param targetDns       the DNS of the target Vault
     * @param targetClient    the Vault API client for the target Vault
     * @param resultsCallback a callback to receive the comparison results
     * @param cancelCallback  a callback invoked on the EDT when the task is cancelled
     */
    public CompareEnvironmentsTask(
            @Nullable Project project,
            Set<ComparisonType> comparisonTypes,
            MdlFilter mdlFilter,
            String sourceDns,
            VaultClient sourceClient,
            String targetDns,
            VaultClient targetClient,
            @Nullable Consumer<Map<ComparisonType, File[]>> resultsCallback,
            @Nullable Runnable cancelCallback) {
        super(project, "Comparing Vault Environments", true);
        this.comparisonTypes = comparisonTypes;
        this.mdlFilter = mdlFilter;
        this.sourceDns = sourceDns;
        this.sourceClient = sourceClient;
        this.targetDns = targetDns;
        this.targetClient = targetClient;
        this.resultsCallback = resultsCallback;
        this.cancelCallback = cancelCallback;
    }

    /**
     * Executes the task to download and compare environments.
     *
     * @param indicator the progress indicator
     */
    @Override
    public void run(@NotNull ProgressIndicator indicator) {
        try {
            if (AppSettings.restartRequired) {
                showError("IntelliJ requires a restart before a new Vault connection can be established.");
                return;
            }

            indicator.setIndeterminate(true);
            indicator.checkCanceled();

            String diffId = String.valueOf(Instant.now().toEpochMilli());
            File baseDirectory = new File(System.getProperty("java.io.tmpdir"), "vault-toolbox-diff/" + diffId);
            taskBaseDirectory = baseDirectory;

            for (ComparisonType type : comparisonTypes) {
                indicator.checkCanceled();
                File typeBaseDirectory = new File(baseDirectory, type.name().toLowerCase());
                File sourceDirectory = new File(typeBaseDirectory, sanitizeForPath(sourceDns));
                File targetDirectory = new File(typeBaseDirectory, sanitizeForPath(targetDns));
                FileIO.makeDirectories(sourceDirectory);
                FileIO.makeDirectories(targetDirectory);

                switch (type) {
                    case MDL -> {
                        String filterDescription = mdlFilter == MdlFilter.ALL ? "" : " [" + mdlFilter + "]";
                        downloadMdl(sourceClient, sourceDirectory, indicator,
                                "MDL source" + filterDescription + " (" + sourceDns + ")");
                        indicator.checkCanceled();
                        downloadMdl(targetClient, targetDirectory, indicator,
                                "MDL target" + filterDescription + " (" + targetDns + ")");
                        
                        indicator.setText("Analyzing MDL differences");
                        downloadJsonForDifferences(sourceClient, targetClient, sourceDirectory, targetDirectory, indicator);
                    }
                    case SDK -> {
                        downloadSdk(sourceClient, sourceDirectory, indicator,
                                "SDK source (" + sourceDns + ")");
                        indicator.checkCanceled();
                        downloadSdk(targetClient, targetDirectory, indicator,
                                "SDK target (" + targetDns + ")");
                    }
                }

                sourceDirectories.put(type, sourceDirectory);
                targetDirectories.put(type, targetDirectory);
            }
        } catch (ProcessCanceledException cancellation) {
            throw cancellation;
        } catch (ComparisonFailedException queryFailure) {
            logger.warn(queryFailure.getMessage());
            discardResults();
            showError(FailureText.of(queryFailure));
        } catch (Exception compareFailure) {
            logger.error("Compare environments task failed", compareFailure);
            discardResults();
            showError("The comparison failed: " + FailureText.of(compareFailure));
        }
    }

    /**
     * Forgets every directory downloaded so far, so {@link #onSuccess()} hands the panel an empty
     * result instead of a partial download that would show the other Vault's files as missing.
     */
    private void discardResults() {
        sourceDirectories.clear();
        targetDirectories.clear();
    }

    /**
     * Called when the background task successfully completes.
     * Triggers the diff viewer or callback.
     */
    @Override
    public void onSuccess() {
        super.onSuccess();

        if (resultsCallback != null) {
            if (sourceDirectories.isEmpty()) {
                cleanupTaskBaseDirectory();
                resultsCallback.accept(Collections.emptyMap());
                return;
            }
            Map<ComparisonType, File[]> results = new HashMap<>();
            for (ComparisonType type : comparisonTypes) {
                File sourceDirectory = sourceDirectories.get(type);
                File targetDirectory = targetDirectories.get(type);
                if (sourceDirectory != null && targetDirectory != null) {
                    results.put(type, new File[]{sourceDirectory, targetDirectory});
                }
            }
            resultsCallback.accept(results);
        } else {
            if (sourceDirectories.isEmpty()) return;
            ApplicationManager.getApplication().invokeLater(() -> {
                for (ComparisonType type : comparisonTypes) {
                    File sourceDirectory = sourceDirectories.get(type);
                    File targetDirectory = targetDirectories.get(type);
                    if (sourceDirectory == null || targetDirectory == null) continue;
                    try {
                        VirtualFile sourceVirtualFile = LocalFileSystem.getInstance()
                                .refreshAndFindFileByPath(sourceDirectory.getAbsolutePath());
                        VirtualFile targetVirtualFile = LocalFileSystem.getInstance()
                                .refreshAndFindFileByPath(targetDirectory.getAbsolutePath());
                        if (sourceVirtualFile == null || targetVirtualFile == null) {
                            showError("Could not resolve comparison directories for " + type + ".");
                            continue;
                        }
                        sourceVirtualFile.refresh(false, true);
                        targetVirtualFile.refresh(false, true);
                        DirDiffManager.getInstance(getProject()).showDiff(
                                new VirtualFileDiffElement(sourceVirtualFile),
                                new VirtualFileDiffElement(targetVirtualFile),
                                new DirDiffSettings());
                    } catch (Exception diffViewerFailure) {
                        logger.error("Failed to open diff viewer for " + type, diffViewerFailure);
                        showError("Couldn't open the diff viewer for " + type + ": " + FailureText.of(diffViewerFailure));
                    }
                }
            });
        }
    }

    /**
     * Called when the task is cancelled. Cleans up any partially written temp files
     * off the EDT, then notifies the panel so it can restore its UI state.
     */
    @Override
    public void onCancel() {
        super.onCancel();
        cleanupTaskBaseDirectory();
        if (cancelCallback != null) {
            ApplicationManager.getApplication().invokeLater(cancelCallback);
        }
    }

    /**
     * Deletes the task's temp base directory on a pooled thread to avoid blocking the EDT.
     */
    private void cleanupTaskBaseDirectory() {
        File baseDirectory = taskBaseDirectory;
        if (baseDirectory == null) return;
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            try {
                FileUtils.deleteDirectory(baseDirectory);
            } catch (IOException deleteFailure) {
                logger.warn("Could not delete temp comparison dir: {}", baseDirectory, deleteFailure);
            }
        });
    }

    /**
     * Downloads MDL components from the specified Vault client.
     *
     * @param client          the Vault API client
     * @param outputDirectory the directory to save downloaded MDL components
     * @param indicator       the progress indicator
     * @param label           the label for progress updates
     * @throws ComparisonFailedException if Vault rejects a query, so the comparison stops
     * @throws Exception if an error occurs during download
     */
    private void downloadMdl(VaultClient client, File outputDirectory, ProgressIndicator indicator, String label) throws Exception {
        String nextPage = null;
        int page = 1;
        do {
            indicator.checkCanceled();
            indicator.setIndeterminate(true);
            indicator.setText(label + ": Downloading MDL (page " + page + ")");

            ComponentQueryResponse response = (nextPage == null)
                    ? client.newRequest(ConfigurationMigrationRequest.class).componentDefinitionQuery(MDL_QUERY)
                    : client.newRequest(ConfigurationMigrationRequest.class).componentDefinitionQueryByPage(nextPage);

            if (response == null || response.isFailure()) {
                throw new ComparisonFailedException(label + ": " + describeFailure(response, "MDL query failed."));
            }

            for (var row : response.getData()) {
                try {
                    String name = row.getString("component_name__v");
                    String type = row.getString("component_type__v");
                    String mdl  = row.getString("mdl_definition__v");

                    if (mdl == null || "N/A".equals(mdl)) continue;
                    if (!mdlFilter.accepts(name)) continue;

                    File typeDirectory = new File(outputDirectory, type);
                    FileIO.makeDirectories(typeDirectory);
                    FileUtils.writeStringToFile(new File(typeDirectory, type + "." + name + ".mdl"), mdl, "UTF-8");
                } catch (Exception writeFailure) {
                    logger.error("Failed to write MDL file", writeFailure);
                }
            }

            boolean hasMore = response.isPaginated()
                    && response.getResponseDetails() != null
                    && response.getResponseDetails().getNextPage() != null;
            nextPage = hasMore ? response.getResponseDetails().getNextPage() : null;
            page++;
        } while (nextPage != null);
    }

    /**
     * Downloads SDK components from the specified Vault client.
     *
     * @param client          the Vault API client
     * @param outputDirectory the directory to save downloaded SDK components
     * @param indicator       the progress indicator
     * @param label           the label for progress updates
     * @throws ComparisonFailedException if Vault rejects a query or a file retrieval, so the comparison stops
     * @throws Exception if an error occurs during download
     */
    private void downloadSdk(VaultClient client, File outputDirectory, ProgressIndicator indicator, String label) throws Exception {
        indicator.setIndeterminate(true);
        indicator.setText(label + ": Discovering SDK components");

        List<String> componentNames = new ArrayList<>();
        String nextPage = null;
        do {
            indicator.checkCanceled();
            ComponentQueryResponse response = (nextPage == null)
                    ? client.newRequest(ConfigurationMigrationRequest.class).componentDefinitionQuery(SDK_QUERY)
                    : client.newRequest(ConfigurationMigrationRequest.class).componentDefinitionQueryByPage(nextPage);

            if (response == null || response.isFailure()) {
                throw new ComparisonFailedException(label + ": " + describeFailure(response, "SDK query failed."));
            }
            response.getData().forEach(row -> componentNames.add(row.getString("component_name__v")));

            boolean hasMore = response.isPaginated()
                    && response.getResponseDetails() != null
                    && response.getResponseDetails().getNextPage() != null;
            nextPage = hasMore ? response.getResponseDetails().getNextPage() : null;
        } while (nextPage != null);

        int total = componentNames.size();
        indicator.setIndeterminate(false);
        for (int i = 0; i < total; i++) {
            indicator.checkCanceled();
            String componentName = componentNames.get(i);
            indicator.setFraction((double) i / total);
            indicator.setText(label + ": Downloading " + componentName + " (" + (i + 1) + "/" + total + ")");

            try {
                SDKResponse sdkResponse = client.newRequest(SDKRequest.class)
                        .retrieveSingleSourceCodeFile(componentName);
                if (sdkResponse != null && sdkResponse.isFailure()) {
                    throw new ComparisonFailedException(label + ": "
                            + describeFailure(sdkResponse, "Could not download " + componentName + "."));
                }
                if (sdkResponse == null || sdkResponse.getBinaryContent() == null) continue;

                File localFile = new File(outputDirectory, componentName.replace(".", "/") + ".java");
                FileIO.makeDirectories(localFile.getParentFile());
                FileUtils.writeStringToFile(localFile, new String(sdkResponse.getBinaryContent()), "UTF-8");
            } catch (ComparisonFailedException retrievalFailure) {
                throw retrievalFailure;
            } catch (Exception downloadFailure) {
                logger.error("Failed to download SDK file: " + componentName, downloadFailure);
            }
        }
        indicator.setFraction(1.0);
    }

    /**
     * For every MDL file that exists in both directories but differs in content, fetches the
     * component's JSON definition from each Vault and writes it next to the MDL file as
     * {@code <file>.mdl.json}, replacing any earlier copy. The JSON files let the diff viewer
     * show a semantic comparison alongside the raw MDL. Errors for one component are logged and
     * do not stop the others.
     *
     * @param sourceClient    the Vault API client for the source Vault
     * @param targetClient    the Vault API client for the target Vault
     * @param sourceDirectory the directory holding the source Vault's MDL files
     * @param targetDirectory the directory holding the target Vault's MDL files
     * @param indicator       the progress indicator
     */
    private void downloadJsonForDifferences(VaultClient sourceClient, VaultClient targetClient, File sourceDirectory, File targetDirectory, ProgressIndicator indicator) {
        if (!sourceDirectory.exists() || !targetDirectory.exists()) return;

        List<File> sourceMdlFiles = new ArrayList<>(FileUtils.listFiles(sourceDirectory, new String[]{"mdl"}, true));
        int total = sourceMdlFiles.size();
        for (int i = 0; i < total; i++) {
            indicator.checkCanceled();
            File sourceMdlFile = sourceMdlFiles.get(i);
            String relativePath = sourceDirectory.toURI().relativize(sourceMdlFile.toURI()).getPath();
            File targetMdlFile = new File(targetDirectory, relativePath);

            if (targetMdlFile.exists()) {
                try {
                    if (!FileUtils.contentEquals(sourceMdlFile, targetMdlFile)) {
                        String[] parts = parseParts(relativePath);
                        if (parts != null) {
                            String type = parts[0];
                            String name = parts[1];

                            indicator.setText("Analyzing semantic diff for " + name + " (" + (i + 1) + "/" + total + ")");

                            File sourceJsonFile = new File(sourceMdlFile.getParentFile(), sourceMdlFile.getName() + ".json");
                            if (sourceJsonFile.exists()) sourceJsonFile.delete();
                            String sourceJson = fetchComponentJson(sourceClient, type, name);
                            if (sourceJson != null) {
                                FileUtils.writeStringToFile(sourceJsonFile, sourceJson, "UTF-8");
                            }

                            File targetJsonFile = new File(targetMdlFile.getParentFile(), targetMdlFile.getName() + ".json");
                            if (targetJsonFile.exists()) targetJsonFile.delete();
                            String targetJson = fetchComponentJson(targetClient, type, name);
                            if (targetJson != null) {
                                FileUtils.writeStringToFile(targetJsonFile, targetJson, "UTF-8");
                            }
                        }
                    }
                } catch (Exception fetchFailure) {
                    logger.error("Error fetching JSON for " + relativePath, fetchFailure);
                }
            }
        }
    }

    /**
     * Retrieves a component's definition from Vault as JSON.
     *
     * @param client the Vault API client
     * @param type   the component type, such as {@code Object}
     * @param name   the component name
     * @return the component definition serialized as JSON, or {@code null} if the call failed
     */
    private String fetchComponentJson(VaultClient client, String type, String name) {
        try {
            com.veeva.vault.vapil.api.request.MetaDataRequest metadataRequest = client.newRequest(com.veeva.vault.vapil.api.request.MetaDataRequest.class);
            metadataRequest.setAcceptJSON();
            com.veeva.vault.vapil.api.model.response.MetaDataComponentRecordResponse response = metadataRequest.retrieveComponentRecordXmlJson(type, name);
            if (response != null && !response.isFailure() && response.getData() != null) {
                com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
                return mapper.writeValueAsString(response.getData());
            }
        } catch (Exception fetchFailure) {
            logger.error("Failed to fetch JSON for " + type + " " + name, fetchFailure);
        }
        return null;
    }

    /**
     * Parses the relative path to extract component type and name.
     *
     * @param relative the relative file path
     * @return an array containing type and name, or null if parsing fails
     */
    private String[] parseParts(String relative) {
        int slash = relative.indexOf('/');
        if (slash > 0) {
            String type = relative.substring(0, slash);
            String fileName = relative.substring(slash + 1);
            String name = fileName.endsWith(".mdl")
                    ? fileName.substring(0, fileName.length() - 4) : fileName;
            int dot = name.indexOf('.');
            if(dot > 0 && name.startsWith(type + ".")) {
                 name = name.substring(dot + 1);
            }
            return new String[]{type, name};
        }
        return null;
    }

    /**
     * Builds a short description of a failed Vault response from its response message or first error.
     *
     * @param response        the failed response, or {@code null} if Vault returned nothing
     * @param fallbackMessage the text to use when the response carries no message
     * @return the description to show the user
     */
    private static String describeFailure(@Nullable VaultResponse response, String fallbackMessage) {
        if (response == null) {
            return "No response received from Vault.";
        }
        String error = response.getResponseMessage();
        if ((error == null || error.isEmpty()) && response.getErrors() != null && !response.getErrors().isEmpty()) {
            error = response.getErrors().get(0).getMessage();
        }
        return error != null && !error.isEmpty() ? error : fallbackMessage;
    }

    /**
     * Signals that a Vault query or download failed, so the comparison must stop instead of treating
     * the missing data as an empty Vault. The message is shown to the user.
     */
    private static final class ComparisonFailedException extends Exception {
        /**
         * @param message the user-facing description of the failure
         */
        private ComparisonFailedException(String message) {
            super(message);
        }
    }

    /**
     * Displays an error message to the user.
     *
     * @param message the error message to display
     */
    private void showError(String message) {
        ApplicationManager.getApplication().invokeLater(() -> {
            if (toolboxProject != null) {
                Message errorNotification = toolboxProject.newMessage();
                errorNotification.setTitle("Compare Environments");
                errorNotification.append(message);
                errorNotification.showError();
            }
        });
    }

    /**
     * Sanitizes a DNS string to be used as a directory or file name.
     *
     * @param dns the DNS string
     * @return the sanitized string
     */
    private static String sanitizeForPath(String dns) {
        if (dns == null) return "unknown";
        return dns.replaceAll("[^a-zA-Z0-9._-]", "-");
    }
}
