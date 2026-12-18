package com.veeva.vault.toolbox.intellij.ui;

import com.veeva.vault.toolbox.intellij.settings.AppSettings;
import com.veeva.vault.vapil.api.model.response.QueryResponse;
import com.veeva.vault.vapil.api.model.response.VaultResponse;
import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Tests for {@link VqlConsolePanel}: naming the result columns, turning grid edits into
 * record updates, describing warnings and empty pages, and the saved query rules.
 */
public class VqlConsolePanelTest {

    /** A subquery column is named after its relationship, where Vault nests the related records. */
    @Test
    public void selectSubqueryIsNamedAfterItsRelationship() {
        assertEquals(List.of("id", "name__v", "approved_countries__cr"), VqlConsolePanel.parseSelectColumns(
                "SELECT id, name__v, (SELECT id, name__v FROM approved_countries__cr) FROM product__v"));
    }

    /** A relationship lookup keeps its dotted name, which is the key Vault returns. */
    @Test
    public void lookupKeepsItsDottedName() {
        assertEquals(List.of("name__v", "country__cr.name__v"),
                VqlConsolePanel.parseSelectColumns("SELECT name__v, country__cr.name__v FROM approved_country__c"));
    }

    /** Functions still fall back to the keys Vault returned. */
    @Test
    public void functionsFallBackToRowKeys() {
        assertNull(VqlConsolePanel.parseSelectColumns("SELECT LONGTEXT(description__c) FROM product__v"));
    }

    /** A column typed in another case is matched to the key Vault returned, so its values show. */
    @Test
    public void parsedColumnsMatchReturnedKeysRegardlessOfCase() {
        QueryResponse.QueryResult row = new QueryResponse.QueryResult();
        row.set("id", "00P000000000101");
        row.set("approved_countries__cr", null);
        assertEquals(List.of("id", "approved_countries__cr"), VqlConsolePanel.deriveColumns(
                "SELECT ID, (SELECT id FROM Approved_Countries__cr) FROM product__v", List.of(row)));
    }

    /** {@code LATESTVERSION} before the fields is an option, not part of the first column. */
    @Test
    public void latestVersionIsNotAColumn() {
        assertEquals(List.of("id", "name__v"),
                VqlConsolePanel.parseSelectColumns("SELECT LATESTVERSION id, name__v FROM ALLVERSIONS documents"));
    }

    /** Each update carries the row's id and only the fields edited in that row. */
    @Test
    public void recordUpdatesHoldOnlyEditedFields() {
        QueryResponse.QueryResult first = new QueryResponse.QueryResult();
        first.set("id", "V01");
        first.set("description__c", "a long text cut to 250 characters");
        QueryResponse.QueryResult second = new QueryResponse.QueryResult();
        second.set("id", "V02");
        Map<Integer, Map<String, String>> edits = new LinkedHashMap<>();
        edits.put(0, Map.of("name__v", "First"));
        edits.put(1, Map.of("status__c", "done__c"));
        List<Map<String, String>> updates = VqlConsolePanel.recordUpdates(edits, List.of(first, second));
        assertEquals(List.of(Map.of("id", "V01", "name__v", "First"), Map.of("id", "V02", "status__c", "done__c")), updates);
    }

    /** Warnings join into one line; a response without warnings has none. */
    @Test
    public void warningsJoinIntoOneLine() {
        QueryResponse response = new QueryResponse();
        assertNull(VqlConsolePanel.warningText(response));
        VaultResponse.APIResponseWarning duplicate = new VaultResponse.APIResponseWarning();
        duplicate.setType("DUPLICATE_QUERY");
        duplicate.setMessage("This query ran recently.");
        VaultResponse.APIResponseWarning typeOnly = new VaultResponse.APIResponseWarning();
        typeOnly.setType("UNFILTERED_QUERY");
        response.setWarnings(List.of(duplicate, typeOnly));
        assertEquals("This query ran recently. UNFILTERED_QUERY", VqlConsolePanel.warningText(response));
    }

    /** An empty page gives the total when the query matched rows, as with {@code PAGESIZE 0}. */
    @Test
    public void emptyPageGivesTotal() {
        assertEquals("No rows returned", VqlConsolePanel.emptyResultsText(null));
        assertEquals("No rows returned", VqlConsolePanel.emptyResultsText(0));
        assertEquals("No rows on this page, 146,301 rows in total", VqlConsolePanel.emptyResultsText(146301));
    }

    /** Saved queries are found ignoring case, and only one opens on start. */
    @Test
    public void savedQueryLookupAndOpenOnStart() {
        AppSettings.SavedVqlQuery products = new AppSettings.SavedVqlQuery("Products", "SELECT id FROM product__v");
        AppSettings.SavedVqlQuery users = new AppSettings.SavedVqlQuery("Users", "SELECT id FROM user__sys");
        List<AppSettings.SavedVqlQuery> queries = List.of(products, users);
        assertEquals(users, VqlConsolePanel.findSavedQuery(queries, " users "));
        assertNull(VqlConsolePanel.findSavedQuery(queries, "Documents"));
        VqlConsolePanel.setOpenOnStart(queries, "products");
        assertTrue(products.openOnStart);
        assertFalse(users.openOnStart);
        VqlConsolePanel.setOpenOnStart(queries, null);
        assertFalse(products.openOnStart);
    }
}
