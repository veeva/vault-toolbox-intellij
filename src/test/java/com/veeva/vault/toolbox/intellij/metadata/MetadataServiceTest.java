package com.veeva.vault.toolbox.intellij.metadata;

import com.veeva.vault.toolbox.intellij.metadata.model.VaultMetadata;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Tests for the {@link MetadataService} rules that decide when the cached Vault metadata has to
 * be reloaded so the Query Builder lists newly deployed objects: {@link MetadataService#isFetchedBefore}
 * for deploys from the plugin and {@link MetadataService#hasSameObjectNames} for the object-list
 * check when the dialog opens.
 */
public class MetadataServiceTest {

    /** Epoch millis used as the moment a deploy changed the Vault's configuration. */
    private static final long DEPLOYED_AT = 1_800_000_000_000L;

    /** A snapshot whose fetch began before the deploy may be missing the deployed object. */
    @Test
    public void snapshotFetchedBeforeDeployIsOutdated() {
        assertTrue(MetadataService.isFetchedBefore(snapshotFetchedAt(DEPLOYED_AT - 1), DEPLOYED_AT));
    }

    /** A snapshot whose fetch began at or after the deploy already lists the deployed object. */
    @Test
    public void snapshotFetchedAfterDeployIsCurrent() {
        assertFalse(MetadataService.isFetchedBefore(snapshotFetchedAt(DEPLOYED_AT), DEPLOYED_AT));
        assertFalse(MetadataService.isFetchedBefore(snapshotFetchedAt(DEPLOYED_AT + 1), DEPLOYED_AT));
    }

    /** Without a deploy from the plugin, even an old snapshot is left to the cache expiry rules. */
    @Test
    public void snapshotIsCurrentWhenNothingWasDeployed() {
        assertFalse(MetadataService.isFetchedBefore(snapshotFetchedAt(1L), 0L));
    }

    /** With no snapshot loaded there is nothing to reload, so the normal loading path applies. */
    @Test
    public void missingSnapshotIsNotOutdated() {
        assertFalse(MetadataService.isFetchedBefore(null, DEPLOYED_AT));
    }

    /** The same objects in a different order need no reload. */
    @Test
    public void sameObjectsInAnyOrderNeedNoReload() {
        assertTrue(MetadataService.hasSameObjectNames(List.of("product__v", "study__v"), List.of("study__v", "product__v")));
    }

    /** An object deployed outside the plugin triggers a reload. */
    @Test
    public void addedObjectNeedsReload() {
        assertFalse(MetadataService.hasSameObjectNames(List.of("product__v"), List.of("product__v", "claim__c")));
    }

    /** A dropped object triggers a reload, so it leaves the object picker. */
    @Test
    public void removedObjectNeedsReload() {
        assertFalse(MetadataService.hasSameObjectNames(List.of("product__v", "claim__c"), List.of("product__v")));
    }

    /**
     * Creates a snapshot stamped with the given fetch start time.
     *
     * @param fetchedEpochMillis epoch millis when the snapshot's fetch began
     * @return the snapshot
     */
    private static VaultMetadata snapshotFetchedAt(long fetchedEpochMillis) {
        VaultMetadata metadata = new VaultMetadata();
        metadata.setFetchedEpochMillis(fetchedEpochMillis);
        return metadata;
    }
}
