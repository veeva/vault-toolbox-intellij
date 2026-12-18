package com.veeva.vault.toolbox.core.api;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Tests for {@link VaultApiVersion}, the Vault API version the picker lists and requests are sent to.
 */
public class VaultApiVersionTest {

    /** Version names are read as Vault writes them, tolerating spaces and an upper-case V. */
    @Test
    public void parsesVersionNames() {
        assertEquals(Optional.of(new VaultApiVersion(26, 3)), VaultApiVersion.parse("v26.3"));
        assertEquals(Optional.of(new VaultApiVersion(9, 0)), VaultApiVersion.parse(" V9.0 "));
        assertEquals("v26.10", VaultApiVersion.parse("v26.10").orElseThrow().toString());
    }

    /** Text that is not a version name gives no version. */
    @Test
    public void rejectsOtherText() {
        for (String text : Arrays.asList(null, "", "26.3", "v26", "v26.3.1", "latest", "v-1.2", "v26.x")) {
            assertTrue(String.valueOf(text), VaultApiVersion.parse(text).isEmpty());
        }
        assertThrows(IllegalArgumentException.class, () -> new VaultApiVersion(-1, 0));
    }

    /** Versions compare numerically, so v26.10 is newer than v26.9 and v9.0 is older than v26.1. */
    @Test
    public void comparesNumerically() {
        assertTrue(new VaultApiVersion(26, 9).isOlderThan(new VaultApiVersion(26, 10)));
        assertTrue(new VaultApiVersion(9, 0).isOlderThan(new VaultApiVersion(26, 1)));
        assertFalse(new VaultApiVersion(26, 3).isOlderThan(new VaultApiVersion(26, 3)));
    }

    /** The picker's list is newest first, without duplicates or names that are not versions. */
    @Test
    public void sortsNewestFirst() {
        List<VaultApiVersion> versions = VaultApiVersion.newestFirst(
                List.of("v9.0", "v26.1", "v26.10", "v25.3", "beta", "v26.1"));
        assertEquals("[v26.10, v26.1, v25.3, v9.0]", versions.toString());
        assertTrue(VaultApiVersion.newestFirst(null).isEmpty());
    }

    /** Each API version belongs to the release named after it. */
    @Test
    public void namesRelease() {
        assertEquals("26R3", new VaultApiVersion(26, 3).releaseName());
    }
}
