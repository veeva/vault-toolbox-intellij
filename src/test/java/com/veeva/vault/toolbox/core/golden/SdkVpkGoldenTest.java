package com.veeva.vault.toolbox.core.golden;

import com.veeva.vault.toolbox.core.config.VaultPackage;
import org.apache.commons.io.FileUtils;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.SortedMap;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Characterization ("golden") test for the core of
 * {@code com.veeva.vault.toolbox.intellij.tasks.BuildSdkVpkTask#createVpk()},
 * with the default format set to Ordered (today's only format). That task
 * cannot be instantiated outside a running IDE because it depends on
 * IntelliJ's {@code VirtualFile}/VFS, so this test reproduces its core
 * sequence directly against a plain {@link VaultPackage}:
 *
 * <ol>
 *   <li>name, {@code Source} author/vault, {@code JavaSdk} with
 *       {@code INCREMENTAL}, {@code PackageType.MIGRATION}, and
 *       description/summary {@code "VPK Deployment SDK"} — exactly as
 *       {@code BuildSdkVpkTask.createVpk()} sets them</li>
 *   <li>{@code createXmlFile(buildDir)}</li>
 *   <li>a verbatim recursive copy of a {@code components/} fixture tree
 *       (standing in for {@code mdl/deploy}, including a numbered step
 *       folder) and a {@code javasdk/} fixture tree, mirroring
 *       {@code BuildSdkVpkTask.copyToBuild}</li>
 *   <li>{@code pack(buildDir, vpk)}</li>
 * </ol>
 *
 * <p>{@code copyToBuild} reads each source file's bytes and re-encodes them
 * with {@code new String(bytes)} (JVM default charset) before writing as
 * UTF-8 — a real quirk of the production code. {@link #verbatimCopy}
 * reproduces that exactly rather than "fixing" it, since this test's only
 * job is to characterize current behavior.
 *
 * <p>See {@link GoldenSupport} for how to (re)record the golden and why the
 * comparison is entry-names + entry-bytes rather than raw zip bytes.
 */
public class SdkVpkGoldenTest {

    /** Golden directory name under {@code src/test/resources/golden/}. */
    private static final String CASE_NAME = "sdk-vpk-build";

    /** Scratch directory that receives the build directory and the packed VPK. */
    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();

    /**
     * Reproducing the {@code BuildSdkVpkTask.createVpk()} sequence produces a VPK with no
     * {@code step_ordered} attribute in {@code vaultpackage.xml} and the same entry names and bytes
     * as the recorded golden.
     *
     * @throws Exception if the build directory cannot be prepared, packed or compared
     */
    @Test
    public void buildSdkVpkCore_ordered_matchesGolden() throws Exception {
        File buildDirectory = temporaryFolder.newFolder("build");

        VaultPackage vaultPackage = new VaultPackage(null);
        vaultPackage.setName("GOLDEN-SDK-VPK");
        vaultPackage.setSource(new VaultPackage.Source());
        vaultPackage.getSource().setAuthor("golden-author");
        vaultPackage.getSource().setVault(999);
        vaultPackage.setJavaSdk(new VaultPackage.JavaSdk());
        vaultPackage.getJavaSdk().setDeploymentOption(VaultPackage.JavaSdk.DeploymentOption.INCREMENTAL);
        vaultPackage.setPackageType(VaultPackage.PackageType.MIGRATION);
        vaultPackage.setDescription("VPK Deployment SDK");
        vaultPackage.setSummary("VPK Deployment SDK");

        vaultPackage.createXmlFile(buildDirectory);

        File componentsFixture = new File("src/test/resources/fixtures/sdkvpk/components");
        verbatimCopy(componentsFixture, new File(buildDirectory, "components"));

        File javaSdkFixture = new File("src/test/resources/fixtures/sdkvpk/javasdk");
        verbatimCopy(javaSdkFixture, new File(buildDirectory, "javasdk"));

        File vpkFile = new File(temporaryFolder.getRoot(), "GOLDEN-SDK-VPK.vpk");
        vaultPackage.pack(buildDirectory, vpkFile);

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

    /**
     * Mirrors {@code BuildSdkVpkTask.copyToBuild}: recursively copies every
     * file under {@code source} into {@code targetRoot}, preserving relative
     * paths, decoding each file's bytes with the JVM default charset and
     * re-encoding as UTF-8 on write.
     *
     * @param source fixture directory to copy
     * @param targetRoot directory that receives the copied files
     * @throws Exception if a file cannot be read or written
     * @throws IllegalStateException if {@code source} is not a directory
     */
    private static void verbatimCopy(File source, File targetRoot) throws Exception {
        if (!source.isDirectory()) {
            throw new IllegalStateException("Fixture directory not found: " + source.getAbsolutePath());
        }
        Collection<File> files = FileUtils.listFiles(source, null, true);
        for (File file : files) {
            String relativePath = source.toPath().relativize(file.toPath())
                    .toString().replace(File.separatorChar, '/');
            File target = new File(targetRoot, relativePath);
            byte[] bytes = FileUtils.readFileToByteArray(file);
            FileUtils.writeStringToFile(target, new String(bytes), "UTF-8");
        }
    }
}
