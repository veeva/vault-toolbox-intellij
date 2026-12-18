package com.veeva.vault.toolbox.intellij.tasks;

import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.project.Project;
import com.opencsv.CSVWriter;
import com.veeva.vault.vapil.api.client.VaultClient;
import com.veeva.vault.vapil.api.model.response.ObjectRecordBulkResponse;
import com.veeva.vault.vapil.api.model.response.ObjectRecordResponse;
import com.veeva.vault.vapil.api.request.ObjectRecordRequest;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Saves cells edited in the VQL Console as object record updates, through VAPIL's
 * {@link ObjectRecordRequest#updateObjectRecords(String)}.
 *
 * <p>Each record carries only the fields the user edited, plus its {@code id}. Unedited
 * values are never sent back: VQL returns Long Text fields cut to 250 characters and
 * flattens multi-value fields, so writing a displayed value back could shorten or change
 * data the user did not touch. Records with the same set of edited fields share one CSV
 * request, and each request carries at most {@value #MAX_RECORDS_PER_REQUEST} records,
 * the Vault limit for a bulk update.</p>
 */
public class UpdateRecordsTask extends ToolboxModalTask {

    /** The most records Vault accepts in one bulk object record update. */
    static final int MAX_RECORDS_PER_REQUEST = 500;

    /** The object whose records are updated. */
    private final String objectName;
    /** One map per record: {@code id} plus the edited field values. */
    private final List<Map<String, String>> recordsToUpdate;
    /** Receives the success message on the EDT. */
    private final Consumer<String> onSuccess;
    /** Receives the error message on the EDT. */
    private final Consumer<String> onError;
    /** Runs on the EDT after the task ends, however it ends. */
    private final Runnable onFinally;

    /** The message for a fully successful update, set by {@link #run}. */
    private String successMessage;
    /** The message for a failed or partly failed update, set by {@link #run}. */
    private String errorMessage;
    /** Whether the session expired, in which case the session handler has already told the user. */
    private boolean sessionExpired = false;

    /**
     * Creates the update task.
     *
     * @param project         the IntelliJ project
     * @param objectName      the object whose records are updated
     * @param recordsToUpdate one map per record holding {@code id} and only the edited fields
     * @param onSuccess       receives the success message on the EDT
     * @param onError         receives the error message on the EDT
     * @param onFinally       runs on the EDT after the task ends
     */
    public UpdateRecordsTask(Project project, String objectName, List<Map<String, String>> recordsToUpdate,
                             Consumer<String> onSuccess, Consumer<String> onError, Runnable onFinally) {
        super(project, "Updating Records", true);
        this.objectName = objectName;
        this.recordsToUpdate = recordsToUpdate;
        this.onSuccess = onSuccess;
        this.onError = onError;
        this.onFinally = onFinally;
    }

    /**
     * Sends the updates in batches and tallies the per-record results. Refuses to run on a
     * Production Vault.
     *
     * @param indicator the progress indicator
     */
    @Override
    public void run(@NotNull ProgressIndicator indicator) {
        if (toolboxProject.isProductionVault()) {
            errorMessage = "This tool cannot be run in a Production domain.";
            return;
        }
        VaultClient client = toolboxProject.getVaultClient();
        if (client == null) {
            errorMessage = "Not connected to a Vault.";
            return;
        }
        if (recordsToUpdate.isEmpty()) {
            successMessage = "No records to update.";
            return;
        }

        List<List<Map<String, String>>> batches = batches(recordsToUpdate);
        indicator.setIndeterminate(batches.size() == 1);
        int updated = 0;
        List<String> failures = new ArrayList<>();
        for (int batchIndex = 0; batchIndex < batches.size(); batchIndex++) {
            indicator.checkCanceled();
            indicator.setFraction((double) batchIndex / batches.size());
            List<Map<String, String>> batch = batches.get(batchIndex);
            ObjectRecordBulkResponse response = client.newRequest(ObjectRecordRequest.class)
                    .setContentTypeCsv()
                    .setRequestString(toCsv(batch))
                    .updateObjectRecords(objectName);
            if (toolboxProject.handleSessionExpiration(response)) {
                sessionExpired = true;
                return;
            }
            if (response == null || response.isFailure() || response.getData() == null) {
                failures.add(requestErrorMessage(response));
                continue;
            }
            for (ObjectRecordResponse item : response.getData()) {
                if (item.isSuccessful()) {
                    updated++;
                } else if (item.getErrors() != null && !item.getErrors().isEmpty()) {
                    failures.add(item.getErrors().get(0).getMessage());
                } else {
                    failures.add("Record update failed.");
                }
            }
        }

        if (failures.isEmpty()) {
            successMessage = "Updated " + updated + (updated == 1 ? " record." : " records.");
        } else if (updated == 0) {
            errorMessage = "Failed to update records: " + String.join("; ", new LinkedHashSet<>(failures));
        } else {
            errorMessage = "Updated " + updated + " records; " + failures.size() + " failed: "
                    + String.join("; ", new LinkedHashSet<>(failures));
        }
    }

    /**
     * Groups records by the set of fields they change, then splits each group into
     * requests of at most {@value #MAX_RECORDS_PER_REQUEST} records, so every CSV row
     * fills exactly the columns its record changes.
     *
     * @param records one map per record holding {@code id} and the edited fields
     * @return the batches to send, each with one shared set of columns
     */
    static List<List<Map<String, String>>> batches(List<Map<String, String>> records) {
        Map<Set<String>, List<Map<String, String>>> byColumns = new LinkedHashMap<>();
        for (Map<String, String> record : records) {
            byColumns.computeIfAbsent(new LinkedHashSet<>(record.keySet()), columns -> new ArrayList<>()).add(record);
        }
        List<List<Map<String, String>>> batches = new ArrayList<>();
        for (List<Map<String, String>> group : byColumns.values()) {
            for (int start = 0; start < group.size(); start += MAX_RECORDS_PER_REQUEST) {
                batches.add(group.subList(start, Math.min(start + MAX_RECORDS_PER_REQUEST, group.size())));
            }
        }
        return batches;
    }

    /**
     * Writes records that share one set of columns as CSV, with {@code id} first.
     *
     * @param batch records with the same keys
     * @return the CSV text, header first
     */
    static String toCsv(List<Map<String, String>> batch) {
        List<String> columns = new ArrayList<>();
        columns.add("id");
        for (String key : batch.get(0).keySet()) {
            if (!"id".equals(key)) {
                columns.add(key);
            }
        }
        StringWriter text = new StringWriter();
        try (CSVWriter writer = new CSVWriter(text)) {
            writer.writeNext(columns.toArray(new String[0]));
            for (Map<String, String> record : batch) {
                String[] cells = new String[columns.size()];
                for (int index = 0; index < columns.size(); index++) {
                    String value = record.get(columns.get(index));
                    cells[index] = value == null ? "" : value;
                }
                writer.writeNext(cells);
            }
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
        return text.toString();
    }

    /**
     * Describes why a whole update request failed.
     *
     * @param response the failed response, possibly {@code null}
     * @return the first error message, the response message, or a generic message
     */
    private static String requestErrorMessage(ObjectRecordBulkResponse response) {
        if (response == null) {
            return "No response received from Vault.";
        }
        if (response.getErrors() != null && !response.getErrors().isEmpty()) {
            return response.getErrors().get(0).getMessage();
        }
        String message = response.getResponseMessage();
        return message == null || message.isEmpty() ? "Update failed." : message;
    }

    /**
     * Reports the outcome on the EDT, unless the session expired.
     */
    @Override
    public void onSuccess() {
        if (sessionExpired) {
            return;
        }
        if (errorMessage != null) {
            onError.accept(errorMessage);
        } else {
            onSuccess.accept(successMessage);
        }
    }

    /**
     * Reports an unexpected error on the EDT, unless it was an expired session.
     *
     * @param error the error thrown by {@link #run}
     */
    @Override
    public void onThrowable(@NotNull Throwable error) {
        if (error instanceof Exception && toolboxProject.handleSessionExpiration((Exception) error)) {
            return;
        }
        onError.accept(error.getMessage() != null ? error.getMessage() : error.toString());
    }

    /**
     * Runs the caller's cleanup after the task ends.
     */
    @Override
    public void onFinished() {
        super.onFinished();
        if (onFinally != null) {
            onFinally.run();
        }
    }
}
