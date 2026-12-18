package com.veeva.vault.toolbox.intellij.ui;

import com.veeva.vault.toolbox.core.api.VaultApiVersion;
import com.veeva.vault.toolbox.core.api.VersionedVaultClient;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Tests for the pills, sections and search matching of {@link ApiVersionPicker}.
 */
public class ApiVersionPickerTest {

    /** The newest version gets "latest", VAPIL's version "default", and other versions no pills. */
    @Test
    public void tagsLatestAndDefault() {
        VaultApiVersion defaultVersion = VersionedVaultClient.DEFAULT_VERSION;
        VaultApiVersion latest = new VaultApiVersion(99, 2);
        assertEquals(List.of("latest"), ApiVersionPicker.tags(latest, latest));
        assertEquals(List.of("default"), ApiVersionPicker.tags(defaultVersion, latest));
        assertTrue(ApiVersionPicker.tags(new VaultApiVersion(8, 0), latest).isEmpty());
    }

    /** When the default is also the newest version, it gets both pills, "latest" first. */
    @Test
    public void tagsDefaultThatIsAlsoLatest() {
        VaultApiVersion defaultVersion = VersionedVaultClient.DEFAULT_VERSION;
        assertEquals(List.of("latest", "default"), ApiVersionPicker.tags(defaultVersion, defaultVersion));
    }

    /** Versions are grouped by major version. */
    @Test
    public void groupsByMajorVersion() {
        assertEquals("v26", ApiVersionPicker.sectionOf(new VaultApiVersion(26, 3)));
        assertEquals("v8", ApiVersionPicker.sectionOf(new VaultApiVersion(8, 0)));
    }

    /** Search matches the version with or without the leading v, and the pill words, ignoring case and spacing. */
    @Test
    public void searchMatchesVersionAndPills() {
        VaultApiVersion latest = new VaultApiVersion(99, 2);
        VaultApiVersion older = new VaultApiVersion(25, 3);
        assertTrue(ApiVersionPicker.matches(older, latest, ""));
        assertTrue(ApiVersionPicker.matches(older, latest, "  "));
        assertTrue(ApiVersionPicker.matches(older, latest, "25.3"));
        assertTrue(ApiVersionPicker.matches(older, latest, "V25"));
        assertTrue(ApiVersionPicker.matches(latest, latest, " Latest "));
        assertTrue(ApiVersionPicker.matches(latest, latest, "v99 latest"));
        assertFalse(ApiVersionPicker.matches(older, latest, "latest"));
        assertFalse(ApiVersionPicker.matches(older, latest, "26"));
        assertFalse(ApiVersionPicker.matches(latest, latest, "v99 default"));
    }
}
