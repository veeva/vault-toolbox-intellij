package com.veeva.vault.toolbox.intellij.metadata;

import com.veeva.vault.toolbox.intellij.metadata.model.RelationshipMeta;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Tests for {@link RelationshipDirection}, which decides whether a relationship is read with
 * a lookup or a subquery.
 */
public class RelationshipDirectionTest {

    /** Parent and outbound references are lookups; child and inbound references are subqueries. */
    @Test
    public void relationshipTypeDecidesLookupOrSubquery() {
        assertTrue(RelationshipDirection.isOutbound(relationship("parent")));
        assertTrue(RelationshipDirection.isOutbound(relationship("reference_outbound")));
        assertFalse(RelationshipDirection.isOutbound(relationship("reference_inbound")));
        assertTrue(RelationshipDirection.isInbound(relationship("child")));
        assertTrue(RelationshipDirection.isInbound(relationship("Reference_Inbound")));
        assertFalse(RelationshipDirection.isInbound(relationship("parent")));
        assertFalse(RelationshipDirection.isInbound(relationship(null)));
    }

    /**
     * Creates a relationship of the given type.
     *
     * @param type the relationship type, may be {@code null}
     * @return the relationship
     */
    private static RelationshipMeta relationship(String type) {
        RelationshipMeta relationship = new RelationshipMeta();
        relationship.setName("approved_countries__cr");
        relationship.setType(type);
        return relationship;
    }
}
