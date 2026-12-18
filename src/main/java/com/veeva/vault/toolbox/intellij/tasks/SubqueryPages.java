package com.veeva.vault.toolbox.intellij.tasks;

import com.intellij.openapi.progress.ProgressIndicator;
import com.veeva.vault.vapil.api.model.response.QueryResponse;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Fetches the related records a {@code SELECT}-clause subquery did not return on its first
 * page. Vault returns at most 250 related records per subquery per row and nests a
 * {@code next_page} URL in the subquery's {@code responseDetails} when there are more; this
 * class follows those URLs through VAPIL's {@code QueryRequest.queryByPage}.
 */
public final class SubqueryPages {

    /** The key Vault nests the next page URL under in a subquery's {@code responseDetails}. */
    private static final String NEXT_PAGE = "next_page";

    /**
     * Prevents instantiation of this static utility.
     */
    private SubqueryPages() {
    }

    /**
     * Reads the next page URL of a raw subquery value, as found in a result row.
     *
     * @param subqueryValue the subquery value: a map holding {@code responseDetails} and {@code data}
     * @return the next page URL, or {@code null} when the subquery returned all its records
     */
    public static String nextPage(Object subqueryValue) {
        if (!(subqueryValue instanceof Map<?, ?> subquery)
                || !(subquery.get("responseDetails") instanceof Map<?, ?> details)) {
            return null;
        }
        Object next = details.get(NEXT_PAGE);
        return next instanceof String url && !url.isEmpty() ? url : null;
    }

    /**
     * Fetches every page after the first, following {@code next_page} until there is none.
     *
     * @param nextPage   the first page URL to fetch
     * @param pageLoader fetches one page by URL, such as {@code QueryRequest::queryByPage}
     * @param indicator  the progress indicator to check for cancellation, or {@code null}
     * @return the records of the fetched pages, in order, as field maps
     * @throws IllegalStateException when Vault fails to return a page
     */
    public static List<Map<String, Object>> remainingRecords(String nextPage, Function<String, QueryResponse> pageLoader,
                                                             ProgressIndicator indicator) {
        List<Map<String, Object>> records = new ArrayList<>();
        String url = nextPage;
        while (url != null) {
            if (indicator != null) {
                indicator.checkCanceled();
            }
            QueryResponse page = pageLoader.apply(url);
            if (page == null || page.isFailure()) {
                throw new IllegalStateException(page == null ? "No response received from Vault."
                        : RunVqlQueryTask.extractErrorMessage(page));
            }
            if (page.getData() != null) {
                for (QueryResponse.QueryResult record : page.getData()) {
                    records.add(record.toMap());
                }
            }
            QueryResponse.ResponseDetails details = page.getResponseDetails();
            url = details != null && details.hasNextPage() ? details.getNextPage() : null;
        }
        return records;
    }

    /**
     * Returns a copy of a raw subquery value that holds every related record: its first page
     * plus all later pages, with the paging URLs removed since nothing is left to fetch.
     *
     * @param subqueryValue the subquery value from a result row
     * @param pageLoader    fetches one page by URL
     * @param indicator     the progress indicator to check for cancellation, or {@code null}
     * @return the complete subquery value, or the value itself when it was already complete
     */
    public static Object withAllRecords(Object subqueryValue, Function<String, QueryResponse> pageLoader,
                                        ProgressIndicator indicator) {
        String next = nextPage(subqueryValue);
        if (next == null) {
            return subqueryValue;
        }
        Map<?, ?> subquery = (Map<?, ?>) subqueryValue;
        List<Object> data = new ArrayList<>();
        if (subquery.get("data") instanceof List<?> firstPage) {
            data.addAll(firstPage);
        }
        data.addAll(remainingRecords(next, pageLoader, indicator));
        Map<String, Object> details = new LinkedHashMap<>();
        if (subquery.get("responseDetails") instanceof Map<?, ?> original) {
            for (Map.Entry<?, ?> entry : original.entrySet()) {
                details.put(String.valueOf(entry.getKey()), entry.getValue());
            }
        }
        details.remove(NEXT_PAGE);
        details.remove("previous_page");
        details.put("size", data.size());
        Map<String, Object> complete = new LinkedHashMap<>();
        complete.put("responseDetails", details);
        complete.put("data", data);
        return complete;
    }
}
