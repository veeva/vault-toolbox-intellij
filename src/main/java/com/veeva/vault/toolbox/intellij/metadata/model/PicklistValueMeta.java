package com.veeva.vault.toolbox.intellij.metadata.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * A single value of a Vault picklist. Reserved for the lazy per-picklist value loading
 * added in a later milestone; the model exists now so the cache format is
 * forward-compatible.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class PicklistValueMeta {

    private String name;
    private String label;
    private boolean active = true;

    /** @return the picklist value API name */
    public String getName() {
        return name;
    }

    /** @param name the picklist value API name */
    public void setName(String name) {
        this.name = name;
    }

    /** @return the human-readable label, or {@code null} */
    public String getLabel() {
        return label;
    }

    /** @param label the human-readable label, may be {@code null} */
    public void setLabel(String label) {
        this.label = label;
    }

    /** @return whether the value is active; defaults to {@code true} */
    public boolean isActive() {
        return active;
    }

    /** @param active whether the value is active */
    public void setActive(boolean active) {
        this.active = active;
    }
}
