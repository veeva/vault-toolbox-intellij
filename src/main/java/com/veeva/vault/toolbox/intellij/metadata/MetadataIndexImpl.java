package com.veeva.vault.toolbox.intellij.metadata;

import com.veeva.vault.toolbox.intellij.metadata.model.AttributeMeta;
import com.veeva.vault.toolbox.intellij.metadata.model.ComponentTypeMeta;
import com.veeva.vault.toolbox.intellij.metadata.model.FieldMeta;
import com.veeva.vault.toolbox.intellij.metadata.model.ObjectMeta;
import com.veeva.vault.toolbox.intellij.metadata.model.PicklistMeta;
import com.veeva.vault.toolbox.intellij.metadata.model.PicklistValueMeta;
import com.veeva.vault.toolbox.intellij.metadata.model.RelationshipMeta;
import com.veeva.vault.toolbox.intellij.metadata.model.VaultMetadata;

import java.util.Collection;
import java.util.Collections;
import java.util.Map;

/**
 * Immutable {@link MetadataIndex} backed by a {@link VaultMetadata} snapshot. Instances are
 * created on a background thread and published via a single volatile reference in
 * {@link MetadataService}; readers never mutate them.
 *
 * <p>Existence checks are keyed by name with O(1) map lookups. When the backing snapshot is
 * absent (the {@link #EMPTY} sentinel) every existence check returns
 * {@link Existence#UNKNOWN} and every enumeration returns empty.</p>
 */
public final class MetadataIndexImpl implements MetadataIndex {

    /** Shared empty index used before the first load and while disconnected. */
    public static final MetadataIndexImpl EMPTY = new MetadataIndexImpl(null);

    private final VaultMetadata metadata;

    /**
     * Creates an index over a metadata snapshot.
     *
     * @param metadata the snapshot to index, or {@code null} for an empty index
     */
    public MetadataIndexImpl(VaultMetadata metadata) {
        this.metadata = metadata;
    }

    /** @return the backing snapshot for in-package mutation/persistence, or {@code null} when empty. */
    VaultMetadata getMetadata() {
        return metadata;
    }

    /** Returns {@code true} when a snapshot backs this index. */
    @Override
    public boolean isReady() {
        return metadata != null;
    }

    /** Returns the snapshot's Vault ID, or {@code null} when empty. */
    @Override
    public String vaultId() {
        return metadata != null ? metadata.getVaultId() : null;
    }

    /** Returns when the snapshot fetch began, or {@code 0} when empty. */
    @Override
    public long fetchedEpochMillis() {
        return metadata != null ? metadata.getFetchedEpochMillis() : 0L;
    }

    /** Looks the object name up in the snapshot's objects. */
    @Override
    public Existence objectExists(String objectName) {
        return existence(metadata == null ? null : metadata.getObjectsByName(), objectName);
    }

    /** Returns {@link Existence#UNKNOWN} until the object's fields are loaded, then looks the field name up. */
    @Override
    public Existence fieldExists(String objectName, String fieldName) {
        ObjectMeta object = object(objectName);
        if (object == null || !object.isFieldsLoaded()) {
            return Existence.UNKNOWN;
        }
        if (fieldName == null || fieldName.isEmpty()) {
            return Existence.UNKNOWN;
        }
        return object.getFieldsByName().containsKey(fieldName) ? Existence.EXISTS : Existence.MISSING;
    }

    /** Looks the picklist name up in the snapshot's picklists. */
    @Override
    public Existence picklistExists(String picklistName) {
        return existence(metadata == null ? null : metadata.getPicklistsByName(), picklistName);
    }

    /** Returns {@link Existence#UNKNOWN} until the picklist's values are loaded, then looks the value name up. */
    @Override
    public Existence picklistValueExists(String picklistName, String valueName) {
        PicklistMeta picklist = picklist(picklistName);
        if (picklist == null || !picklist.isValuesLoaded()) {
            return Existence.UNKNOWN;
        }
        if (valueName == null || valueName.isEmpty()) {
            return Existence.UNKNOWN;
        }
        return picklist.getValuesByName().containsKey(valueName) ? Existence.EXISTS : Existence.MISSING;
    }

    /** Looks the component type name up in the snapshot's component types. */
    @Override
    public Existence componentTypeExists(String componentType) {
        return existence(metadata == null ? null : metadata.getComponentTypesByName(), componentType);
    }

    /** Returns {@link Existence#UNKNOWN} while no document types are loaded, which is always today, because an empty map means unknown rather than missing. */
    @Override
    public Existence docTypeExists(String docTypeName) {
        if (metadata == null || metadata.getDocTypesByName().isEmpty()) {
            return Existence.UNKNOWN;
        }
        return existence(metadata.getDocTypesByName(), docTypeName);
    }

    /** Returns the snapshot's object names, or an empty list when empty. */
    @Override
    public Collection<String> objectNames() {
        return metadata == null ? Collections.emptyList() : metadata.getObjectsByName().keySet();
    }

    /** Returns the snapshot's picklist names, or an empty list when empty. */
    @Override
    public Collection<String> picklistNames() {
        return metadata == null ? Collections.emptyList() : metadata.getPicklistsByName().keySet();
    }

    /** Returns the snapshot's component type names, or an empty list when empty. */
    @Override
    public Collection<String> componentTypeNames() {
        return metadata == null ? Collections.emptyList() : metadata.getComponentTypesByName().keySet();
    }

    /** Returns the snapshot's document type names, or an empty list when empty. */
    @Override
    public Collection<String> docTypeNames() {
        return metadata == null ? Collections.emptyList() : metadata.getDocTypesByName().keySet();
    }

    /** Returns the cached attributes of the component type, or an empty list when it is unknown. */
    @Override
    public Collection<AttributeMeta> attributesFor(String componentType) {
        ComponentTypeMeta type = componentType(componentType);
        return type == null ? Collections.emptyList() : type.getAttributesByName().values();
    }

    /** Returns whether the component type is known and its attributes have been loaded. */
    @Override
    public boolean attributesLoaded(String componentType) {
        ComponentTypeMeta type = componentType(componentType);
        return type != null && type.isAttributesLoaded();
    }

    /** Returns the cached fields of the object, or an empty list when it is unknown. */
    @Override
    public Collection<FieldMeta> fieldsFor(String objectName) {
        ObjectMeta object = object(objectName);
        return object == null ? Collections.emptyList() : object.getFieldsByName().values();
    }

    /** Returns the cached relationships of the object, or an empty list when it is unknown. */
    @Override
    public Collection<RelationshipMeta> relationshipsFor(String objectName) {
        ObjectMeta object = object(objectName);
        return object == null ? Collections.emptyList() : object.getRelationshipsByName().values();
    }

    /** Returns whether the object is known and its fields have been loaded. */
    @Override
    public boolean fieldsLoaded(String objectName) {
        ObjectMeta object = object(objectName);
        return object != null && object.isFieldsLoaded();
    }

    /** Returns the cached values of the picklist, or an empty list when it is unknown. */
    @Override
    public Collection<PicklistValueMeta> valuesFor(String picklistName) {
        PicklistMeta picklist = picklist(picklistName);
        return picklist == null ? Collections.emptyList() : picklist.getValuesByName().values();
    }

    /** Returns whether the picklist is known and its values have been loaded. */
    @Override
    public boolean valuesLoaded(String picklistName) {
        PicklistMeta picklist = picklist(picklistName);
        return picklist != null && picklist.isValuesLoaded();
    }

    /** Returns the component type with this exact name, or {@code null} when empty or unknown. */
    @Override
    public ComponentTypeMeta componentType(String componentType) {
        if (metadata == null || componentType == null) {
            return null;
        }
        return metadata.getComponentTypesByName().get(componentType);
    }

    /** Returns the object with this exact name, or {@code null} when empty or unknown. */
    @Override
    public ObjectMeta object(String objectName) {
        if (metadata == null || objectName == null) {
            return null;
        }
        return metadata.getObjectsByName().get(objectName);
    }

    /** Returns the picklist with this exact name, or {@code null} when empty or unknown. */
    @Override
    public PicklistMeta picklist(String picklistName) {
        if (metadata == null || picklistName == null) {
            return null;
        }
        return metadata.getPicklistsByName().get(picklistName);
    }

    /**
     * Checks a name against a name-keyed map.
     *
     * @param map the map to check, or {@code null} when no snapshot is loaded
     * @param key the name to look up
     * @return {@link Existence#UNKNOWN} when the map is {@code null} or the name is empty,
     * otherwise {@link Existence#EXISTS} or {@link Existence#MISSING}
     */
    private static Existence existence(Map<String, ?> map, String key) {
        if (map == null) {
            return Existence.UNKNOWN;
        }
        if (key == null || key.isEmpty()) {
            return Existence.UNKNOWN;
        }
        return map.containsKey(key) ? Existence.EXISTS : Existence.MISSING;
    }
}
