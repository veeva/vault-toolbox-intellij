package com.veeva.vault.toolbox.intellij.tasks;

import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Tests for {@link ExportVqlCsvTask#cellString}, which turns VQL result values, including
 * subquery results, into grid and CSV cell text.
 */
public class ExportVqlCsvTaskTest {

    /** A subquery result shows its related records as JSON, without Vault's paging details. */
    @Test
    public void subqueryResultBecomesJsonArrayOfRecords() {
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("id", "V08000000002001");
        record.put("name__v", "CholeCap Canada");
        Map<String, Object> subquery = subqueryResult(List.of(record));

        assertTrue(ExportVqlCsvTask.isSubqueryResult(subquery));
        assertEquals("[{\"id\":\"V08000000002001\",\"name__v\":\"CholeCap Canada\"}]",
                ExportVqlCsvTask.cellString(subquery));
    }

    /** A parent row without related records shows an empty array. */
    @Test
    public void emptySubqueryResultBecomesEmptyArray() {
        assertEquals("[]", ExportVqlCsvTask.cellString(subqueryResult(List.of())));
    }

    /** Scalars and multi-value lists keep their existing text. */
    @Test
    public void scalarsAndListsAreUnchanged() {
        assertEquals("", ExportVqlCsvTask.cellString(null));
        assertEquals("WonderDrug", ExportVqlCsvTask.cellString("WonderDrug"));
        assertEquals("a__c, b__c", ExportVqlCsvTask.cellString(List.of("a__c", "b__c")));
        assertFalse(ExportVqlCsvTask.isSubqueryResult(List.of("a__c")));
    }

    /**
     * Builds a subquery result shaped like Vault's nested response.
     *
     * @param records the related records
     * @return the nested result with paging details and records
     */
    private static Map<String, Object> subqueryResult(List<Map<String, Object>> records) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("size", records.size());
        details.put("total", records.size());
        Map<String, Object> subquery = new LinkedHashMap<>();
        subquery.put("responseDetails", details);
        subquery.put("data", records);
        return subquery;
    }
}
