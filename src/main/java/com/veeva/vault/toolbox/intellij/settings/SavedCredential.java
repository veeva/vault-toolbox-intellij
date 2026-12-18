package com.veeva.vault.toolbox.intellij.settings;

import java.util.Objects;
import java.util.UUID;

/**
 * Represents a saved credential for authenticating with a Veeva Vault.
 */
public class SavedCredential {
    public String id = UUID.randomUUID().toString();
    public String label = "";
    public String vaultDNS = "";
    public String username = "";
    public Vault.AuthenticationType authenticationType = Vault.AuthenticationType.BASIC;
    public boolean saveSecret = false;
    public boolean isDefault = false;
    /** Name of the API access token as shown on the user's Vault profile; empty when unknown or not a token credential. */
    public String apiTokenName = "";
    /** Last day the API access token is valid, in {@code YYYY-MM-DD} form; empty when unknown, never expiring, or not a token credential. */
    public String apiTokenExpirationDate = "";

    /**
     * Returns a separate copy of this credential with the same ID and field values, so a settings
     * form can edit it without changing the saved state until the user applies the change.
     *
     * @return a new credential equal to this one
     */
    public SavedCredential copy() {
        SavedCredential copiedCredential = new SavedCredential();
        copiedCredential.copyFieldsFrom(this);
        return copiedCredential;
    }

    /**
     * Sets every field of this credential, including its ID, to the values of another credential.
     * Used to apply an edited copy back onto the saved object, so code that holds the saved object
     * sees the change.
     *
     * @param source the credential to copy the values from
     */
    public void copyFieldsFrom(SavedCredential source) {
        id = source.id;
        label = source.label;
        vaultDNS = source.vaultDNS;
        username = source.username;
        authenticationType = source.authenticationType;
        saveSecret = source.saveSecret;
        isDefault = source.isDefault;
        apiTokenName = source.apiTokenName;
        apiTokenExpirationDate = source.apiTokenExpirationDate;
    }

    /**
     * Compares this credential to the specified object for equality.
     *
     * @param other the object to compare to
     * @return true if the objects are equal, false otherwise
     */
    @Override
    public boolean equals(Object other) {
        if (!(other instanceof SavedCredential)) return false;
        SavedCredential otherCredential = (SavedCredential) other;
        return Objects.equals(id, otherCredential.id)
                && Objects.equals(label, otherCredential.label)
                && Objects.equals(vaultDNS, otherCredential.vaultDNS)
                && Objects.equals(username, otherCredential.username)
                && authenticationType == otherCredential.authenticationType
                && saveSecret == otherCredential.saveSecret
                && isDefault == otherCredential.isDefault
                && Objects.equals(apiTokenName, otherCredential.apiTokenName)
                && Objects.equals(apiTokenExpirationDate, otherCredential.apiTokenExpirationDate);
    }

    /**
     * Returns a hash code value for this credential.
     *
     * @return a hash code value
     */
    @Override
    public int hashCode() {
        return Objects.hash(id, label, vaultDNS, username, authenticationType, saveSecret, isDefault,
                apiTokenName, apiTokenExpirationDate);
    }
}
