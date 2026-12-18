package com.veeva.vault.toolbox.intellij.language.vql;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/**
 * Tests for how {@link VqlCompletionContributor} reads the relationship lookup before a dot.
 */
public class VqlCompletionContributorTest {

    /** A single relationship and a chain of relationships are both read in order. */
    @Test
    public void relationshipPathReadsChain() {
        String single = "SELECT country__cr.";
        assertEquals(List.of("country__cr"), VqlCompletionContributor.relationshipPath(single, single.length() - 1));
        String chain = "SELECT product__cr.country__cr.";
        assertEquals(List.of("product__cr", "country__cr"),
                VqlCompletionContributor.relationshipPath(chain, chain.length() - 1));
    }

    /** A dot that does not follow a name is not a lookup. */
    @Test
    public void relationshipPathWithoutNameIsNull() {
        String text = "SELECT (.";
        assertNull(VqlCompletionContributor.relationshipPath(text, text.length() - 1));
    }
}
