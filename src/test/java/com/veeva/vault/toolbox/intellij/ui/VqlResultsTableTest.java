package com.veeva.vault.toolbox.intellij.ui;

import com.veeva.vault.vapil.api.model.metadata.VaultObjectField;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Tests for {@link VqlResultsTable}: record links per query target, the row range text,
 * and which described fields stay read-only.
 */
public class VqlResultsTableTest {

    /** Object records open their record page; documents open Doc Info, at the version when known. */
    @Test
    public void recordPathDependsOnTarget() {
        assertEquals("/ui/#object/product__v/00P000000000101",
                VqlResultsTable.recordPath("product__v", "00P000000000101", null, null));
        assertEquals("/ui/#doc_info/534", VqlResultsTable.recordPath("documents", "534", null, null));
        assertEquals("/ui/#doc_info/534/1/0", VqlResultsTable.recordPath("documents", "534", "1", "0"));
        assertNull(VqlResultsTable.recordPath("users", "61", null, null));
        assertNull(VqlResultsTable.recordPath("product__v", null, null, null));
    }

    /** A partial page shows its range and the total; a complete one shows just the count. */
    @Test
    public void rangeTextShowsTotalForPartialPages() {
        assertEquals("1,001–2,000 of 5,432", VqlResultsTable.rangeText(1001, 1000, 5432));
        assertEquals("12 rows", VqlResultsTable.rangeText(1, 12, 12));
        assertEquals("1 row", VqlResultsTable.rangeText(1, 1, null));
    }

    /** Long text, rich text, multi-value, and not editable fields are read-only. */
    @Test
    public void truncatedOrFlattenedFieldsAreReadOnly() {
        assertTrue(VqlResultsTable.isReadOnlyField(field("LongText", null, null)));
        assertTrue(VqlResultsTable.isReadOnlyField(field("RichText", null, null)));
        assertTrue(VqlResultsTable.isReadOnlyField(field("Picklist", true, null)));
        assertTrue(VqlResultsTable.isReadOnlyField(field("String", null, false)));
        assertFalse(VqlResultsTable.isReadOnlyField(field("String", false, true)));
        assertFalse(VqlResultsTable.isReadOnlyField(null));
    }

    /** The header tooltip gives the label and type, and says when the field is read-only. */
    @Test
    public void headerTooltipDescribesField() {
        VaultObjectField name = field("String", null, null);
        name.setLabel("Name");
        assertEquals("Name (String)", VqlResultsTable.headerTooltip("name__v", name));
        assertEquals("description__c (LongText), read-only",
                VqlResultsTable.headerTooltip("description__c", field("LongText", null, null)));
        assertEquals("name__v", VqlResultsTable.headerTooltip("name__v", null));
    }

    /**
     * Creates a described field.
     *
     * @param type       the field type
     * @param multiValue whether the field holds several values, or {@code null}
     * @param editable   whether Vault says the field is editable, or {@code null}
     * @return the field description
     */
    private static VaultObjectField field(String type, Boolean multiValue, Boolean editable) {
        VaultObjectField field = new VaultObjectField();
        field.setType(type);
        field.setMultiValue(multiValue);
        field.setEditable(editable);
        return field;
    }
}
