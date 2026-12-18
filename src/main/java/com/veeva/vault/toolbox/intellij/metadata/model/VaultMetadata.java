package com.veeva.vault.toolbox.intellij.metadata.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Root of the per-environment metadata snapshot that is cached to disk (as JSON) and held
 * in memory by the metadata service. Built once on a background thread and treated as
 * immutable after publication, so it is safe to read from the EDT.
 *
 * <p>Names (objects, picklists, component types) are populated eagerly; deeper slices
 * (object fields, picklist values, component-type attributes) are filled in lazily, which
 * the {@code *Loaded} flags on the child models track.</p>
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class VaultMetadata {

    /** Bump when the model shape changes so incompatible on-disk caches are discarded. */
    public static final int CURRENT_SCHEMA_VERSION = 1;

    private String vaultId;
    private String vaultDns;
    private long fetchedEpochMillis;
    private int schemaVersion = CURRENT_SCHEMA_VERSION;

    private Map<String, ObjectMeta> objectsByName = new LinkedHashMap<>();
    private Map<String, PicklistMeta> picklistsByName = new LinkedHashMap<>();
    private Map<String, ComponentTypeMeta> componentTypesByName = new LinkedHashMap<>();
    private Map<String, DocTypeMeta> docTypesByName = new LinkedHashMap<>();

    /** @return the ID of the Vault this snapshot was fetched from */
    public String getVaultId() {
        return vaultId;
    }

    /** @param vaultId the ID of the Vault this snapshot was fetched from */
    public void setVaultId(String vaultId) {
        this.vaultId = vaultId;
    }

    /** @return the DNS name of the Vault this snapshot was fetched from */
    public String getVaultDns() {
        return vaultDns;
    }

    /** @param vaultDns the DNS name of the Vault this snapshot was fetched from */
    public void setVaultDns(String vaultDns) {
        this.vaultDns = vaultDns;
    }

    /** @return epoch millis when the fetch of this snapshot from Vault began */
    public long getFetchedEpochMillis() {
        return fetchedEpochMillis;
    }

    /** @param fetchedEpochMillis epoch millis when the fetch of this snapshot from Vault began */
    public void setFetchedEpochMillis(long fetchedEpochMillis) {
        this.fetchedEpochMillis = fetchedEpochMillis;
    }

    /** @return the model schema version this snapshot was written with */
    public int getSchemaVersion() {
        return schemaVersion;
    }

    /** @param schemaVersion the model schema version this snapshot was written with */
    public void setSchemaVersion(int schemaVersion) {
        this.schemaVersion = schemaVersion;
    }

    /** @return objects keyed by object name */
    public Map<String, ObjectMeta> getObjectsByName() {
        return objectsByName;
    }

    /** @param objectsByName objects keyed by object name; {@code null} is stored as an empty map */
    public void setObjectsByName(Map<String, ObjectMeta> objectsByName) {
        this.objectsByName = objectsByName != null ? objectsByName : new LinkedHashMap<>();
    }

    /** @return picklists keyed by picklist name */
    public Map<String, PicklistMeta> getPicklistsByName() {
        return picklistsByName;
    }

    /** @param picklistsByName picklists keyed by picklist name; {@code null} is stored as an empty map */
    public void setPicklistsByName(Map<String, PicklistMeta> picklistsByName) {
        this.picklistsByName = picklistsByName != null ? picklistsByName : new LinkedHashMap<>();
    }

    /** @return component types keyed by component type name */
    public Map<String, ComponentTypeMeta> getComponentTypesByName() {
        return componentTypesByName;
    }

    /** @param componentTypesByName component types keyed by component type name; {@code null} is stored as an empty map */
    public void setComponentTypesByName(Map<String, ComponentTypeMeta> componentTypesByName) {
        this.componentTypesByName = componentTypesByName != null ? componentTypesByName : new LinkedHashMap<>();
    }

    /** @return document types keyed by document type name; currently always empty */
    public Map<String, DocTypeMeta> getDocTypesByName() {
        return docTypesByName;
    }

    /** @param docTypesByName document types keyed by document type name; {@code null} is stored as an empty map */
    public void setDocTypesByName(Map<String, DocTypeMeta> docTypesByName) {
        this.docTypesByName = docTypesByName != null ? docTypesByName : new LinkedHashMap<>();
    }
}
