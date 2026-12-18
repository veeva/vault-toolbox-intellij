package com.veeva.vault.toolbox.core.models;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import static org.junit.Assert.*;

/**
 * Package manifests (.json) must stay compatible in both directions: files saved before the
 * format option existed keep building Ordered with their steps, and files saved now still load
 * in plugin versions that don't know the new fields.
 */
public class VpkBuildManifestCompatibilityTest {

    /** Scratch directory for the manifest files written and re-saved by each test. */
    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();

    /** A manifest as saved before the format option existed: no {@code format} or {@code settings} key. */
    private static final String OLD_MANIFEST = """
            {
              "components" : [ {
                "path" : "/mdl/1234/Picklist/Picklist.color__c.mdl",
                "step" : "00010"
              }, {
                "path" : "/mdl/1234/Object/Object.product__c.mdl",
                "step" : "00020"
              } ],
              "description" : "Package Description",
              "name" : "OLD_PACKAGE",
              "packageType" : "MIGRATION",
              "summary" : "Package Summary"
            }
            """;

    /**
     * Writes text to a new file in the temporary folder.
     *
     * @param name file name to create
     * @param content UTF-8 content to write
     * @return the written file
     * @throws Exception if the file cannot be created or written
     */
    private File writeTemporaryFile(String name, String content) throws Exception {
        File file = temporaryFolder.newFile(name);
        Files.writeString(file.toPath(), content, StandardCharsets.UTF_8);
        return file;
    }

    /**
     * An old manifest loads with no stored format or settings, resolves to Ordered, and keeps its steps.
     *
     * @throws Exception if the manifest cannot be written or loaded
     */
    @Test
    public void oldManifestWithoutFormatResolvesToOrderedWithStepsIntact() throws Exception {
        VpkBuildManifest manifest = VpkBuildManifest.load(writeTemporaryFile("old.json", OLD_MANIFEST));

        assertNotNull(manifest);
        assertNull("stored format stays absent", manifest.getFormat());
        assertEquals(VpkBuildManifest.Format.ORDERED, manifest.resolvedFormat());
        assertNull(manifest.getSettings());
        assertEquals(2, manifest.getComponents().size());
        assertEquals("00010", manifest.getComponents().get(0).getStep());
        assertEquals("00020", manifest.getComponents().get(1).getStep());
    }

    /**
     * Re-saving an old manifest writes no {@code format}, {@code settings} or {@code resolvedFormat} key
     * and keeps the steps.
     *
     * @throws Exception if the manifest cannot be written, loaded or saved
     */
    @Test
    public void resavingOldManifestWritesNoNewKeys() throws Exception {
        VpkBuildManifest manifest = VpkBuildManifest.load(writeTemporaryFile("old.json", OLD_MANIFEST));
        File resaved = new File(temporaryFolder.getRoot(), "resaved.json");
        manifest.save(resaved);

        JsonNode json = new ObjectMapper().readTree(resaved);
        assertFalse("no format key when unset", json.has("format"));
        assertFalse("no settings key when unset", json.has("settings"));
        assertFalse("resolvedFormat() is not serialized", json.has("resolvedFormat"));
        assertEquals("00010", json.get("components").get(0).get("step").asText());
    }

    /**
     * The Unordered format and settings survive a save and reload, and the steps are kept so that
     * switching back to Ordered restores the original order.
     *
     * @throws Exception if the manifest cannot be written, loaded or saved
     */
    @Test
    public void saveLoadRoundTripKeepsStepsFormatAndSettings() throws Exception {
        VpkBuildManifest manifest = VpkBuildManifest.load(writeTemporaryFile("old.json", OLD_MANIFEST));
        manifest.setFormat(VpkBuildManifest.Format.UNORDERED);
        manifest.addSetting("/settings/general_settings__sys.json");

        File saved = new File(temporaryFolder.getRoot(), "saved.json");
        manifest.save(saved);
        VpkBuildManifest reloaded = VpkBuildManifest.load(saved);

        assertEquals(VpkBuildManifest.Format.UNORDERED, reloaded.getFormat());
        assertEquals(VpkBuildManifest.Format.UNORDERED, reloaded.resolvedFormat());
        assertEquals(List.of("/settings/general_settings__sys.json"), reloaded.getSettings());
        assertEquals("steps survive Unordered so switching back restores the order",
                "00020", reloaded.getComponents().get(1).getStep());

        reloaded.setFormat(VpkBuildManifest.Format.ORDERED);
        assertEquals(VpkBuildManifest.Format.ORDERED, reloaded.resolvedFormat());
        assertEquals("00010", reloaded.getComponents().get(0).getStep());
    }

    /**
     * A manifest saved with the new fields still loads in an older plugin, keeping its name and steps.
     * The older plugin is mirrored by the same mapper configuration and a class without the new fields.
     *
     * @throws Exception if the manifest cannot be written, loaded, saved or read back
     */
    @Test
    public void newManifestStillLoadsWhenNewFieldsAreUnknown() throws Exception {
        VpkBuildManifest manifest = VpkBuildManifest.load(writeTemporaryFile("old.json", OLD_MANIFEST));
        manifest.setFormat(VpkBuildManifest.Format.UNORDERED);
        manifest.addSetting("/settings/general_settings__sys.json");
        File saved = new File(temporaryFolder.getRoot(), "saved.json");
        manifest.save(saved);

        ObjectMapper oldMapper = new ObjectMapper();
        oldMapper.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        LegacyManifest legacy = oldMapper.readValue(saved, LegacyManifest.class);

        assertEquals("OLD_PACKAGE", legacy.name);
        assertEquals(2, legacy.components.size());
        assertEquals("00020", legacy.components.get(1).step);
    }

    /** Field set of VpkBuildManifest before the Unordered feature. */
    public static class LegacyManifest {
        public String name;
        public String author;
        public String description;
        public String summary;
        public Integer vault;
        public String packageType;
        public List<LegacyComponent> components;
        public Object javaSdk;
        public Object webSdk;
    }

    /** Field set of a {@code VpkBuildManifest} component before the Unordered feature. */
    public static class LegacyComponent {
        public String path;
        public String step;
    }

    /**
     * Saving reports failure instead of hiding it, so the Design Package dialog can keep the user's
     * edits; here the target is a folder, which cannot be written as a file.
     *
     * @throws Exception if the temporary folder cannot be created
     */
    @Test
    public void saveReportsFailure() throws Exception {
        File folder = temporaryFolder.newFolder("not-a-file.json");

        assertFalse(new VpkBuildManifest().save(folder));
    }

    /**
     * A manifest saved and loaded again keeps non-ASCII text, because both directions use UTF-8
     * whatever the platform's default encoding is.
     *
     * @throws Exception if the temporary file cannot be written
     */
    @Test
    public void saveAndLoadKeepNonAsciiText() throws Exception {
        VpkBuildManifest manifest = new VpkBuildManifest();
        manifest.setDescription("Étude – Überprüfung 検証");
        File file = new File(temporaryFolder.getRoot(), "unicode.json");

        assertTrue(manifest.save(file));
        assertEquals("Étude – Überprüfung 検証", VpkBuildManifest.load(file).getDescription());
    }
}
