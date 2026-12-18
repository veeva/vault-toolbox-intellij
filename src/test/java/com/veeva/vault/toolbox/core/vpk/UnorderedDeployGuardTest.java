package com.veeva.vault.toolbox.core.vpk;

import com.veeva.vault.toolbox.core.api.VaultApiVersion;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.*;

/**
 * Tests for {@link UnorderedDeployGuard}, which decides from a Vault's API versions and a VPK's manifest
 * whether an Unordered package is being deployed to a Vault that does not support it.
 */
public class UnorderedDeployGuardTest {

    /** Scratch directory for the VPK files built by {@link #writeVpk}. */
    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();

    /**
     * Reads version names into versions.
     *
     * @param versionNames names such as {@code v26.3}
     * @return the versions, newest first
     */
    private static List<VaultApiVersion> versions(String... versionNames) {
        return VaultApiVersion.newestFirst(List.of(versionNames));
    }

    /** A Vault is below Unordered support when its highest API version is lower than v26.3, in whatever order. */
    @Test
    public void boundaryAtV26_3() {
        assertEquals(Optional.of(true), UnorderedDeployGuard.isBelowUnorderedSupport(versions("v26.1", "v26.2")));
        assertEquals(Optional.of(false), UnorderedDeployGuard.isBelowUnorderedSupport(versions("v26.2", "v26.3")));
        assertEquals(Optional.of(false), UnorderedDeployGuard.isBelowUnorderedSupport(versions("v27.1")));
        assertEquals(Optional.of(true), UnorderedDeployGuard.isBelowUnorderedSupport(versions("v25.9")));
        assertEquals(Optional.of(false), UnorderedDeployGuard.isBelowUnorderedSupport(
                List.of(new VaultApiVersion(26, 10), new VaultApiVersion(9, 0))));
    }

    /** Unknown versions give no answer, so the guard does not block the deploy. */
    @Test
    public void failsOpenWithoutVersions() {
        assertTrue(UnorderedDeployGuard.isBelowUnorderedSupport(null).isEmpty());
        assertTrue(UnorderedDeployGuard.isBelowUnorderedSupport(List.of()).isEmpty());
        assertTrue(UnorderedDeployGuard.isBelowUnorderedSupport(versions("latest", "beta")).isEmpty());
    }

    /**
     * Writes a VPK containing one Picklist MDL component and, optionally, a {@code vaultpackage.xml}.
     *
     * @param manifestXml content of {@code vaultpackage.xml}, or {@code null} to leave it out
     * @return the written VPK file
     * @throws Exception if the file cannot be written
     */
    private File writeVpk(String manifestXml) throws Exception {
        File file = temporaryFolder.newFile();
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(file))) {
            if (manifestXml != null) {
                zip.putNextEntry(new ZipEntry("vaultpackage.xml"));
                zip.write(manifestXml.getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
            zip.putNextEntry(new ZipEntry("components/Picklist/a__c/a__c.mdl"));
            zip.write("RECREATE Picklist a__c ();".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return file;
    }

    /**
     * A VPK whose manifest has {@code step_ordered="false"} is detected as Unordered.
     *
     * @throws Exception if the VPK cannot be written
     */
    @Test
    public void detectsUnorderedManifest() throws Exception {
        assertTrue(UnorderedDeployGuard.isUnorderedPackage(
                writeVpk("<vaultpackage xmlns=\"https://veevavault.com/\" step_ordered=\"false\"><name>P</name></vaultpackage>")));
    }

    /**
     * Ordered manifests, {@code step_ordered="true"}, a missing or unparseable manifest, a missing file
     * and {@code null} are all treated as not Unordered.
     *
     * @throws Exception if a VPK cannot be written
     */
    @Test
    public void orderedOrUnreadablePackagesNeedNoGuard() throws Exception {
        assertFalse(UnorderedDeployGuard.isUnorderedPackage(
                writeVpk("<VaultPackage xmlns=\"https://veevavault.com/\"><name>P</name></VaultPackage>")));
        assertFalse(UnorderedDeployGuard.isUnorderedPackage(
                writeVpk("<vaultpackage xmlns=\"https://veevavault.com/\" step_ordered=\"true\"/>")));
        assertFalse(UnorderedDeployGuard.isUnorderedPackage(writeVpk(null)));
        assertFalse(UnorderedDeployGuard.isUnorderedPackage(writeVpk("not xml")));
        assertFalse(UnorderedDeployGuard.isUnorderedPackage(new File(temporaryFolder.getRoot(), "missing.vpk")));
        assertFalse(UnorderedDeployGuard.isUnorderedPackage(null));
    }
}
