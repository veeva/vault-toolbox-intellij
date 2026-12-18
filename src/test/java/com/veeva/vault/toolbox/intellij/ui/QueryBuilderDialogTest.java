package com.veeva.vault.toolbox.intellij.ui;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Tests for the Query Builder rules behind filter groups, {@code IN} subqueries,
 * {@code CONTAINS} value lists, {@code BETWEEN}, the checks Vault would otherwise reject,
 * and quoting values as VQL literals.
 */
public class QueryBuilderDialogTest {

    /** Groups that open and close in order are balanced, including nested ones. */
    @Test
    public void matchingGroupsAreBalanced() {
        assertTrue(QueryBuilderDialog.groupsBalanced(List.of("", "(", ""), List.of("", "", ")")));
        assertTrue(QueryBuilderDialog.groupsBalanced(List.of("((", "", ""), List.of("", ")", ")")));
        assertTrue(QueryBuilderDialog.groupsBalanced(List.of(), List.of()));
    }

    /** A group left open, or closed before it opens, is rejected. */
    @Test
    public void unmatchedGroupsAreRejected() {
        assertFalse(QueryBuilderDialog.groupsBalanced(List.of("(", ""), List.of("", "")));
        assertFalse(QueryBuilderDialog.groupsBalanced(List.of("", "("), List.of(")", "")));
    }

    /** A subquery becomes {@code IN}, kept as written instead of being quoted. */
    @Test
    public void subqueryBecomesIn() {
        assertEquals("id IN (SELECT id FROM approved_countries__cr WHERE name__v = 'USA')",
                QueryBuilderDialog.membershipCondition("id",
                        "SELECT id FROM approved_countries__cr WHERE name__v = 'USA'", "ID"));
        assertEquals("id IN (select id from approved_countries__cr)",
                QueryBuilderDialog.membershipCondition("id", "(select id from approved_countries__cr)", "ID"));
    }

    /** A list of values becomes {@code CONTAINS}, since VQL only allows {@code IN} with a subquery. */
    @Test
    public void valueListBecomesContains() {
        assertEquals("name__v CONTAINS ('a__c', 'b__c')",
                QueryBuilderDialog.membershipCondition("name__v", "a__c, b__c", "String"));
        assertEquals("name__v CONTAINS ('a__c', 'b__c')",
                QueryBuilderDialog.membershipCondition("name__v", "(a__c, b__c)", "String"));
        assertEquals("count__c CONTAINS (1, 2)", QueryBuilderDialog.membershipCondition("count__c", "1, 2", "Number"));
    }

    /** A comma inside a quoted item does not split it, and grouped values keep their parentheses. */
    @Test
    public void containsKeepsQuotedCommasAndInnerParentheses() {
        assertEquals("name__v CONTAINS ('Smith, John', 'Doe')",
                QueryBuilderDialog.membershipCondition("name__v", "'Smith, John', 'Doe'", "String"));
        assertEquals("name__v CONTAINS ('(a)', '(b)')",
                QueryBuilderDialog.membershipCondition("name__v", "(a), (b)", "String"));
    }

    /** {@code BETWEEN} takes two values separated by a comma or {@code AND}, quoted for the type. */
    @Test
    public void betweenTakesTwoValues() {
        assertEquals("1 AND 10", QueryBuilderDialog.betweenValues("1, 10", "Number"));
        assertEquals("'2024-01-01' AND '2024-12-31'",
                QueryBuilderDialog.betweenValues("2024-01-01 and 2024-12-31", "Date"));
        assertEquals("'a, b' AND 'c'", QueryBuilderDialog.betweenValues("'a, b', c", "String"));
        assertNull(QueryBuilderDialog.betweenBounds("1"));
        assertNull(QueryBuilderDialog.betweenBounds("1, 2, 3"));
        assertNull(QueryBuilderDialog.betweenBounds(", 2"));
    }

    /** A leading {@code %} is caught before Vault rejects it, but an escaped one is allowed. */
    @Test
    public void leadingWildcardIsDetected() {
        assertTrue(QueryBuilderDialog.startsWithWildcard("%abc"));
        assertTrue(QueryBuilderDialog.startsWithWildcard("'%abc'"));
        assertFalse(QueryBuilderDialog.startsWithWildcard("abc%"));
        assertFalse(QueryBuilderDialog.startsWithWildcard("\\%abc"));
    }

    /** Subqueries and lookup relationships count once each toward the relationship limit. */
    @Test
    public void relationshipsAreCountedOncePerName() {
        assertEquals(3, QueryBuilderDialog.relationshipCount(
                List.of("id", "country__cr.name__v", "country__cr.code__c", "product__cr.name__v"),
                List.of("approved_countries__cr")));
        assertEquals(0, QueryBuilderDialog.relationshipCount(List.of("id", "name__v"), List.of()));
    }

    /** A complete literal is kept, and a quote inside a value is escaped once. */
    @Test
    public void quoteEscapesInnerQuotesOnce() {
        assertEquals("'Tom\\'s'", QueryBuilderDialog.quote("Tom's", "String"));
        assertEquals("'Tom\\'s'", QueryBuilderDialog.quote("'Tom's'", "String"));
        assertEquals("'Tom\\'s'", QueryBuilderDialog.quote("'Tom\\'s'", "String"));
        assertEquals("'Tom\\'s'", QueryBuilderDialog.quote("Tom\\'s", "String"));
        assertEquals("'\\''", QueryBuilderDialog.quote("'", "String"));
        assertEquals("'ends\\\\'", QueryBuilderDialog.quote("ends\\", "String"));
    }

    /** Numbers and booleans stay unquoted. */
    @Test
    public void quoteLeavesNumbersAndBooleans() {
        assertEquals("42", QueryBuilderDialog.quote("42", "Number"));
        assertEquals("true", QueryBuilderDialog.quote("TRUE", "Boolean"));
        assertEquals("''", QueryBuilderDialog.quote("  ", "String"));
    }

    /** Escapes VQL understands are kept; a stray backslash is doubled so Vault accepts it. */
    @Test
    public void escapesFollowVqlRules() {
        assertEquals("Tom''s", QueryBuilderDialog.escapeQuotes("Tom''s"));
        assertEquals("100\\%", QueryBuilderDialog.escapeQuotes("100\\%"));
        assertEquals("C:\\\\data", QueryBuilderDialog.escapeQuotes("C:\\data"));
        assertEquals("'Tom''s'", QueryBuilderDialog.quote("'Tom''s'", "String"));
    }
}
