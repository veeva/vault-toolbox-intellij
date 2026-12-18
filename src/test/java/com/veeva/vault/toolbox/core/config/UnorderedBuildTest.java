package com.veeva.vault.toolbox.core.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.veeva.vault.toolbox.core.golden.GoldenSupport;
import com.veeva.vault.toolbox.core.models.VpkBuildManifest;
import com.veeva.vault.toolbox.core.utils.Checksum;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.SortedMap;

import static org.junit.Assert.*;

/**
 * End-to-end Unordered builds through {@link VaultPackage#buildFromManifest}, using the same
 * fixture project as the Ordered golden test.
 */
public class UnorderedBuildTest {

    /** Scratch directory that receives the copied fixture project and the build output. */
    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();

    /**
     * Copies the Ordered fixture project and makes it valid for an Unordered build: the data-step
     * {@code <datatype>object</datatype>} is corrected to {@code Object}, and a
     * {@code settings/general_settings__sys.json} file is added. The Ordered fixture keeps the
     * Vault-invalid lowercase value on purpose (see {@link #orderedDataManifestProblemsAreReportedNotBlocking}),
     * and Unordered builds block on it.
     *
     * @return root directory of the copied project
     * @throws Exception if the fixture cannot be copied or edited
     */
    private File copyFixtureProject() throws Exception {
        File root = temporaryFolder.newFolder("project");
        GoldenSupport.copyFixture("ordered", root);
        Path dataXml = new File(root, "data/account_data.xml").toPath();
        Files.writeString(dataXml, Files.readString(dataXml).replace("<datatype>object</datatype>",
                "<datatype>Object</datatype>"), StandardCharsets.UTF_8);
        new File(root, "settings").mkdirs();
        Files.writeString(new File(root, "settings/general_settings__sys.json").toPath(),
                "{\"checklist\":{\"enabled\":true}}", StandardCharsets.UTF_8);
        return root;
    }

    /**
     * Writes a copy of the project's {@code manifest.json} as {@code unordered.json}, switched to the
     * Unordered format, listing {@code settings/general_settings__sys.json} as a setting, and with
     * the extra component paths appended at step {@code 00990}.
     *
     * @param root project root containing {@code manifest.json}
     * @param extraComponentPaths component paths to append to the manifest
     * @return the written Unordered manifest file
     * @throws Exception if the manifest cannot be read or written
     */
    private File unorderedManifest(File root, String... extraComponentPaths) throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        ObjectNode manifest = (ObjectNode) mapper.readTree(new File(root, "manifest.json"));
        manifest.put("format", "UNORDERED");
        manifest.putArray("settings").add("settings/general_settings__sys.json");
        ArrayNode components = (ArrayNode) manifest.get("components");
        for (String path : extraComponentPaths) {
            components.addObject().put("step", "00990").put("path", path);
        }
        File file = new File(root, "unordered.json");
        mapper.writerWithDefaultPrettyPrinter().writeValue(file, manifest);
        return file;
    }

    /**
     * Returns a VPK entry decoded as UTF-8, failing the test if the entry is absent.
     *
     * @param entries VPK entries keyed by entry name
     * @param name entry name to read
     * @return the entry content as text
     */
    private static String entryText(SortedMap<String, byte[]> entries, String name) {
        byte[] bytes = entries.get(name);
        assertNotNull("missing entry " + name + " in " + entries.keySet(), bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    /**
     * An Unordered build of the fixture project writes one component folder per MDL command with an
     * {@code .md5} sidecar, numbered data sets, the settings file and the SDK trees, under a
     * {@code step_ordered="false"} manifest.
     *
     * @throws Exception if the project cannot be prepared or built
     */
    @Test
    public void buildsUnorderedLayout() throws Exception {
        File root = copyFixtureProject();
        File vpk = new VaultPackage(null).buildFromManifest(unorderedManifest(root), root, root, "fallback", 999);

        assertNotNull(vpk);
        assertTrue(vpk.isFile());
        SortedMap<String, byte[]> entries = GoldenSupport.readZipEntries(vpk);

        assertEquals(List.of(
                "components/Object/sample__c/sample__c.md5",
                "components/Object/sample__c/sample__c.mdl",
                "components/Picklist/color__c/color__c.md5",
                "components/Picklist/color__c/color__c.mdl",
                "components/Picklist/shape__c/shape__c.md5",
                "components/Picklist/shape__c/shape__c.mdl",
                "data/DSET-00001-account__v/DSET-00001-account__v.csv",
                "data/DSET-00001-account__v/DSET-00001-account__v.xml",
                "javasdk/src/main/java/com/veeva/vault/custom/triggers/HelloTrigger.java",
                "settings/general_settings__sys.json",
                "vaultpackage.xml",
                "websdk/myapp/dist/app.js",
                "websdk/myapp/dist/index.html",
                "websdk/myapp/distribution-manifest.json"
        ), List.copyOf(entries.keySet()));

        String manifestXml = entryText(entries, "vaultpackage.xml");
        assertTrue(manifestXml, manifestXml.startsWith(
                "<vaultpackage xmlns=\"https://veevavault.com/\" step_ordered=\"false\">"));
        assertTrue(manifestXml.contains("<author>golden-author</author>"));
        assertTrue(manifestXml.contains("<deployment_option>incremental</deployment_option>"));

        String mdl = entryText(entries, "components/Picklist/color__c/color__c.mdl");
        String expectedMd5 = Checksum.getMd5(new ByteArrayInputStream(mdl.getBytes(StandardCharsets.UTF_8)));
        assertEquals(expectedMd5 + " Picklist.color__c", entryText(entries, "components/Picklist/color__c/color__c.md5"));

        String dataXml = entryText(entries, "data/DSET-00001-account__v/DSET-00001-account__v.xml");
        assertTrue(dataXml, dataXml.contains("<label>DSET-00001-account__v</label>"));
        assertTrue(dataXml.contains("<idparam>external_id__c</idparam>"));
    }

    /**
     * Reversing the component order and giving every component the same step yields a VPK with the
     * same entries and bytes.
     *
     * @throws Exception if the project cannot be prepared or built
     */
    @Test
    public void manifestOrderOrStepsDoNotMatterForUnorderedOutput() throws Exception {
        File root = copyFixtureProject();
        File manifestFile = unorderedManifest(root);
        VpkBuildManifest manifest = VpkBuildManifest.load(manifestFile);
        java.util.Collections.reverse(manifest.getComponents());
        manifest.getComponents().forEach(component -> component.setStep("99999"));
        File reordered = new File(root, "reordered.json");
        manifest.save(reordered);

        SortedMap<String, byte[]> originalEntries = GoldenSupport.readZipEntries(
                new VaultPackage(null).buildFromManifest(manifestFile, temporaryFolder.newFolder("outA"), root, "u", 1));
        SortedMap<String, byte[]> reorderedEntries = GoldenSupport.readZipEntries(
                new VaultPackage(null).buildFromManifest(reordered, temporaryFolder.newFolder("outB"), root, "u", 1));

        assertEquals(originalEntries.keySet(), reorderedEntries.keySet());
        for (String name : originalEntries.keySet()) {
            assertArrayEquals(name, originalEntries.get(name), reorderedEntries.get(name));
        }
    }

    /**
     * A duplicate component and a missing file are both reported as errors, no build or package
     * folder is written, and {@code buildFromManifest} returns {@code null}.
     *
     * @throws Exception if the project cannot be prepared
     */
    @Test
    public void validationErrorsBuildNothing() throws Exception {
        File root = copyFixtureProject();
        new File(root, "mdl/dup").mkdirs();
        Files.writeString(new File(root, "mdl/dup/Picklist.color__c.mdl").toPath(),
                "DROP Picklist color__c;", StandardCharsets.UTF_8);
        File manifestFile = unorderedManifest(root, "mdl/dup/Picklist.color__c.mdl", "mdl/gone/Tab.missing__c.mdl");
        File out = temporaryFolder.newFolder("out");

        VaultPackage.UnorderedBuildResult result = new VaultPackage(null).buildUnordered(
                VpkBuildManifest.load(manifestFile), out, root, "u", 1);

        assertNull(result.getVpkFile());
        assertTrue(result.getErrors().toString(),
                result.getErrors().stream().anyMatch(error -> error.contains("Picklist.color__c")));
        assertTrue(result.getErrors().stream().anyMatch(error -> error.contains("mdl/gone/Tab.missing__c.mdl")));
        assertFalse("nothing written on errors", new File(out, "build").exists());
        assertFalse(new File(out, "packages").exists());
        assertNull(new VaultPackage(null).buildFromManifest(manifestFile, temporaryFolder.newFolder("out2"), root, "u", 1));
    }

    /**
     * A {@code .json} file listed as a component is rejected with an error pointing to the Settings section.
     *
     * @throws Exception if the project cannot be prepared
     */
    @Test
    public void jsonInComponentsIsRejectedInUnordered() throws Exception {
        File root = copyFixtureProject();
        File manifestFile = unorderedManifest(root, "settings/general_settings__sys.json");

        VaultPackage.UnorderedBuildResult result = VaultPackage.planUnordered(VpkBuildManifest.load(manifestFile), root);

        assertTrue(result.getErrors().stream().anyMatch(error -> error.contains("Settings section")));
    }

    /**
     * Only the component path that does not exist on disk is listed as missing.
     *
     * @throws Exception if the project cannot be prepared
     */
    @Test
    public void findMissingComponentFilesListsOnlyMissing() throws Exception {
        File root = copyFixtureProject();
        VpkBuildManifest manifest = VpkBuildManifest.load(new File(root, "manifest.json"));
        manifest.addComponent(new VpkBuildManifest.Component("00040", "mdl/gone/Tab.missing__c.mdl"));

        assertEquals(List.of("mdl/gone/Tab.missing__c.mdl"), VaultPackage.findMissingComponentFiles(manifest, root));
    }

    /**
     * A data-step manifest with {@code <datatype>object</datatype>} blocks the Unordered build with an
     * error naming the file and the required case, and no package is written.
     *
     * @throws Exception if the project cannot be prepared
     */
    @Test
    public void invalidDataManifestBlocksUnorderedBuild() throws Exception {
        File root = copyFixtureProject();
        Path dataXml = new File(root, "data/account_data.xml").toPath();
        Files.writeString(dataXml, Files.readString(dataXml).replace("<datatype>Object</datatype>",
                "<datatype>object</datatype>"), StandardCharsets.UTF_8);
        File out = temporaryFolder.newFolder("out");

        VaultPackage.UnorderedBuildResult result = new VaultPackage(null).buildUnordered(
                VpkBuildManifest.load(unorderedManifest(root)), out, root, "u", 1);

        assertNull(result.getVpkFile());
        assertTrue(result.getErrors().toString(), result.getErrors().stream()
                .anyMatch(error -> error.contains("account_data.xml") && error.contains("exact case: Object")));
        assertFalse(new File(out, "packages").exists());
    }

    /**
     * The untouched Ordered fixture has {@code <datatype>object</datatype>}: the problem is reported,
     * but the Ordered build still produces a VPK.
     *
     * @throws Exception if the fixture cannot be copied or built
     */
    @Test
    public void orderedDataManifestProblemsAreReportedNotBlocking() throws Exception {
        File root = temporaryFolder.newFolder("ordered");
        GoldenSupport.copyFixture("ordered", root);
        VpkBuildManifest manifest = VpkBuildManifest.load(new File(root, "manifest.json"));

        List<String> problems = VaultPackage.findDataManifestProblems(manifest, root);

        assertEquals(1, problems.size());
        assertTrue(problems.get(0), problems.get(0).endsWith(
                "account_data.xml: <datatype> is 'object'. Vault requires the exact case: Object."));
        assertNotNull(new VaultPackage(null).buildFromManifest(
                new File(root, "manifest.json"), temporaryFolder.newFolder("orderedOut"), root, "u", 1));
    }

    /**
     * The corrected fixture project reports no data-step manifest problems.
     *
     * @throws Exception if the project cannot be prepared
     */
    @Test
    public void validDataManifestsHaveNoProblems() throws Exception {
        File root = copyFixtureProject();
        assertEquals(List.of(), VaultPackage.findDataManifestProblems(
                VpkBuildManifest.load(new File(root, "manifest.json")), root));
    }

    /**
     * A Java SDK path outside {@code src/main/java/com/veeva/vault/custom} is reported as an error
     * before anything is written, instead of failing part-way through the build.
     *
     * @throws Exception if the fixture project cannot be prepared
     */
    @Test
    public void javaSdkPathOutsideSourceRootIsAnError() throws Exception {
        File root = copyFixtureProject();
        VpkBuildManifest manifest = VpkBuildManifest.load(unorderedManifest(root));
        manifest.getJavaSdk().setPath("javasdk/src");
        File out = temporaryFolder.newFolder("out");

        VaultPackage.UnorderedBuildResult result = new VaultPackage(null).buildUnordered(manifest, out, root, "u", 1);

        assertNull(result.getVpkFile());
        assertTrue(result.getErrors().toString(),
                result.getErrors().stream().anyMatch(error -> error.contains("Java SDK path")));
        assertFalse(new File(out, "build").exists());
    }
}
