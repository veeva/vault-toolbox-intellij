package com.veeva.vault.toolbox.intellij.language.vql;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * Tests for {@link VqlFormatter}, with escaped quotes in values, subqueries, and grouped
 * conditions.
 */
public class VqlFormatterTest {

    /** A value with an escaped quote keeps its words and spacing exactly as typed. */
    @Test
    public void escapedQuoteValueIsUnchanged() {
        assertEquals("SELECT\n    id\nFROM product__v\nWHERE name__v = 'Tom\\'s  and   jerry'\n    AND status__v = 'active__v'",
                VqlFormatter.format("select id from product__v where name__v = 'Tom\\'s  and   jerry' and status__v = 'active__v'"));
    }

    /** A subquery stays on one line as a single field, with its keywords upper-cased. */
    @Test
    public void subqueryStaysInlineWithUpperCaseKeywords() {
        assertEquals("SELECT\n    id,\n    (SELECT id, name__v FROM approved_countries__cr WHERE name__v != 'a, b')\nFROM product__v",
                VqlFormatter.format("select id, (select id, name__v from approved_countries__cr where name__v != 'a, b') from product__v"));
    }

    /** A group of conditions is one condition at the top level, so its OR is not broken out. */
    @Test
    public void groupedConditionsStayTogether() {
        assertEquals("SELECT\n    id\nFROM product__v\nWHERE status__v = 'active__v'\n    AND (name__v LIKE 'A%' OR name__v LIKE 'B%')",
                VqlFormatter.format("SELECT id FROM product__v WHERE status__v = 'active__v' AND (name__v like 'A%' or name__v like 'B%')"));
    }

    /** A subquery in the {@code WHERE} clause does not start new clauses. */
    @Test
    public void whereSubqueryDoesNotSplitClauses() {
        assertEquals("SELECT\n    id\nFROM product__v\nWHERE id IN (SELECT id FROM approved_countries__cr)\nLIMIT 10",
                VqlFormatter.format("SELECT id FROM product__v WHERE id in (select id from approved_countries__cr) limit 10"));
    }

    /** A {@code SHOW} statement keeps its first words instead of losing them. */
    @Test
    public void showStatementIsKept() {
        assertEquals("SHOW FIELDS\nFROM product__v LIKE 'a%'", VqlFormatter.format("show fields from product__v like 'a%'"));
        assertEquals("SHOW TARGETS LIKE '%workflow%'", VqlFormatter.format("show targets like '%workflow%'"));
    }

    /** {@code PAGEOFFSET} starts its own line like {@code PAGESIZE}. */
    @Test
    public void pageOffsetIsAClause() {
        assertEquals("SELECT\n    id\nFROM product__v\nPAGESIZE 10\nPAGEOFFSET 20",
                VqlFormatter.format("select id from product__v pagesize 10 pageoffset 20"));
    }

    /** Version options and functions are upper-cased like keywords. */
    @Test
    public void optionsAndFunctionsAreUpperCased() {
        assertEquals("SELECT\n    LATESTVERSION id,\n    TONAME(type__v)\nFROM ALLVERSIONS documents",
                VqlFormatter.format("select latestversion id, toname(type__v) from allversions documents"));
    }
}
