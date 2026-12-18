package com.veeva.vault.toolbox.core.golden;

import com.veeva.vault.toolbox.core.config.VaultPackage;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.SortedMap;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Characterization ("golden") test for {@link VaultPackage#buildFromManifest}
 * against today's code, before the Unordered VPK feature exists. This test is
 * written and recorded first so it proves, after the Unordered-format work
 * lands, that Ordered builds are still byte-identical.
 *
 * <p>The fixture under {@code src/test/resources/fixtures/ordered/} exercises:
 * <ul>
 *   <li>a single-command MDL file ({@code Picklist.color__c.mdl})</li>
 *   <li>a multi-command MDL file with two {@code RECREATE} commands for two
 *       different component types ({@code Object.sample__c.mdl})</li>
 *   <li>a CSV component with a sibling {@code .xml} data-step manifest</li>
 *   <li>a Java SDK source tree under {@code src/main/java/com/veeva/vault/custom}</li>
 *   <li>a Web SDK distribution (dist folder + distribution-manifest.json),
 *       with a {@code shell} script path that does not exist on disk, so the
 *       {@code ProcessBuilder} branch in {@code buildFromManifest} is never
 *       taken</li>
 * </ul>
 *
 * <p>See {@link GoldenSupport} for how to (re)record the golden and why the
 * comparison is entry-names + entry-bytes rather than raw zip bytes.
 */
public class OrderedBuildGoldenTest {

    /** Golden directory name under {@code src/test/resources/golden/}. */
    private static final String CASE_NAME = "ordered-build";

    /** Scratch directory that receives the copied fixture project and the built VPK. */
    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();

    /**
     * Building the Ordered fixture produces a VPK with no {@code step_ordered} attribute in
     * {@code vaultpackage.xml} and the same entry names and bytes as the recorded golden.
     *
     * <p>The package is created with a {@code null} Vault client because only {@code deployPackage()}
     * (and the private job-polling helpers it calls) reads it; {@code buildFromManifest},
     * {@code pack}, {@code createXmlFile} and {@code prepareVpkFiles} never touch it.
     *
     * @throws Exception if the fixture cannot be copied, built or compared
     */
    @Test
    public void buildFromManifest_ordered_matchesGolden() throws Exception {
        File projectRoot = temporaryFolder.newFolder("project");
        GoldenSupport.copyFixture("ordered", projectRoot);

        File manifestFile = new File(projectRoot, "manifest.json");
        assertTrue("fixture manifest.json missing after copy", manifestFile.isFile());

        VaultPackage vaultPackage = new VaultPackage(null);

        File vpkFile = vaultPackage.buildFromManifest(
                manifestFile,
                projectRoot,
                projectRoot,
                "fallback-username",
                999);

        assertNotNull("buildFromManifest returned null", vpkFile);
        assertTrue("expected VPK file to exist: " + vpkFile, vpkFile.isFile());

        SortedMap<String, byte[]> entries = GoldenSupport.readZipEntries(vpkFile);

        byte[] vaultPackageXmlBytes = entries.get("vaultpackage.xml");
        assertNotNull("vaultpackage.xml missing from VPK", vaultPackageXmlBytes);
        String vaultPackageXml = new String(vaultPackageXmlBytes, StandardCharsets.UTF_8);
        assertFalse("Ordered builds must not write a step_ordered attribute "
                        + "(today's code has no such attribute at all)",
                vaultPackageXml.contains("step_ordered"));

        GoldenSupport.assertMatchesGolden(CASE_NAME, entries);
    }
}
