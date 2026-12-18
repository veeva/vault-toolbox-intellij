package com.veeva.vault.toolbox.core.vpk;

import com.fasterxml.jackson.dataformat.xml.XmlMapper;
import com.veeva.vault.toolbox.core.models.CsvDataStep;
import com.veeva.vault.toolbox.core.models.CsvManifest;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Checks a data step manifest ({@code .xml} beside a data {@code .csv}) for values Vault rejects at
 * import. The rules match what a 26R3 Vault's Validate Package endpoint returned, so the check flags
 * nothing Vault would accept:
 * <ul>
 *     <li>{@code <datatype>} is required and case-sensitive: {@code Object}, {@code Users} or {@code Groups}.</li>
 *     <li>{@code <action>} is required and case-insensitive: Create, Update, Upsert or Delete.</li>
 * </ul>
 * {@code <idparam>} is not checked: Vault accepts it empty, and accepts it with any action.
 */
public final class DataStepManifestCheck {

    /** The {@code <datatype>} values Vault accepts, compared case-sensitively. */
    static final List<String> DATA_TYPES = List.of("Object", "Users", "Groups");
    /** The {@code <action>} values Vault accepts, compared case-insensitively. */
    static final List<String> ACTIONS = List.of("Create", "Update", "Upsert", "Delete");

    /**
     * Prevents instantiation; this class only has static helpers.
     */
    private DataStepManifestCheck() {
    }

    /**
     * Checks the {@code <datatype>} and {@code <action>} values of a parsed data step.
     *
     * @param dataStep the parsed {@code <datastepheader>}, may be {@code null}
     * @return one message per problem, empty if Vault would accept the values
     */
    public static List<String> findProblems(CsvDataStep dataStep) {
        List<String> problems = new ArrayList<>();
        String dataType = dataStep != null ? trimToNull(dataStep.getDataType()) : null;
        String action = dataStep != null ? trimToNull(dataStep.getAction()) : null;

        if (dataType == null) {
            problems.add("<datatype> is missing. Use Object.");
        } else if (!DATA_TYPES.contains(dataType)) {
            String caseMatch = DATA_TYPES.stream().filter(validType -> validType.equalsIgnoreCase(dataType)).findFirst().orElse(null);
            problems.add(caseMatch != null
                    ? "<datatype> is '" + dataType + "'. Vault requires the exact case: " + caseMatch + "."
                    : "<datatype> '" + dataType + "' is not valid. Use Object, Users, or Groups.");
        }

        if (action == null) {
            problems.add("<action> is missing. Use Create, Update, Upsert, or Delete.");
        } else if (ACTIONS.stream().noneMatch(validAction -> validAction.equalsIgnoreCase(action))) {
            problems.add("<action> '" + action + "' is not valid. Use Create, Update, Upsert, or Delete.");
        }
        return problems;
    }

    /**
     * Reads a data step manifest and checks it. A file that can't be parsed is reported as a problem.
     *
     * @param xmlFile the manifest beside a data {@code .csv}
     * @return one message per problem, each prefixed with the file path; empty if the file is fine
     */
    public static List<String> findProblems(File xmlFile) {
        List<String> result = new ArrayList<>();
        CsvManifest manifest;
        try {
            manifest = new XmlMapper().readValue(xmlFile, CsvManifest.class);
        } catch (Exception parseFailure) {
            result.add(xmlFile.getPath() + ": could not parse XML manifest (" + parseFailure.getMessage() + ").");
            return result;
        }
        for (String problem : findProblems(manifest.getCsvDataStep())) {
            result.add(xmlFile.getPath() + ": " + problem);
        }
        return result;
    }

    /**
     * Trims a value and treats a blank result as missing.
     *
     * @param value the value to trim, may be {@code null}
     * @return the trimmed value, or {@code null} if it is {@code null} or blank
     */
    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
