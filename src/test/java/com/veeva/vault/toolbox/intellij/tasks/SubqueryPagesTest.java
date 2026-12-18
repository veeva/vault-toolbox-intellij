package com.veeva.vault.toolbox.intellij.tasks;

import com.veeva.vault.vapil.api.model.response.QueryResponse;
import org.junit.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

/**
 * Tests for {@link SubqueryPages}, which fetches the related records a subquery left on later pages.
 */
public class SubqueryPagesTest {

    /** The next page URL is read from the subquery's paging details. */
    @Test
    public void nextPageIsReadFromResponseDetails() {
        assertEquals("/api/v26.1/query/q1?pageoffset=250", SubqueryPages.nextPage(subquery("/api/v26.1/query/q1?pageoffset=250", "V01")));
        assertNull(SubqueryPages.nextPage(subquery(null, "V01")));
        assertNull(SubqueryPages.nextPage("text"));
    }

    /** A complete subquery is returned as it is, without fetching anything. */
    @Test
    public void completeSubqueryIsUnchanged() {
        Object complete = subquery(null, "V01");
        assertSame(complete, SubqueryPages.withAllRecords(complete, url -> {
            throw new AssertionError("no page should be fetched");
        }, null));
    }

    /** Later pages are followed until none is left, and their records are appended in order. */
    @Test
    public void laterPagesAreAppended() {
        Map<String, QueryResponse> pages = new HashMap<>();
        pages.put("page2", page("page3", "V02"));
        pages.put("page3", page(null, "V03"));
        Object complete = SubqueryPages.withAllRecords(subquery("page2", "V01"), pages::get, null);
        List<?> data = (List<?>) ((Map<?, ?>) complete).get("data");
        List<Object> ids = new ArrayList<>();
        for (Object record : data) {
            ids.add(((Map<?, ?>) record).get("id"));
        }
        assertEquals(List.of("V01", "V02", "V03"), ids);
        assertNull(SubqueryPages.nextPage(complete));
    }

    /**
     * Builds a raw subquery value as it appears in a result row.
     *
     * @param nextPage the next page URL, or {@code null}
     * @param id       the id of its one related record
     * @return the subquery value
     */
    private static Map<String, Object> subquery(String nextPage, String id) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("size", 1);
        if (nextPage != null) {
            details.put("next_page", nextPage);
        }
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("responseDetails", details);
        value.put("data", new ArrayList<>(List.of(Map.of("id", id))));
        return value;
    }

    /**
     * Builds one fetched page of related records.
     *
     * @param nextPage the next page URL, or {@code null} for the last page
     * @param id       the id of its one record
     * @return the page response
     */
    private static QueryResponse page(String nextPage, String id) {
        QueryResponse response = new QueryResponse();
        QueryResponse.QueryResult record = new QueryResponse.QueryResult();
        record.set("id", id);
        response.setData(List.of(record));
        QueryResponse.ResponseDetails details = response.new ResponseDetails();
        details.setNextPage(nextPage);
        response.setResponseDetails(details);
        return response;
    }
}
