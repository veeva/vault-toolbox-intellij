package com.veeva.vault.toolbox.intellij.tasks;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.project.Project;
import com.opencsv.CSVWriter;
import com.veeva.vault.vapil.api.client.VaultClient;
import com.veeva.vault.vapil.api.model.response.QueryResponse;
import com.veeva.vault.vapil.api.request.QueryRequest;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.FileWriter;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Background task that runs a read-only VQL query and streams all result pages to a CSV
 * file, up to {@code maxRows}. Re-runs the query from the first page (VQL is idempotent),
 * following {@code nextPage} links until exhausted, the row cap is reached, or the user
 * cancels. A subquery cell holds every related record: when Vault returned only the first
 * page of a row's related records, the rest are fetched through {@link SubqueryPages}.
 */
public class ExportVqlCsvTask extends ToolboxTask {

    /** Writes nested result values, such as subquery records, as compact JSON. */
    private static final ObjectMapper JSON = new ObjectMapper();

    private final String vql;
    private final List<String> columns;
    private final File file;
    private final int maxRows;
    private final Consumer<Integer> onDone;
    private final Consumer<String> onError;
    private final Runnable onFinally;

    private int written = 0;
    private boolean truncated = false;
    private String errorMessage;

    /**
     * @param project the IntelliJ project
     * @param vql     the VQL statement to export
     * @param columns the ordered output columns (header and per-row value keys)
     * @param file    the destination CSV file
     * @param maxRows the maximum number of data rows to write
     * @param onDone    invoked on the EDT with the number of rows written (and whether truncated)
     * @param onError   invoked on the EDT with a user-facing error message
     * @param onFinally invoked on the EDT after the task finishes (success, error, or cancel)
     */
    public ExportVqlCsvTask(@Nullable Project project,
                            @NotNull String vql,
                            @NotNull List<String> columns,
                            @NotNull File file,
                            int maxRows,
                            @NotNull Consumer<Integer> onDone,
                            @NotNull Consumer<String> onError,
                            @NotNull Runnable onFinally) {
        super(project, "Exporting VQL Results", true);
        this.vql = vql;
        this.columns = columns;
        this.file = file;
        this.maxRows = maxRows;
        this.onDone = onDone;
        this.onError = onError;
        this.onFinally = onFinally;
    }

    /**
     * Writes the header row, then runs the query and writes every result row page by page until
     * the last page, the row limit, or cancellation. Subquery cells are completed with their
     * remaining pages before they are written. Failures are recorded in {@code errorMessage}
     * for {@link #onSuccess} to report.
     *
     * @param indicator the progress indicator that shows the row count and checks for cancellation
     */
    @Override
    public void run(@NotNull ProgressIndicator indicator) {
        indicator.setIndeterminate(true);

        VaultClient client = toolboxProject.getVaultClient();
        if (client == null) {
            errorMessage = "Not connected to a Vault.";
            return;
        }

        QueryRequest request = client.newRequest(QueryRequest.class);
        try (CSVWriter writer = new CSVWriter(new FileWriter(file))) {
            writer.writeNext(columns.toArray(new String[0]));

            QueryResponse response = request.query(vql);
            while (response != null) {
                if (toolboxProject.handleSessionExpiration(response)) {
                    errorMessage = "Session expired during export.";
                    return;
                }
                if (response.isFailure()) {
                    errorMessage = extractErrorMessage(response);
                    return;
                }

                if (response.getData() != null) {
                    for (QueryResponse.QueryResult row : response.getData()) {
                        if (written >= maxRows) {
                            truncated = true;
                            break;
                        }
                        indicator.checkCanceled();
                        String[] cells = new String[columns.size()];
                        for (int i = 0; i < columns.size(); i++) {
                            Object value = row.get(columns.get(i));
                            if (isSubqueryResult(value)) {
                                value = SubqueryPages.withAllRecords(value, request::queryByPage, indicator);
                            }
                            cells[i] = cellString(value);
                        }
                        writer.writeNext(cells);
                        written++;
                        indicator.setText(written + " rows exported");
                    }
                }

                QueryResponse.ResponseDetails details = response.getResponseDetails();
                String nextPage = details != null ? details.getNextPage() : null;
                if (truncated || nextPage == null) {
                    break;
                }
                response = request.queryByPage(nextPage);
            }
        } catch (ProcessCanceledException cancellation) {
            throw cancellation;
        } catch (Exception exception) {
            errorMessage = exception.getMessage() != null ? exception.getMessage() : exception.toString();
        }
    }

    /**
     * Tells whether the export stopped at the row limit before reaching the last result.
     *
     * @return {@code true} when more rows matched than were written
     */
    public boolean isTruncated() {
        return truncated;
    }

    /**
     * Reports the recorded error message if the export failed, otherwise the number of rows written.
     */
    @Override
    public void onSuccess() {
        if (errorMessage != null) {
            onError.accept(errorMessage);
        } else {
            onDone.accept(written);
        }
    }

    /**
     * Reports an unexpected failure to the error callback, unless it was an expired session that
     * the toolbox project already handled.
     *
     * @param error the failure thrown by {@link #run}
     */
    @Override
    public void onThrowable(@NotNull Throwable error) {
        if (error instanceof Exception && toolboxProject.handleSessionExpiration((Exception) error)) {
            return;
        }
        onError.accept(error.getMessage() != null ? error.getMessage() : error.toString());
    }

    /**
     * Refreshes the toolbox project and then runs the {@code onFinally} callback.
     */
    @Override
    public void onFinished() {
        super.onFinished();
        onFinally.run();
    }

    /**
     * Renders a raw VQL result value as a flat CSV/grid cell string. VQL fields are not
     * all scalars: multi-value fields arrive as lists and relationship subqueries as
     * nested structures, so a plain {@code (String)} cast (e.g. {@code VaultModel.getString})
     * would throw. A subquery result, such as the value of
     * {@code (SELECT id, name__v FROM approved_countries__cr)}, becomes a JSON array of its
     * related records, e.g. {@code [{"id":"V08000000002001","name__v":"CholeCap Canada"}]},
     * without the paging details Vault nests around them. Other nested objects become JSON,
     * lists are joined, and everything else uses {@code String.valueOf}.
     *
     * @param value the raw value from a query result row, may be {@code null}
     * @return the cell text, or an empty string for {@code null}
     */
    public static String cellString(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof String) {
            return (String) value;
        }
        if (isSubqueryResult(value)) {
            return toJson(((Map<?, ?>) value).get("data"));
        }
        if (value instanceof Map<?, ?>) {
            return toJson(value);
        }
        if (value instanceof Iterable<?> iterable) {
            StringBuilder joinedItems = new StringBuilder();
            boolean first = true;
            for (Object item : iterable) {
                if (!first) {
                    joinedItems.append(", ");
                }
                joinedItems.append(cellString(item));
                first = false;
            }
            return joinedItems.toString();
        }
        return String.valueOf(value);
    }

    /**
     * Tells whether a result value is the nested result of a {@code SELECT}-clause subquery:
     * an object holding the related records under {@code data} and their paging details
     * under {@code responseDetails}.
     *
     * @param value the raw value from a query result row, may be {@code null}
     * @return {@code true} for a subquery result
     */
    public static boolean isSubqueryResult(Object value) {
        return value instanceof Map<?, ?> map && map.get("data") instanceof List<?> && map.containsKey("responseDetails");
    }

    /**
     * Writes a nested value as compact JSON, falling back to {@code String.valueOf} if it
     * cannot be serialized.
     *
     * @param value the value to write
     * @return the JSON text
     */
    private static String toJson(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (JsonProcessingException serializationFailure) {
            return String.valueOf(value);
        }
    }

    /**
     * Picks the message to show for a failed query response: the response message, else the
     * first error message, else a generic "Export failed." message.
     *
     * @param response the failed query response
     * @return the error message to show
     */
    private static String extractErrorMessage(QueryResponse response) {
        String message = response.getResponseMessage();
        if ((message == null || message.isEmpty())
                && response.getErrors() != null && !response.getErrors().isEmpty()) {
            message = response.getErrors().get(0).getMessage();
        }
        return (message == null || message.isEmpty()) ? "Export failed." : message;
    }
}
