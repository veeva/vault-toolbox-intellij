package com.veeva.vault.toolbox.intellij.metadata;

import com.veeva.vault.toolbox.intellij.metadata.model.RelationshipMeta;

import java.util.Set;

/**
 * Decides how VQL reaches the records on the other side of a relationship. An outbound
 * relationship points to one record, so its fields are read with a lookup such as
 * {@code country__cr.name__v}. An inbound relationship points to many records, so it is
 * read with a subquery such as {@code (SELECT id FROM approved_countries__cr)} and is
 * what a subquery's {@code FROM} names.
 */
public final class RelationshipDirection {

    /** Relationship types that point to one record. */
    private static final Set<String> OUTBOUND_TYPES = Set.of("parent", "reference", "reference_outbound");

    /** Relationship types that point to many records. */
    private static final Set<String> INBOUND_TYPES = Set.of("child", "reference_inbound");

    /**
     * Prevents instantiation of this static utility.
     */
    private RelationshipDirection() {
    }

    /**
     * Tells whether a relationship points to a single record, so its fields can be selected
     * with a lookup.
     *
     * @param relationship the relationship to check
     * @return {@code true} for parent and outbound reference relationships
     */
    public static boolean isOutbound(RelationshipMeta relationship) {
        return relationship.getType() != null && OUTBOUND_TYPES.contains(relationship.getType().toLowerCase());
    }

    /**
     * Tells whether a relationship points to many records, so it is selected with a subquery.
     *
     * @param relationship the relationship to check
     * @return {@code true} for child and inbound reference relationships
     */
    public static boolean isInbound(RelationshipMeta relationship) {
        return relationship.getType() != null && INBOUND_TYPES.contains(relationship.getType().toLowerCase());
    }
}
