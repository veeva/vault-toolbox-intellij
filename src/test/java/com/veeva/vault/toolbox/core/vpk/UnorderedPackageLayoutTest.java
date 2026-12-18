package com.veeva.vault.toolbox.core.vpk;

import com.fasterxml.jackson.dataformat.xml.XmlMapper;
import com.veeva.vault.toolbox.core.models.CsvManifest;
import com.veeva.vault.toolbox.core.utils.Checksum;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Tests for {@link UnorderedPackageLayout}, which validates MDL, CSV and settings inputs, plans the
 * Unordered package tree and writes it to a build directory.
 */
public class UnorderedPackageLayoutTest {

    /** Scratch directory for the input files and the written build directories. */
    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();

    /**
     * A path the caller could not resolve becomes a {@code "Missing file: <path>"} error.
     */
    @Test
    public void plan_missingPath_addsError() {
        UnorderedPackageLayout.Inputs inputs = new UnorderedPackageLayout.Inputs(
                List.of(), List.of(), List.of(), List.of("some/path/Object.foo__c.mdl"), false, false);

        UnorderedPackageLayout.Plan plan = UnorderedPackageLayout.plan(inputs);

        assertTrue(plan.hasErrors());
        assertTrue(plan.errors().stream().anyMatch(error -> error.equals("Missing file: some/path/Object.foo__c.mdl")));
    }

    /**
     * An MDL file that does not exist on disk becomes a missing-file error naming its path.
     *
     * @throws IOException if a fixture file cannot be written
     */
    @Test
    public void plan_mdlFileDoesNotExistOnDisk_addsMissingFileError() throws IOException {
        File root = temporaryFolder.newFolder("root");
        File mdlFile = new File(root, "does-not-exist/Object.foo__c.mdl");

        UnorderedPackageLayout.Inputs inputs = new UnorderedPackageLayout.Inputs(
                List.of(mdlFile), List.of(), List.of(), List.of(), false, false);

        UnorderedPackageLayout.Plan plan = UnorderedPackageLayout.plan(inputs);

        assertTrue(plan.hasErrors());
        assertTrue(plan.errors().stream().anyMatch(error -> error.contains("Missing file") && error.contains(mdlFile.getPath())));
    }

    /**
     * An MDL command whose header cannot be parsed is an error naming the file and the command number.
     *
     * @throws IOException if a fixture file cannot be written
     */
    @Test
    public void plan_unparseableMdlHeader_addsErrorNamingFileAndCommandIndex() throws IOException {
        File root = temporaryFolder.newFolder("root");
        File mdlFile = writeFile(root, "garbage.mdl", "this is not valid mdl at all;");

        UnorderedPackageLayout.Plan plan = planWithMdl(mdlFile);

        assertTrue(plan.hasErrors());
        assertTrue(plan.errors().stream().anyMatch(error ->
                error.contains(mdlFile.getPath()) && error.contains("command #1") && error.toLowerCase().contains("parse")));
    }

    /**
     * The same {@code Type.name} in two files is an error naming both files and suggesting the Ordered
     * format.
     *
     * @throws IOException if a fixture file cannot be written
     */
    @Test
    public void plan_duplicateComponentAcrossFiles_addsError() throws IOException {
        File root = temporaryFolder.newFolder("root");
        File first = writeFile(root, "a/Object.sample__c.mdl", "DROP Object sample__c;");
        File second = writeFile(root, "b/Object.sample__c.mdl", "RECREATE Object sample__c (label('Sample'));");

        UnorderedPackageLayout.Plan plan = UnorderedPackageLayout.plan(new UnorderedPackageLayout.Inputs(
                List.of(first, second), List.of(), List.of(), List.of(), false, false));

        assertTrue(plan.hasErrors());
        assertTrue(plan.errors().stream().anyMatch(error ->
                error.contains("Duplicate component") && error.contains("Object.sample__c")
                        && error.contains(first.getPath()) && error.contains(second.getPath())
                        && error.contains("Ordered format")));
    }

    /**
     * The same component written with a different type case is still a duplicate, because both
     * would write to the same folder on a case-insensitive file system.
     *
     * @throws IOException if a fixture file cannot be written
     */
    @Test
    public void plan_duplicateComponentDifferingOnlyInCase_addsError() throws IOException {
        File root = temporaryFolder.newFolder("root");
        File first = writeFile(root, "a/first.mdl", "RECREATE Object sample__c (label('Sample'));");
        File second = writeFile(root, "b/second.mdl", "ALTER object SAMPLE__C (label('Sample'));");

        UnorderedPackageLayout.Plan plan = UnorderedPackageLayout.plan(new UnorderedPackageLayout.Inputs(
                List.of(first, second), List.of(), List.of(), List.of(), false, false));

        assertTrue(plan.errors().toString(), plan.errors().stream().anyMatch(error -> error.contains("Duplicate component")));
    }

    /**
     * An MDL file with no commands is an error instead of silently adding nothing.
     *
     * @throws IOException if a fixture file cannot be written
     */
    @Test
    public void plan_mdlFileWithoutCommands_addsError() throws IOException {
        File root = temporaryFolder.newFolder("root");
        File empty = writeFile(root, "a/empty.mdl", "   \n");

        UnorderedPackageLayout.Plan plan = UnorderedPackageLayout.plan(new UnorderedPackageLayout.Inputs(
                List.of(empty), List.of(), List.of(), List.of(), false, false));

        assertTrue(plan.errors().toString(), plan.errors().stream()
                .anyMatch(error -> error.contains(empty.getPath()) && error.contains("no MDL commands")));
    }

    /**
     * Spaces around the {@code <object>} value are not carried into the dataset folder name, and a
     * header-only CSV gets a record count of zero.
     *
     * @throws Exception if a fixture file cannot be written or the manifest cannot be read
     */
    @Test
    public void plan_dataObjectIsTrimmedAndEmptyCsvCountsZero() throws Exception {
        File root = temporaryFolder.newFolder("root");
        File csv = writeFile(root, "d/empty.csv", "");
        writeFile(root, "d/empty.xml", "<stepheader><label>x</label><datastepheader>"
                + "<object> product__v </object><datatype>Object</datatype><action>Create</action>"
                + "</datastepheader></stepheader>");

        UnorderedPackageLayout.Plan plan = UnorderedPackageLayout.plan(new UnorderedPackageLayout.Inputs(
                List.of(), List.of(csv), List.of(), List.of(), false, false));

        assertFalse(plan.errors().toString(), plan.hasErrors());
        UnorderedPackageLayout.PlannedEntry xmlEntry = plan.entries().stream()
                .filter(entry -> entry.kind() == UnorderedPackageLayout.PlannedEntry.Kind.DATA_XML)
                .findFirst().orElseThrow();
        assertEquals("data/DSET-00001-product__v/DSET-00001-product__v.xml", xmlEntry.targetPath());
        CsvManifest manifest = new XmlMapper().readValue(xmlEntry.bytes(), CsvManifest.class);
        assertEquals("product__v", manifest.getCsvDataStep().getObject());
        assertEquals(Integer.valueOf(0), manifest.getCsvDataStep().getRecordCount());
    }

    /** Only lowercase {@code <type>__<namespace>.json} names are Vault settings file names. */
    @Test
    public void isSettingsFileName_acceptsOnlySettingsTypeNames() {
        assertTrue(UnorderedPackageLayout.isSettingsFileName("general_settings__sys.json"));
        assertFalse(UnorderedPackageLayout.isSettingsFileName("package.json"));
        assertFalse(UnorderedPackageLayout.isSettingsFileName("tsconfig.json"));
        assertFalse(UnorderedPackageLayout.isSettingsFileName("general_settings__sys.mdl"));
    }

    /**
     * The same {@code Type.name} twice in one file is a duplicate-component error.
     *
     * @throws IOException if a fixture file cannot be written
     */
    @Test
    public void plan_duplicateComponentWithinSameFile_addsError() throws IOException {
        File root = temporaryFolder.newFolder("root");
        File mdlFile = writeFile(root, "Object.sample__c.mdl",
                "RECREATE Object sample__c (label('Sample'));\nDROP Object sample__c;");

        UnorderedPackageLayout.Plan plan = planWithMdl(mdlFile);

        assertTrue(plan.hasErrors());
        assertTrue(plan.errors().stream().anyMatch(error -> error.contains("Duplicate component")
                && error.contains("Object.sample__c")));
    }

    /**
     * A single-command file whose name differs from its MDL header gets a warning naming the file, the
     * file-name component and the header component, but no error.
     *
     * @throws IOException if a fixture file cannot be written
     */
    @Test
    public void plan_filenameMismatchSingleCommand_addsWarning() throws IOException {
        File root = temporaryFolder.newFolder("root");
        File mdlFile = writeFile(root, "Object.wrong_name__c.mdl", "RECREATE Object sample__c (label('Sample'));");

        UnorderedPackageLayout.Plan plan = planWithMdl(mdlFile);

        assertFalse(plan.hasErrors());
        assertTrue(plan.warnings().stream().anyMatch(warning ->
                warning.contains(mdlFile.getPath())
                        && warning.contains("Object.wrong_name__c")
                        && warning.contains("Object.sample__c")));
    }

    /**
     * A single-command file whose name matches its MDL header gets no warning.
     *
     * @throws IOException if a fixture file cannot be written
     */
    @Test
    public void plan_filenameMatchesHeader_noWarning() throws IOException {
        File root = temporaryFolder.newFolder("root");
        File mdlFile = writeFile(root, "Object.sample__c.mdl", "RECREATE Object sample__c (label('Sample'));");

        UnorderedPackageLayout.Plan plan = planWithMdl(mdlFile);

        assertFalse(plan.hasErrors());
        assertTrue(plan.warnings().isEmpty());
    }

    /**
     * A multi-command file is not checked against its file name, so a mismatch gives no warning.
     *
     * @throws IOException if a fixture file cannot be written
     */
    @Test
    public void plan_multiCommandFile_noFilenameWarningEvenIfMismatch() throws IOException {
        File root = temporaryFolder.newFolder("root");
        File mdlFile = writeFile(root, "Object.wrong_name__c.mdl",
                "RECREATE Object sample__c (label('Sample'));\nRECREATE Picklist shape__c (label('Shape'));");

        UnorderedPackageLayout.Plan plan = planWithMdl(mdlFile);

        assertFalse(plan.hasErrors());
        assertTrue(plan.warnings().isEmpty());
    }

    /**
     * More than 1000 components is an error stating the count and the limit.
     *
     * @throws IOException if a fixture file cannot be written
     */
    @Test
    public void plan_moreThan1000Components_addsError() throws IOException {
        File root = temporaryFolder.newFolder("root");
        StringBuilder mdl = new StringBuilder();
        for (int i = 0; i < 1001; i++) {
            mdl.append("RECREATE Picklist value").append(i).append("__c (label('V")
                    .append(i).append("'));\n");
        }
        File mdlFile = writeFile(root, "many.mdl", mdl.toString());

        UnorderedPackageLayout.Plan plan = planWithMdl(mdlFile);

        assertTrue(plan.hasErrors());
        assertTrue(plan.errors().stream().anyMatch(error -> error.contains("1001") && error.contains("1000")));
    }

    /**
     * A CSV data file without a sibling {@code .xml} manifest is an error naming the CSV.
     *
     * @throws IOException if a fixture file cannot be written
     */
    @Test
    public void plan_csvWithoutXml_addsError() throws IOException {
        File root = temporaryFolder.newFolder("root");
        File csvFile = writeFile(root, "account_data.csv", "id,name\n1,Acme\n");

        UnorderedPackageLayout.Plan plan = UnorderedPackageLayout.plan(new UnorderedPackageLayout.Inputs(
                List.of(), List.of(csvFile), List.of(), List.of(), false, false));

        assertTrue(plan.hasErrors());
        assertTrue(plan.errors().stream().anyMatch(error -> error.contains(csvFile.getPath()) && error.contains("sibling")));
    }

    /**
     * A data manifest with an empty {@code <object>} is an error naming the manifest.
     *
     * @throws IOException if a fixture file cannot be written
     */
    @Test
    public void plan_xmlWithoutObject_addsError() throws IOException {
        File root = temporaryFolder.newFolder("root");
        File csvFile = writeFile(root, "account_data.csv", "id,name\n1,Acme\n");
        writeFile(root, "account_data.xml", "<stepheader><label>x</label><datastepheader>"
                + "<object></object></datastepheader></stepheader>");

        UnorderedPackageLayout.Plan plan = UnorderedPackageLayout.plan(new UnorderedPackageLayout.Inputs(
                List.of(), List.of(csvFile), List.of(), List.of(), false, false));

        assertTrue(plan.hasErrors());
        assertTrue(plan.errors().stream().anyMatch(error -> error.contains("account_data.xml") && error.contains("<object>")));
    }

    /**
     * A settings file that is not valid JSON is an error naming the file.
     *
     * @throws IOException if a fixture file cannot be written
     */
    @Test
    public void plan_settingsInvalidJson_addsError() throws IOException {
        File root = temporaryFolder.newFolder("root");
        File settingsFile = writeFile(root, "my_setting__c.json", "{ not valid json");

        UnorderedPackageLayout.Plan plan = UnorderedPackageLayout.plan(new UnorderedPackageLayout.Inputs(
                List.of(), List.of(), List.of(settingsFile), List.of(), false, false));

        assertTrue(plan.hasErrors());
        assertTrue(plan.errors().stream().anyMatch(error -> error.contains(settingsFile.getPath()) && error.contains("JSON")));
    }

    /**
     * A settings file whose name is not a valid component name is an error naming the file.
     *
     * @throws IOException if a fixture file cannot be written
     */
    @Test
    public void plan_settingsInvalidStem_addsError() throws IOException {
        File root = temporaryFolder.newFolder("root");
        File settingsFile = writeFile(root, "NotAValidStem.json", "{}");

        UnorderedPackageLayout.Plan plan = UnorderedPackageLayout.plan(new UnorderedPackageLayout.Inputs(
                List.of(), List.of(), List.of(settingsFile), List.of(), false, false));

        assertTrue(plan.hasErrors());
        assertTrue(plan.errors().stream().anyMatch(error -> error.contains(settingsFile.getPath())));
    }

    /**
     * Two settings files with the same name in different folders are an error naming both files.
     *
     * @throws IOException if a fixture file cannot be written
     */
    @Test
    public void plan_settingsDuplicateStem_addsError() throws IOException {
        File root = temporaryFolder.newFolder("root");
        File first = writeFile(root, "a/my_setting__c.json", "{\"a\":1}");
        File second = writeFile(root, "b/my_setting__c.json", "{\"a\":2}");

        UnorderedPackageLayout.Plan plan = UnorderedPackageLayout.plan(new UnorderedPackageLayout.Inputs(
                List.of(), List.of(), List.of(first, second), List.of(), false, false));

        assertTrue(plan.hasErrors());
        assertTrue(plan.errors().stream().anyMatch(error -> error.contains("Duplicate settings file")
                && error.contains(first.getPath()) && error.contains(second.getPath())));
    }

    /**
     * A settings file becomes a single {@code settings/<name>.json} entry with its original bytes.
     *
     * @throws IOException if a fixture file cannot be written
     */
    @Test
    public void plan_settingsPath_producesSettingsJsonEntry() throws IOException {
        File root = temporaryFolder.newFolder("root");
        File settingsFile = writeFile(root, "my_setting__c.json", "{\"a\":1}");

        UnorderedPackageLayout.Plan plan = UnorderedPackageLayout.plan(new UnorderedPackageLayout.Inputs(
                List.of(), List.of(), List.of(settingsFile), List.of(), false, false));

        assertFalse(plan.hasErrors());
        assertEquals(1, plan.entries().size());
        UnorderedPackageLayout.PlannedEntry entry = plan.entries().get(0);
        assertEquals("settings/my_setting__c.json", entry.targetPath());
        assertEquals(UnorderedPackageLayout.PlannedEntry.Kind.SETTINGS, entry.kind());
        assertArrayEquals("{\"a\":1}".getBytes(StandardCharsets.UTF_8), entry.bytes());
    }

    /**
     * Inputs with no files and no SDK content are a "Nothing to package" error.
     */
    @Test
    public void plan_nothingToPackage_addsError() {
        UnorderedPackageLayout.Plan plan = UnorderedPackageLayout.plan(new UnorderedPackageLayout.Inputs(
                List.of(), List.of(), List.of(), List.of(), false, false));

        assertTrue(plan.hasErrors());
        assertTrue(plan.errors().stream().anyMatch(error -> error.contains("Nothing to package")));
    }

    /**
     * Java SDK content alone is something to package, so there is no "Nothing to package" error.
     */
    @Test
    public void plan_nothingButHasJavaSdk_noNothingToPackageError() {
        UnorderedPackageLayout.Plan plan = UnorderedPackageLayout.plan(new UnorderedPackageLayout.Inputs(
                List.of(), List.of(), List.of(), List.of(), true, false));

        assertFalse(plan.errors().stream().anyMatch(error -> error.contains("Nothing to package")));
    }

    /**
     * Each CSV becomes a numbered data set ({@code DSET-00001}, {@code DSET-00002}, ...) named after its
     * object. The rewritten manifest gets a new label, the CSV checksum and the CSV record count, and keeps
     * every other field, including unknown elements such as {@code <attachments>}.
     *
     * @throws Exception if a fixture file cannot be written or a manifest cannot be read
     */
    @Test
    public void plan_datasetNumberingAndXmlRewrite_preservesOtherFieldsAndRecomputesLabelChecksumRecordCount()
            throws Exception {
        File root = temporaryFolder.newFolder("root");
        File firstCsv = writeFile(root, "a/account_data.csv", "id,name\n1,Acme\n2,Globex\n");
        writeFile(root, "a/account_data.xml", "<stepheader>"
                + "<label>Account Data</label>"
                + "<steprequired>false</steprequired>"
                + "<checksum>placeholder</checksum>"
                + "<datastepheader>"
                + "<object>account__v</object>"
                + "<idparam>external_id__c</idparam>"
                + "<datatype>Object</datatype>"
                + "<action>upsert</action>"
                + "<recordmigrationmode>false</recordmigrationmode>"
                + "<recordcount>0</recordcount>"
                + "<attachments><recordattachment>false</recordattachment></attachments>"
                + "</datastepheader>"
                + "</stepheader>");

        File secondCsv = writeFile(root, "b/course_section.csv", "id,name\n1,Math\n2,Science\n3,Art\n");
        writeFile(root, "b/course_section.xml", "<stepheader>"
                + "<label>Course Section</label>"
                + "<checksum>placeholder</checksum>"
                + "<datastepheader>"
                + "<object>course_section__c</object>"
                + "<datatype>Object</datatype>"
                + "<action>Create</action>"
                + "<recordcount>0</recordcount>"
                + "</datastepheader>"
                + "</stepheader>");

        UnorderedPackageLayout.Plan plan = UnorderedPackageLayout.plan(new UnorderedPackageLayout.Inputs(
                List.of(), List.of(firstCsv, secondCsv), List.of(), List.of(), false, false));

        assertFalse(String.join("; ", plan.errors()), plan.hasErrors());

        List<UnorderedPackageLayout.PlannedEntry> xmlEntries = plan.entries().stream()
                .filter(entry -> entry.kind() == UnorderedPackageLayout.PlannedEntry.Kind.DATA_XML)
                .collect(Collectors.toList());
        assertEquals(2, xmlEntries.size());

        UnorderedPackageLayout.PlannedEntry firstXml = xmlEntries.get(0);
        assertEquals("DSET-00001", firstXml.datasetId());
        assertEquals("account__v", firstXml.datasetObject());
        assertEquals("data/DSET-00001-account__v/DSET-00001-account__v.xml", firstXml.targetPath());

        CsvManifest firstManifest = new XmlMapper().readValue(firstXml.bytes(), CsvManifest.class);
        assertEquals("DSET-00001-account__v", firstManifest.getLabel());
        assertEquals(Checksum.getMd5(firstCsv), firstManifest.getChecksum());
        assertEquals(Integer.valueOf(2), firstManifest.getCsvDataStep().getRecordCount());
        assertEquals("account__v", firstManifest.getCsvDataStep().getObject());
        assertEquals("external_id__c", firstManifest.getCsvDataStep().getIdParam());
        assertEquals("Object", firstManifest.getCsvDataStep().getDataType());
        assertEquals("upsert", firstManifest.getCsvDataStep().getAction());
        assertEquals(Boolean.FALSE, firstManifest.getCsvDataStep().getRecordMigrationMode());
        assertTrue("expected unknown <attachments> element to survive",
                firstManifest.getCsvDataStep().getProperties().containsKey("attachments"));

        UnorderedPackageLayout.PlannedEntry secondXml = xmlEntries.get(1);
        assertEquals("DSET-00002", secondXml.datasetId());
        assertEquals("course_section__c", secondXml.datasetObject());
        assertEquals("data/DSET-00002-course_section__c/DSET-00002-course_section__c.xml", secondXml.targetPath());

        CsvManifest secondManifest = new XmlMapper().readValue(secondXml.bytes(), CsvManifest.class);
        assertEquals("DSET-00002-course_section__c", secondManifest.getLabel());
        assertEquals(Checksum.getMd5(secondCsv), secondManifest.getChecksum());
        assertEquals(Integer.valueOf(3), secondManifest.getCsvDataStep().getRecordCount());

        UnorderedPackageLayout.PlannedEntry firstCsvEntry = plan.entries().stream()
                .filter(entry -> entry.kind() == UnorderedPackageLayout.PlannedEntry.Kind.DATA_CSV)
                .findFirst().orElseThrow();
        assertEquals("data/DSET-00001-account__v/DSET-00001-account__v.csv", firstCsvEntry.targetPath());
        assertArrayEquals(Files.readAllBytes(firstCsv.toPath()), firstCsvEntry.bytes());
    }

    /**
     * A component's {@code .md5} file contains the MDL checksum, a space and {@code Type.name}.
     *
     * @throws IOException if a fixture file cannot be written
     */
    @Test
    public void plan_md5ContentFormat_matchesHexAndStem() throws IOException {
        File root = temporaryFolder.newFolder("root");
        File mdlFile = writeFile(root, "Object.sample__c.mdl", "RECREATE Object sample__c (label('Sample'));");

        UnorderedPackageLayout.Plan plan = planWithMdl(mdlFile);
        assertFalse(plan.hasErrors());

        UnorderedPackageLayout.PlannedEntry mdlEntry = findEntry(plan, UnorderedPackageLayout.PlannedEntry.Kind.COMPONENT_MDL);
        UnorderedPackageLayout.PlannedEntry md5Entry = findEntry(plan, UnorderedPackageLayout.PlannedEntry.Kind.COMPONENT_MD5);

        String expectedMd5 = Checksum.getMd5(new String(mdlEntry.bytes(), StandardCharsets.UTF_8));
        String actualMd5Content = new String(md5Entry.bytes(), StandardCharsets.UTF_8);
        assertEquals(expectedMd5 + " Object.sample__c", actualMd5Content);
        assertEquals("components/Object/sample__c/sample__c.md5", md5Entry.targetPath());
    }

    /**
     * A single-command MDL file's sibling {@code .dep} file is copied next to the component as {@code
     * <name>.dep}.
     *
     * @throws IOException if a fixture file cannot be written
     */
    @Test
    public void plan_singleCommandWithSiblingDep_copiesDep() throws IOException {
        File root = temporaryFolder.newFolder("root");
        File mdlFile = writeFile(root, "Object.sample__c.mdl", "RECREATE Object sample__c (label('Sample'));");
        File dependencyFile = writeFile(root, "Object.sample__c.dep", "dependency-content");

        UnorderedPackageLayout.Plan plan = planWithMdl(mdlFile);

        assertFalse(plan.hasErrors());
        UnorderedPackageLayout.PlannedEntry dependencyEntry = findEntry(plan, UnorderedPackageLayout.PlannedEntry.Kind.COMPONENT_DEPENDENCY);
        assertEquals("components/Object/sample__c/sample__c.dep", dependencyEntry.targetPath());
        assertEquals(dependencyFile, dependencyEntry.sourceFile());
        assertNull(dependencyEntry.bytes());
    }

    /**
     * A multi-command MDL file's sibling {@code .dep} file is not copied, and a warning names the MDL file.
     *
     * @throws IOException if a fixture file cannot be written
     */
    @Test
    public void plan_multiCommandWithSiblingDep_notCopiedAndWarns() throws IOException {
        File root = temporaryFolder.newFolder("root");
        File mdlFile = writeFile(root, "multi.mdl",
                "RECREATE Object sample__c (label('Sample'));\nRECREATE Picklist shape__c (label('Shape'));");
        writeFile(root, "multi.dep", "dependency-content");

        UnorderedPackageLayout.Plan plan = planWithMdl(mdlFile);

        assertFalse(plan.hasErrors());
        assertTrue(plan.entries().stream().noneMatch(entry -> entry.kind() == UnorderedPackageLayout.PlannedEntry.Kind.COMPONENT_DEPENDENCY));
        assertTrue(plan.warnings().stream().anyMatch(warning -> warning.contains(mdlFile.getPath()) && warning.contains(".dep")));
    }

    /**
     * A single-command MDL file without a sibling {@code .dep} file gets no {@code .dep} entry.
     *
     * @throws IOException if a fixture file cannot be written
     */
    @Test
    public void plan_singleCommandWithNoSiblingDep_noDepEntry() throws IOException {
        File root = temporaryFolder.newFolder("root");
        File mdlFile = writeFile(root, "Object.sample__c.mdl", "RECREATE Object sample__c (label('Sample'));");

        UnorderedPackageLayout.Plan plan = planWithMdl(mdlFile);

        assertFalse(plan.hasErrors());
        assertTrue(plan.entries().stream().noneMatch(entry -> entry.kind() == UnorderedPackageLayout.PlannedEntry.Kind.COMPONENT_DEPENDENCY));
    }

    /**
     * The described tree lists target paths in sorted order, regardless of input order.
     *
     * @throws IOException if a fixture file cannot be written
     */
    @Test
    public void targetPaths_areSorted() throws IOException {
        File root = temporaryFolder.newFolder("root");
        File zzzPicklistFile = writeFile(root, "Picklist.zzz__c.mdl", "RECREATE Picklist zzz__c (label('Z'));");
        File aaaPicklistFile = writeFile(root, "Picklist.aaa__c.mdl", "RECREATE Picklist aaa__c (label('A'));");

        UnorderedPackageLayout.Plan plan = UnorderedPackageLayout.plan(new UnorderedPackageLayout.Inputs(
                List.of(zzzPicklistFile, aaaPicklistFile), List.of(), List.of(), List.of(), false, false));

        assertFalse(plan.hasErrors());
        List<String> tree = plan.targetPaths();
        List<String> sorted = new ArrayList<>(tree);
        sorted.sort(String::compareTo);
        assertEquals(sorted, tree);
        assertTrue(tree.get(0).contains("aaa__c"));
    }

    /**
     * Planning from a deploy directory flattens numbered step folders, consumes sidecars silently and
     * lists unrelated files as skipped. The directory holds:
     * <ul>
     *   <li>a single-command MDL file with its own {@code .md5} sidecar, consumed silently;</li>
     *   <li>a multi-command MDL file with a step-manifest {@code .xml} sidecar, consumed silently;</li>
     *   <li>a data CSV with its sibling {@code .xml} manifest, consumed as a data file rather than skipped;</li>
     *   <li>files that are skipped: an unrelated {@code readme.txt} and an orphan {@code .xml} with no
     *       {@code .mdl} or {@code .csv} sibling.</li>
     * </ul>
     *
     * @throws IOException if a fixture file cannot be written
     */
    @Test
    public void planFromDeployDirectory_numberedFoldersSkippedFilesAndSilentSidecars() throws IOException {
        File deployDirectory = temporaryFolder.newFolder("deploy");

        writeFile(deployDirectory, "00010/Picklist.color__c.mdl", "RECREATE Picklist color__c (label('Color'));");
        writeFile(deployDirectory, "00010/Picklist.color__c.md5", "deadbeef Picklist.color__c");

        writeFile(deployDirectory, "00020/Object.sample__c.mdl",
                "RECREATE Object sample__c (label('Sample'));\nRECREATE Picklist shape__c (label('Shape'));");
        writeFile(deployDirectory, "00020/Object.sample__c.xml", "<stepheader><label>x</label></stepheader>");

        writeFile(deployDirectory, "00030/account_data.csv", "id,name\n1,Acme\n");
        writeFile(deployDirectory, "00030/account_data.xml", "<stepheader><label>x</label><datastepheader>"
                + "<object>account__v</object><datatype>Object</datatype><action>Create</action></datastepheader></stepheader>");

        writeFile(deployDirectory, "readme.txt", "just some notes");
        writeFile(deployDirectory, "00040/orphan.xml", "<stepheader/>");

        UnorderedPackageLayout.Plan plan = UnorderedPackageLayout.planFromDeployDirectory(deployDirectory, false, false);

        assertFalse(String.join("; ", plan.errors()), plan.hasErrors());
        assertEquals(3, plan.componentCount());

        assertTrue(plan.skippedFiles().contains("readme.txt"));
        assertTrue(plan.skippedFiles().contains("00040/orphan.xml"));
        assertFalse(plan.skippedFiles().stream().anyMatch(path -> path.endsWith("Picklist.color__c.md5")));
        assertFalse(plan.skippedFiles().stream().anyMatch(path -> path.endsWith("Object.sample__c.xml")));
        assertFalse(plan.skippedFiles().stream().anyMatch(path -> path.endsWith("account_data.xml")));
        assertFalse(plan.skippedFiles().stream().anyMatch(path -> path.endsWith("account_data.csv")));

        assertTrue(plan.targetPaths().contains("components/Picklist/color__c/color__c.mdl"));
        assertTrue(plan.targetPaths().contains("components/Object/sample__c/sample__c.mdl"));
        assertTrue(plan.targetPaths().contains("components/Picklist/shape__c/shape__c.mdl"));
        assertTrue(plan.targetPaths().stream().anyMatch(path -> path.startsWith("data/DSET-00001-account__v/")));
    }

    /**
     * Writing a plan creates exactly the planned file tree, with the {@code .dep}, settings and CSV files
     * copied byte for byte.
     *
     * @throws IOException if a fixture file cannot be written
     */
    @Test
    public void write_producesExactFileTreeAndBytes() throws IOException {
        File root = temporaryFolder.newFolder("root");
        File mdlFile = writeFile(root, "Object.sample__c.mdl", "RECREATE Object sample__c (label('Sample'));");
        File dependencyFile = writeFile(root, "Object.sample__c.dep", "dependency-content");
        File csvFile = writeFile(root, "account_data.csv", "id,name\n1,Acme\n2,Globex\n");
        writeFile(root, "account_data.xml", "<stepheader><label>x</label><checksum>y</checksum>"
                + "<datastepheader><object>account__v</object><datatype>Object</datatype><action>Create</action><recordcount>0</recordcount></datastepheader></stepheader>");
        File settingsFile = writeFile(root, "my_setting__c.json", "{\"a\":1}");

        UnorderedPackageLayout.Plan plan = UnorderedPackageLayout.plan(new UnorderedPackageLayout.Inputs(
                List.of(mdlFile), List.of(csvFile), List.of(settingsFile), List.of(), false, false));
        assertFalse(String.join("; ", plan.errors()), plan.hasErrors());

        File buildDirectory = temporaryFolder.newFolder("build");
        UnorderedPackageLayout.write(plan, buildDirectory);

        List<String> actualTree = listRelativePaths(buildDirectory);
        List<String> expectedTree = new ArrayList<>(plan.targetPaths());
        actualTree.sort(String::compareTo);
        expectedTree.sort(String::compareTo);
        assertEquals(expectedTree, actualTree);

        assertArrayEquals("dependency-content".getBytes(StandardCharsets.UTF_8),
                Files.readAllBytes(new File(buildDirectory, "components/Object/sample__c/sample__c.dep").toPath()));
        assertArrayEquals(Files.readAllBytes(dependencyFile.toPath()),
                Files.readAllBytes(new File(buildDirectory, "components/Object/sample__c/sample__c.dep").toPath()));
        assertArrayEquals("{\"a\":1}".getBytes(StandardCharsets.UTF_8),
                Files.readAllBytes(new File(buildDirectory, "settings/my_setting__c.json").toPath()));
        assertArrayEquals(Files.readAllBytes(csvFile.toPath()),
                Files.readAllBytes(new File(buildDirectory, "data/DSET-00001-account__v/DSET-00001-account__v.csv").toPath()));
    }

    /**
     * Writing a plan that has errors throws {@link IllegalStateException}.
     */
    @Test
    public void write_refusesPlanWithErrors() {
        UnorderedPackageLayout.Plan plan = UnorderedPackageLayout.plan(new UnorderedPackageLayout.Inputs(
                List.of(), List.of(), List.of(), List.of("missing/path.mdl"), false, false));
        assertTrue(plan.hasErrors());

        try {
            UnorderedPackageLayout.write(plan, temporaryFolder.getRoot());
            fail("expected IllegalStateException for a plan with errors");
        } catch (IllegalStateException expected) {
            assertTrue(expected.getMessage().contains("error"));
        }
    }

    /**
     * Plans a package containing only one MDL file.
     *
     * @param mdlFile MDL file to package
     * @return the resulting plan
     */
    private static UnorderedPackageLayout.Plan planWithMdl(File mdlFile) {
        return UnorderedPackageLayout.plan(new UnorderedPackageLayout.Inputs(
                List.of(mdlFile), List.of(), List.of(), List.of(), false, false));
    }

    /**
     * Returns the first planned entry of a kind, failing the test if there is none.
     *
     * @param plan plan to search
     * @param kind entry kind to find
     * @return the first entry of that kind
     */
    private static UnorderedPackageLayout.PlannedEntry findEntry(UnorderedPackageLayout.Plan plan,
                                                                  UnorderedPackageLayout.PlannedEntry.Kind kind) {
        return plan.entries().stream()
                .filter(entry -> entry.kind() == kind)
                .findFirst()
                .orElseThrow(() -> new AssertionError("No entry of kind " + kind));
    }

    /**
     * Writes UTF-8 text to a file under {@code root}, creating parent folders as needed.
     *
     * @param root base directory
     * @param relativePath path of the file relative to {@code root}
     * @param content text to write
     * @return the written file
     * @throws IOException if the file cannot be written
     */
    private static File writeFile(File root, String relativePath, String content) throws IOException {
        File file = new File(root, relativePath);
        file.getParentFile().mkdirs();
        Files.write(file.toPath(), content.getBytes(StandardCharsets.UTF_8));
        return file;
    }

    /**
     * Lists every regular file under {@code root}.
     *
     * @param root directory to walk
     * @return paths relative to {@code root}, using {@code /} separators, in walk order
     * @throws IOException if the directory cannot be walked
     */
    private static List<String> listRelativePaths(File root) throws IOException {
        List<String> paths = new ArrayList<>();
        try (Stream<java.nio.file.Path> walk = Files.walk(root.toPath())) {
            walk.filter(Files::isRegularFile)
                    .forEach(path -> paths.add(root.toPath().relativize(path).toString().replace(File.separatorChar, '/')));
        }
        return paths;
    }
}
