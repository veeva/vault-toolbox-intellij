package com.veeva.vault.toolbox.intellij.tasks;

import org.junit.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;

/**
 * Tests for how {@link UpdateRecordsTask} splits edits into requests and writes them as CSV.
 */
public class UpdateRecordsTaskTest {

    /** Records with different edited fields go in different requests, so no row sends a blank value. */
    @Test
    public void recordsAreGroupedByEditedFields() {
        List<Map<String, String>> records = List.of(
                record("V01", "name__v", "A"), record("V02", "status__c", "done__c"), record("V03", "name__v", "C"));
        List<List<Map<String, String>>> batches = UpdateRecordsTask.batches(records);
        assertEquals(2, batches.size());
        assertEquals(List.of(records.get(0), records.get(2)), batches.get(0));
        assertEquals(List.of(records.get(1)), batches.get(1));
    }

    /** A group larger than the Vault limit is split into requests of at most 500 records. */
    @Test
    public void largeGroupsAreSplitAtTheVaultLimit() {
        List<Map<String, String>> records = new ArrayList<>();
        for (int index = 0; index < 1201; index++) {
            records.add(record("V" + index, "name__v", "Name " + index));
        }
        List<List<Map<String, String>>> batches = UpdateRecordsTask.batches(records);
        assertEquals(3, batches.size());
        assertEquals(500, batches.get(0).size());
        assertEquals(201, batches.get(2).size());
    }

    /** The CSV puts {@code id} first and quotes values with commas, quotes, and line breaks. */
    @Test
    public void csvQuotesValues() {
        Map<String, String> record = new LinkedHashMap<>();
        record.put("name__v", "Smith, \"Jo\"\nJr");
        record.put("id", "V01");
        assertEquals("\"id\",\"name__v\"\n\"V01\",\"Smith, \"\"Jo\"\"\nJr\"\n", UpdateRecordsTask.toCsv(List.of(record)));
    }

    /**
     * Creates an update holding an id and one edited field.
     *
     * @param id    the record id
     * @param field the edited field
     * @param value the new value
     * @return the update
     */
    private static Map<String, String> record(String id, String field, String value) {
        Map<String, String> record = new LinkedHashMap<>();
        record.put("id", id);
        record.put(field, value);
        return record;
    }
}
