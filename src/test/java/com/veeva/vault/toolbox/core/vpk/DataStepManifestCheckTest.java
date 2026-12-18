package com.veeva.vault.toolbox.core.vpk;

import com.veeva.vault.toolbox.core.models.CsvDataStep;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Tests for {@link DataStepManifestCheck}, which validates the {@code <datatype>} and {@code <action>}
 * of a CSV data-step manifest.
 *
 * <p>Each case mirrors a result from a 26R3 Vault's Validate Package endpoint (2026-12-10), so the check
 * flags exactly what Vault rejects and nothing it accepts.
 */
public class DataStepManifestCheckTest {

    /** Scratch directory for the manifest files used by the file-form test. */
    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();

    /**
     * Creates a data step for the {@code basket__c} object.
     *
     * @param dataType value of {@code <datatype>}, possibly {@code null}
     * @param action value of {@code <action>}, possibly {@code null}
     * @return the data step
     */
    private static CsvDataStep dataStep(String dataType, String action) {
        CsvDataStep step = new CsvDataStep();
        step.setObject("basket__c");
        step.setDataType(dataType);
        step.setAction(action);
        return step;
    }

    /**
     * Checks a {@code basket__c} data step with the given data type and action.
     *
     * @param dataType value of {@code <datatype>}, possibly {@code null}
     * @param action value of {@code <action>}, possibly {@code null}
     * @return the problems reported for the data step; empty when Vault accepts it
     */
    private static List<String> problems(String dataType, String action) {
        return DataStepManifestCheck.findProblems(dataStep(dataType, action));
    }

    /** The data types Vault accepts, {@code Object}, {@code Users} and {@code Groups}, raise no problem. */
    @Test
    public void acceptsEveryDataTypeVaultAccepts() {
        assertEquals(List.of(), problems("Object", "Create"));
        assertEquals(List.of(), problems("Users", "Create"));
        assertEquals(List.of(), problems("Groups", "Create"));
    }

    /** Vault accepts every valid action in any letter case, so none raises a problem. */
    @Test
    public void acceptsActionsInAnyCase() {
        for (String action : List.of("Create", "create", "CREATE", "Update", "Upsert", "upsert", "Delete")) {
            assertEquals(action, List.of(), problems("Object", action));
        }
    }

    /** Whitespace around the data type and action is ignored. */
    @Test
    public void ignoresSurroundingWhitespace() {
        assertEquals(List.of(), problems(" Object ", "\nCreate\n"));
    }

    /** Vault accepts an Upsert without {@code <idparam>} and a Create with one, so neither raises a problem. */
    @Test
    public void doesNotCheckIdParam() {
        CsvDataStep upsertWithoutIdParam = dataStep("Object", "Upsert");
        upsertWithoutIdParam.setIdParam("");
        assertEquals(List.of(), DataStepManifestCheck.findProblems(upsertWithoutIdParam));

        CsvDataStep createWithIdParam = dataStep("Object", "Create");
        createWithIdParam.setIdParam("name__v");
        assertEquals(List.of(), DataStepManifestCheck.findProblems(createWithIdParam));
    }

    /** Vault rejects a known data type in the wrong case; the problem names the exact case required. */
    @Test
    public void rejectsDataTypeInWrongCase() {
        assertEquals(List.of("<datatype> is 'object'. Vault requires the exact case: Object."),
                problems("object", "Create"));
        assertEquals(List.of("<datatype> is 'USERS'. Vault requires the exact case: Users."),
                problems("USERS", "Create"));
    }

    /** Vault rejects a data type other than Object, Users or Groups. */
    @Test
    public void rejectsUnknownDataType() {
        assertEquals(List.of("<datatype> 'Document' is not valid. Use Object, Users, or Groups."),
                problems("Document", "Create"));
    }

    /** Vault rejects a {@code null} or blank data type. */
    @Test
    public void rejectsMissingDataType() {
        assertEquals(List.of("<datatype> is missing. Use Object."), problems(null, "Create"));
        assertEquals(List.of("<datatype> is missing. Use Object."), problems("  ", "Create"));
    }

    /** Vault rejects an action other than Create, Update, Upsert or Delete. */
    @Test
    public void rejectsInvalidAction() {
        assertEquals(List.of("<action> 'Insert' is not valid. Use Create, Update, Upsert, or Delete."),
                problems("Object", "Insert"));
    }

    /** Vault rejects a {@code null} action. */
    @Test
    public void rejectsMissingAction() {
        assertEquals(List.of("<action> is missing. Use Create, Update, Upsert, or Delete."),
                problems("Object", null));
    }

    /** An invalid data type and action are reported together, as are both missing values of a {@code null} step. */
    @Test
    public void reportsBothProblemsTogether() {
        assertEquals(2, problems("object", "Insert").size());
        assertEquals(2, DataStepManifestCheck.findProblems((CsvDataStep) null).size());
    }

    /**
     * Checking a manifest file reports nothing for a valid file, prefixes each problem with the file path,
     * and reports a file that cannot be parsed as XML.
     *
     * @throws Exception if a manifest file cannot be written
     */
    @Test
    public void fileFormPrefixesPathAndReportsParseFailures() throws Exception {
        File good = temporaryFolder.newFile("good.xml");
        Files.writeString(good.toPath(), "<stepheader><datastepheader><object>a__c</object>"
                + "<datatype>Object</datatype><action>Create</action></datastepheader></stepheader>", StandardCharsets.UTF_8);
        assertEquals(List.of(), DataStepManifestCheck.findProblems(good));

        File bad = temporaryFolder.newFile("bad.xml");
        Files.writeString(bad.toPath(), "<stepheader><datastepheader><object>a__c</object>"
                + "<datatype>object</datatype><action>Create</action></datastepheader></stepheader>", StandardCharsets.UTF_8);
        assertEquals(List.of(bad.getPath() + ": <datatype> is 'object'. Vault requires the exact case: Object."),
                DataStepManifestCheck.findProblems(bad));

        File broken = temporaryFolder.newFile("broken.xml");
        Files.writeString(broken.toPath(), "<stepheader><datastepheader>", StandardCharsets.UTF_8);
        List<String> brokenProblems = DataStepManifestCheck.findProblems(broken);
        assertEquals(1, brokenProblems.size());
        assertTrue(brokenProblems.get(0), brokenProblems.get(0).startsWith(broken.getPath() + ": could not parse XML manifest"));
    }
}
