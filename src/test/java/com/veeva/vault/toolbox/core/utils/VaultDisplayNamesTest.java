package com.veeva.vault.toolbox.core.utils;

import com.veeva.vault.toolbox.core.api.VaultApiVersion;
import org.junit.Test;

import java.util.Optional;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Tests for {@link VaultDisplayNames}, which turns API values into the text shown in the Vault Info panel.
 */
public class VaultDisplayNamesTest {

    /** An API version maps to the release named after it, shown together with the version. */
    @Test
    public void describesReleaseFromApiVersion() {
        assertEquals(Optional.of("25R1 (API v25.1)"),
                VaultDisplayNames.describeRelease(Optional.of(new VaultApiVersion(25, 1))));
        assertTrue(VaultDisplayNames.describeRelease(Optional.empty()).isEmpty());
    }

    /** Standard and custom component names lose their namespace suffix and read as title-case words. */
    @Test
    public void makesComponentNamesReadable() {
        assertEquals("Vault Owner", VaultDisplayNames.readableLabel("vault_owner__v"));
        assertEquals("System Admin", VaultDisplayNames.readableLabel("system_admin__v"));
        assertEquals("Read Only User", VaultDisplayNames.readableLabel("read_only_user__c"));
        assertEquals("Full", VaultDisplayNames.readableLabel("full__v"));
        assertEquals("Integration", VaultDisplayNames.readableLabel("integration__sys"));
    }

    /** Blank or missing names give an empty label instead of failing. */
    @Test
    public void handlesBlankNames() {
        assertEquals("", VaultDisplayNames.readableLabel(null));
        assertEquals("", VaultDisplayNames.readableLabel("  "));
    }
}
