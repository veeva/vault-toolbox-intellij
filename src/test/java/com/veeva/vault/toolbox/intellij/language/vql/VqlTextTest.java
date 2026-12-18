package com.veeva.vault.toolbox.intellij.language.vql;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Tests for {@link VqlText}: string literals with escaped quotes, top-level splitting,
 * the queried object, and the subqueries around a caret.
 */
public class VqlTextTest {

    /** A subquery in the field list does not hide the object the query reads from. */
    @Test
    public void objectInFromSkipsSelectSubquery() {
        assertEquals("product__v", VqlText.objectInFrom(
                "SELECT id, (SELECT id, name__v FROM approved_countries__cr) FROM product__v"));
    }

    /** A subquery in the {@code WHERE} clause does not change the queried object either. */
    @Test
    public void objectInFromIgnoresWhereSubquery() {
        assertEquals("product__v", VqlText.objectInFrom(
                "SELECT id FROM product__v WHERE id IN (SELECT id FROM approved_countries__cr)"));
    }

    /** The word {@code from} inside a string literal, including after an escaped quote, is not a clause. */
    @Test
    public void objectInFromIgnoresStringLiterals() {
        assertEquals("product__v", VqlText.objectInFrom(
                "SELECT id, (SELECT id FROM notes__cr WHERE text__c = 'it\\'s from (here') FROM product__v"));
    }

    /** Without a top-level {@code FROM} there is no queried object. */
    @Test
    public void objectInFromWithoutFromIsNull() {
        assertNull(VqlText.objectInFrom("SELECT id"));
        assertNull(VqlText.objectInFrom(null));
    }

    /** An escaped quote does not end a literal, and an unclosed literal runs to the end. */
    @Test
    public void stringLiteralEndHonoursEscapes() {
        String text = "'Tom\\'s' AND x";
        assertEquals(8, VqlText.endOfStringLiteral(text, 0));
        assertEquals(5, VqlText.endOfStringLiteral("'open", 0));
        assertEquals(3, VqlText.endOfStringLiteral("'open", 0, 3));
    }

    /** Only text that is exactly one closed literal counts as a literal. */
    @Test
    public void isStringLiteralNeedsOneClosedLiteral() {
        assertTrue(VqlText.isStringLiteral("'Tom\\'s'"));
        assertTrue(VqlText.isStringLiteral("''"));
        assertFalse(VqlText.isStringLiteral("'Tom's'"));
        assertFalse(VqlText.isStringLiteral("'"));
        assertFalse(VqlText.isStringLiteral("'abc\\'"));
        assertFalse(VqlText.isStringLiteral("'a' OR 'b'"));
    }

    /** Commas inside parentheses or literals do not split. */
    @Test
    public void splitTopLevelSkipsNestedCommas() {
        assertEquals(List.of("id", " (SELECT id, name__v FROM r__cr)", " 'a, \\'b'"),
                VqlText.splitTopLevel("id, (SELECT id, name__v FROM r__cr), 'a, \\'b'", ','));
    }

    /** The matching parenthesis skips nested groups and parentheses inside literals. */
    @Test
    public void matchingCloseParenthesisSkipsNestingAndLiterals() {
        assertEquals(12, VqlText.matchingCloseParenthesis("(a ( ')' ) b)", 0));
        assertEquals(-1, VqlText.matchingCloseParenthesis("(a (b)", 0));
    }

    /** {@code SELECT} must be a whole word at the start. */
    @Test
    public void startsWithSelectNeedsWholeWord() {
        assertTrue(VqlText.startsWithSelect("  select id"));
        assertTrue(VqlText.startsWithSelect("SELECT"));
        assertFalse(VqlText.startsWithSelect("selected__c = 1"));
        assertFalse(VqlText.startsWithSelect("a, b"));
    }

    /** Only subqueries around the caret are listed, outermost first; groups and value lists are not. */
    @Test
    public void enclosingSubqueriesListsOnlySubqueriesAroundCaret() {
        String vql = "SELECT id, (SELECT na FROM approved_countries__cr) FROM product__v WHERE (a = 1 OR b IN ('x'))";
        int insideSubquery = vql.indexOf("na ");
        List<String> subqueries = VqlText.enclosingSubqueries(vql, insideSubquery);
        assertEquals(1, subqueries.size());
        assertEquals("approved_countries__cr", VqlText.objectInFrom(subqueries.get(0)));
        assertTrue(VqlText.enclosingSubqueries(vql, vql.indexOf("OR b")).isEmpty());
        assertTrue(VqlText.enclosingSubqueries(vql, vql.indexOf("'x'") + 1).isEmpty());
        assertTrue(VqlText.enclosingSubqueries(vql, vql.indexOf("FROM product")).isEmpty());
    }

    /** A subquery still being typed, with no closing parenthesis yet, is found. */
    @Test
    public void enclosingSubqueriesFindsUnclosedSubquery() {
        String vql = "SELECT id, (SELECT  FROM approved_countries__cr";
        List<String> subqueries = VqlText.enclosingSubqueries(vql, vql.indexOf("  FROM") + 1);
        assertEquals(1, subqueries.size());
        assertEquals("approved_countries__cr", VqlText.objectInFrom(subqueries.get(0)));
    }

    /** Target options after {@code FROM} are skipped, so the real target is found. */
    @Test
    public void objectInFromSkipsTargetOptions() {
        assertEquals("documents", VqlText.objectInFrom("SELECT LATESTVERSION id FROM ALLVERSIONS documents"));
        assertEquals("product__v", VqlText.objectInFrom("SELECT id FROM favorites product__v"));
        assertEquals("documents", VqlText.objectInFrom("SELECT id FROM RECENT documents"));
    }

    /** Vault objects have a namespace suffix; documents and other targets do not. */
    @Test
    public void vaultObjectsHaveNamespaceSuffix() {
        assertTrue(VqlText.isVaultObject("product__v"));
        assertTrue(VqlText.isVaultObject("user__sys"));
        assertTrue(VqlText.isVaultObject("my_object__c"));
        assertFalse(VqlText.isVaultObject("documents"));
        assertFalse(VqlText.isVaultObject("users"));
        assertFalse(VqlText.isVaultObject("__v"));
        assertFalse(VqlText.isVaultObject(null));
        assertTrue(VqlText.isDocumentTarget("documents"));
        assertTrue(VqlText.isDocumentTarget("binders"));
        assertFalse(VqlText.isDocumentTarget("product__v"));
    }

    /** A doubled quote is an escaped quote, so it does not end the literal. */
    @Test
    public void doubledQuoteDoesNotEndLiteral() {
        assertTrue(VqlText.isStringLiteral("'Tom''s'"));
        assertTrue(VqlText.isStringLiteral("''"));
        assertEquals("product__v", VqlText.objectInFrom(
                "SELECT id, (SELECT id FROM notes__cr WHERE text__c = 'it''s from (here') FROM product__v"));
        assertEquals(List.of("'a,''b'", " c"), VqlText.splitTopLevel("'a,''b', c", ','));
    }
}
