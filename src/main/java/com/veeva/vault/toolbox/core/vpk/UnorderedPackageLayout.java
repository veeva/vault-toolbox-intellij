package com.veeva.vault.toolbox.core.vpk;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.dataformat.xml.XmlMapper;
import com.veeva.vault.toolbox.core.models.CsvDataStep;
import com.veeva.vault.toolbox.core.models.CsvManifest;
import com.veeva.vault.toolbox.core.utils.Checksum;
import com.veeva.vault.toolbox.core.utils.FileIO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Plans, validates, and writes the layout of a 26R3 <b>unordered</b> Vault package
 * ({@code step_ordered="false"}):
 * <pre>
 * components/&lt;Type&gt;/&lt;name&gt;/&lt;name&gt;.mdl   one MDL command
 * components/&lt;Type&gt;/&lt;name&gt;/&lt;name&gt;.md5   "&lt;md5&gt; &lt;Type&gt;.&lt;name&gt;"
 * components/&lt;Type&gt;/&lt;name&gt;/&lt;name&gt;.dep   (only if the source had exactly one command and a sibling .dep)
 * data/DSET-&lt;nnnnn&gt;-&lt;object&gt;/DSET-&lt;nnnnn&gt;-&lt;object&gt;.csv
 * data/DSET-&lt;nnnnn&gt;-&lt;object&gt;/DSET-&lt;nnnnn&gt;-&lt;object&gt;.xml
 * settings/&lt;stem&gt;.json
 * </pre>
 *
 * <p>This class is IDE-free: it only reads/writes plain {@link File}s so it can be unit tested
 * outside IntelliJ. It never stops at the first problem; {@link Plan#errors()} and
 * {@link Plan#warnings()} collect everything found during {@link #plan(Inputs)}.
 */
public final class UnorderedPackageLayout {

    /** Logs failures to scan a deploy directory. */
    private static final Logger logger = LoggerFactory.getLogger(UnorderedPackageLayout.class);

    /** Vault rejects unordered packages with more than this many components after splitting. */
    public static final int MAX_COMPONENTS = 1000;

    /** Vault settings component type names: lowercase, snake_case, ending in a namespace suffix. */
    private static final Pattern SETTINGS_STEM_PATTERN = Pattern.compile("^[a-z][a-z0-9_]*__[a-z]+$");

    /**
     * Checks whether a file name is a Vault settings file name, such as {@code general_settings__sys.json}.
     *
     * @param fileName a file name without folders
     * @return {@code true} if the name ends in {@code .json} and its stem is a valid settings type name
     */
    public static boolean isSettingsFileName(String fileName) {
        return fileName != null && fileName.endsWith(".json")
                && SETTINGS_STEM_PATTERN.matcher(stripExtension(fileName)).matches();
    }

    /**
     * Prevents instantiation; this class only has static helpers.
     */
    private UnorderedPackageLayout() {
    }

    /**
     * Validates {@code inputs} and produces the write plan for an unordered package. Collects every
     * error and warning instead of stopping at the first one; call {@link Plan#hasErrors()} before
     * {@link #write(Plan, File)}.
     *
     * @param inputs the resolved inputs (MDL/CSV/settings files, missing paths, and SDK presence)
     * @return the resulting plan
     */
    public static Plan plan(Inputs inputs) {
        List<String> errors = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        List<PlannedEntry> entries = new ArrayList<>();

        for (String missing : inputs.missingPaths()) {
            errors.add("Missing file: " + missing);
        }

        List<ParsedMdlFile> parsedMdlFiles = parseMdlFiles(inputs.mdlFiles(), errors);
        int totalComponents = parsedMdlFiles.stream()
                .mapToInt(parsedFile -> (int) parsedFile.commands.stream()
                        .filter(parsedCommand -> parsedCommand.command().verb() != null).count())
                .sum();
        if (totalComponents > MAX_COMPONENTS) {
            errors.add("Package has " + totalComponents + " components after splitting MDL files, "
                    + "exceeding the limit of " + MAX_COMPONENTS + ".");
        }

        planComponents(parsedMdlFiles, entries, errors, warnings);
        planData(inputs.csvFiles(), entries, errors);
        planSettings(inputs.settingsFiles(), entries, errors);

        long componentCount = entries.stream().filter(entry -> entry.kind() == PlannedEntry.Kind.COMPONENT_MDL).count();
        long dataCount = entries.stream().filter(entry -> entry.kind() == PlannedEntry.Kind.DATA_CSV).count();
        long settingsCount = entries.stream().filter(entry -> entry.kind() == PlannedEntry.Kind.SETTINGS).count();
        if (componentCount == 0 && dataCount == 0 && settingsCount == 0 && !inputs.hasJavaSdk() && !inputs.hasWebSdk()) {
            errors.add("Nothing to package: no components, data, settings, or SDK content.");
        }

        return new Plan(entries, errors, warnings, List.of());
    }

    /**
     * Builds the {@link Inputs} for "Build SDK VPK" by scanning {@code deployDirectory} recursively: every
     * {@code .mdl} file becomes a component file, every {@code .csv} file becomes a data file (one
     * with no sibling {@code .xml} is reported as an error by {@link #plan(Inputs)}), sidecars
     * ({@code .md5}/{@code .xml}/{@code .dep}) sharing a stem with an {@code .mdl}/{@code .csv} file
     * are consumed silently, and every other file is reported in {@link Plan#skippedFiles()}.
     * Numbered step folders are ignored; files are laid out purely by their MDL content.
     *
     * @param deployDirectory the directory to scan (for example {@code mdl/deploy})
     * @param hasJavaSdk      whether the package also includes Java SDK content
     * @param hasWebSdk       whether the package also includes Web SDK content
     * @return the resulting plan, with {@link Plan#skippedFiles()} populated
     */
    public static Plan planFromDeployDirectory(File deployDirectory, boolean hasJavaSdk, boolean hasWebSdk) {
        List<File> allFiles = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(deployDirectory.toPath())) {
            walk.filter(Files::isRegularFile).forEach(path -> allFiles.add(path.toFile()));
        } catch (IOException scanFailure) {
            logger.error("Could not scan deploy directory " + deployDirectory, scanFailure);
        }

        Set<String> ownerKeys = new HashSet<>();
        for (File file : allFiles) {
            String extension = extensionOf(file.getName());
            if (extension.equals(".mdl") || extension.equals(".csv")) {
                ownerKeys.add(ownerKey(file));
            }
        }

        List<File> mdlFiles = new ArrayList<>();
        List<File> csvFiles = new ArrayList<>();
        List<String> skippedFiles = new ArrayList<>();

        for (File file : allFiles) {
            String extension = extensionOf(file.getName());
            switch (extension) {
                case ".mdl":
                    mdlFiles.add(file);
                    break;
                case ".csv":
                    csvFiles.add(file);
                    break;
                case ".md5":
                case ".xml":
                case ".dep":
                    if (!ownerKeys.contains(ownerKey(file))) {
                        skippedFiles.add(relativize(deployDirectory, file));
                    }
                    break;
                default:
                    skippedFiles.add(relativize(deployDirectory, file));
                    break;
            }
        }

        mdlFiles.sort(Comparator.comparing(File::getPath));
        csvFiles.sort(Comparator.comparing(File::getPath));
        skippedFiles.sort(Comparator.naturalOrder());

        Inputs inputs = new Inputs(mdlFiles, csvFiles, List.of(), List.of(), hasJavaSdk, hasWebSdk);
        Plan basePlan = plan(inputs);
        return new Plan(basePlan.entries(), basePlan.errors(), basePlan.warnings(), skippedFiles);
    }

    /**
     * Writes every entry of {@code plan} under {@code buildDirectory}, creating directories as needed.
     *
     * @param plan           a plan with no errors
     * @param buildDirectory the directory to write the package layout into
     * @throws IllegalStateException if {@code plan.hasErrors()}
     */
    public static void write(Plan plan, File buildDirectory) {
        if (plan.hasErrors()) {
            throw new IllegalStateException("Cannot write package: plan has " + plan.errors().size()
                    + " error(s): " + String.join("; ", plan.errors()));
        }

        for (PlannedEntry entry : plan.entries()) {
            File target = new File(buildDirectory, entry.targetPath());
            byte[] bytes = entry.bytes() != null ? entry.bytes() : FileIO.getFileBytes(entry.sourceFile());
            if (bytes == null) {
                throw new IllegalStateException("Could not resolve content for planned entry: " + entry.targetPath());
            }
            FileIO.writeFileContent(target, bytes);
        }
    }

    /**
     * An MDL command whose header parsed, with its position in its source file.
     *
     * @param command the parsed command
     * @param indexInFile the zero-based index of the command among all commands in its file
     */
    private record ParsedCommand(MdlCommand command, int indexInFile) {
    }

    /**
     * An {@code .mdl} source file and the commands in it whose headers parsed.
     *
     * @param file the source file
     * @param commands the parsed commands, in source order
     */
    private record ParsedMdlFile(File file, List<ParsedCommand> commands) {
    }

    /**
     * Reads and splits each {@code .mdl} file. Missing or unreadable files, files with no commands,
     * and commands whose header cannot be parsed are reported as errors and left out of the result.
     *
     * @param mdlFiles the {@code .mdl} files to read
     * @param errors the list that collects errors
     * @return one parsed file per readable input file
     */
    private static List<ParsedMdlFile> parseMdlFiles(List<File> mdlFiles, List<String> errors) {
        List<ParsedMdlFile> result = new ArrayList<>();
        for (File mdlFile : mdlFiles) {
            if (!mdlFile.exists()) {
                errors.add("Missing file: " + mdlFile.getPath());
                continue;
            }

            String content;
            try {
                content = Files.readString(mdlFile.toPath(), StandardCharsets.UTF_8);
            } catch (IOException readFailure) {
                errors.add("Could not read file: " + mdlFile.getPath() + " (" + readFailure.getMessage() + ")");
                continue;
            }

            List<MdlCommand> commands = MdlCommandSplitter.split(content);
            if (commands.isEmpty()) {
                errors.add(mdlFile.getPath() + ": contains no MDL commands.");
                continue;
            }
            List<ParsedCommand> parsedCommands = new ArrayList<>();
            for (int i = 0; i < commands.size(); i++) {
                MdlCommand command = commands.get(i);
                if (command.verb() == null) {
                    errors.add(mdlFile.getPath() + ": could not parse MDL header in command #" + (i + 1) + ".");
                    continue;
                }
                parsedCommands.add(new ParsedCommand(command, i));
            }
            result.add(new ParsedMdlFile(mdlFile, parsedCommands));
        }
        return result;
    }

    /**
     * Plans the component entries for every parsed command. Reports a component defined more than
     * once as an error, because Vault decides the order in an unordered package. Names are compared
     * ignoring case, because both would write to the same folder on a case-insensitive file system. Warns when a
     * multi-command file has a sibling {@code .dep}, which cannot be copied to a single component.
     *
     * @param parsedMdlFiles the parsed {@code .mdl} files
     * @param entries the list that collects planned entries
     * @param errors the list that collects errors
     * @param warnings the list that collects warnings
     */
    private static void planComponents(List<ParsedMdlFile> parsedMdlFiles,
                                        List<PlannedEntry> entries,
                                        List<String> errors,
                                        List<String> warnings) {
        Map<String, String> typeNameToSource = new LinkedHashMap<>();

        for (ParsedMdlFile parsedFile : parsedMdlFiles) {
            int totalInFile = parsedFile.commands().size();
            boolean dependencyWarningAdded = false;

            for (ParsedCommand parsedCommand : parsedFile.commands()) {
                MdlCommand command = parsedCommand.command();
                String qualifiedName = command.type() + "." + command.name();
                String sourceDescription = describeSource(parsedFile.file(), parsedCommand.indexInFile(), totalInFile);

                String duplicateKey = qualifiedName.toLowerCase(Locale.ROOT);
                String existingSource = typeNameToSource.get(duplicateKey);
                if (existingSource != null) {
                    errors.add("Duplicate component '" + qualifiedName + "': defined in " + existingSource + " and "
                            + sourceDescription + ". Vault decides the order in unordered packages; "
                            + "use Ordered format or separate packages.");
                } else {
                    typeNameToSource.put(duplicateKey, sourceDescription);
                }

                if (totalInFile == 1) {
                    warnIfFilenameMismatch(parsedFile.file(), command, warnings);
                }

                addComponentEntries(parsedFile.file(), command, totalInFile, entries, warnings);
                if (totalInFile > 1 && !dependencyWarningAdded) {
                    File dependencyFile = replaceExtension(parsedFile.file(), ".dep");
                    if (dependencyFile.exists()) {
                        warnings.add(parsedFile.file().getPath() + ": sibling .dep file found but not copied "
                                + "because the file defines multiple commands.");
                        dependencyWarningAdded = true;
                    }
                }
            }
        }
    }

    /**
     * Warns when a single-command file is named like {@code <Type>.<name>.mdl} but the name does not
     * match the command it defines. Files not named that way (no dot, or not starting with an
     * uppercase type) are not checked.
     *
     * @param mdlFile the source file
     * @param command the only command in the file
     * @param warnings the list that collects warnings
     */
    private static void warnIfFilenameMismatch(File mdlFile, MdlCommand command, List<String> warnings) {
        String stem = stripExtension(mdlFile.getName());
        int dotIndex = stem.indexOf('.');
        if (dotIndex <= 0 || !Character.isUpperCase(stem.charAt(0))) {
            return;
        }

        String fileType = stem.substring(0, dotIndex);
        String fileName = stem.substring(dotIndex + 1);
        if (!fileType.equals(command.type()) || !fileName.equals(command.name())) {
            warnings.add(mdlFile.getPath() + ": file name says " + fileType + "." + fileName
                    + " but MDL defines " + command.type() + "." + command.name() + "; using "
                    + command.type() + "." + command.name() + ".");
        }
    }

    /**
     * Plans the {@code .mdl} and {@code .md5} entries for one command, plus a copy of the sibling
     * {@code .dep} file when the source file defines only this command.
     *
     * @param mdlFile the source file
     * @param command the command to lay out
     * @param totalInFile the number of parsed commands in the source file
     * @param entries the list that collects planned entries
     * @param warnings the list that collects warnings
     */
    private static void addComponentEntries(File mdlFile,
                                             MdlCommand command,
                                             int totalInFile,
                                             List<PlannedEntry> entries,
                                             List<String> warnings) {
        String type = command.type();
        String name = command.name();
        String folder = "components/" + type + "/" + name;
        String qualifiedName = type + "." + name;

        byte[] mdlBytes = command.text().getBytes(StandardCharsets.UTF_8);
        entries.add(PlannedEntry.component(folder + "/" + name + ".mdl", PlannedEntry.Kind.COMPONENT_MDL,
                mdlBytes, null, type, name));

        String md5 = Checksum.getMd5(new ByteArrayInputStream(mdlBytes));
        byte[] md5Bytes = (md5 + " " + qualifiedName).getBytes(StandardCharsets.UTF_8);
        entries.add(PlannedEntry.component(folder + "/" + name + ".md5", PlannedEntry.Kind.COMPONENT_MD5,
                md5Bytes, null, type, name));

        if (totalInFile == 1) {
            File dependencyFile = replaceExtension(mdlFile, ".dep");
            if (dependencyFile.exists()) {
                entries.add(PlannedEntry.component(folder + "/" + name + ".dep", PlannedEntry.Kind.COMPONENT_DEPENDENCY,
                        null, dependencyFile, type, name));
            }
        }
    }

    /**
     * Describes where a command came from, for error messages.
     *
     * @param file the source file
     * @param indexInFile the zero-based index of the command in the file
     * @param totalInFile the number of parsed commands in the file
     * @return the file path, followed by the one-based command number if the file has several commands
     */
    private static String describeSource(File file, int indexInFile, int totalInFile) {
        return totalInFile == 1
                ? file.getPath()
                : file.getPath() + " (command #" + (indexInFile + 1) + ")";
    }

    /**
     * Plans a {@code data/DSET-<nnnnn>-<object>} folder for each CSV file and its sibling XML manifest.
     * The manifest is rewritten with the folder name as its label, the CSV checksum, and the record
     * count (CSV rows minus the header). The dataset number counts every input file, including ones
     * that are reported as errors.
     *
     * @param csvFiles the {@code .csv} files, in manifest order
     * @param entries the list that collects planned entries
     * @param errors the list that collects errors
     */
    private static void planData(List<File> csvFiles, List<PlannedEntry> entries, List<String> errors) {
        int datasetIndex = 0;
        for (File csvFile : csvFiles) {
            datasetIndex++;
            if (!csvFile.exists()) {
                errors.add("Missing file: " + csvFile.getPath());
                continue;
            }

            File xmlFile = replaceExtension(csvFile, ".xml");
            if (!xmlFile.exists()) {
                errors.add(csvFile.getPath() + ": CSV file has no sibling .xml manifest.");
                continue;
            }

            CsvManifest manifest;
            try {
                manifest = new XmlMapper().readValue(xmlFile, CsvManifest.class);
            } catch (Exception parseFailure) {
                errors.add(xmlFile.getPath() + ": could not parse XML manifest (" + parseFailure.getMessage() + ").");
                continue;
            }

            CsvDataStep dataStep = manifest.getCsvDataStep();
            String object = dataStep != null && dataStep.getObject() != null ? dataStep.getObject().trim() : null;
            if (object == null || object.isBlank()) {
                errors.add(xmlFile.getPath() + ": manifest has no <object> value.");
                continue;
            }

            List<String> manifestProblems = DataStepManifestCheck.findProblems(dataStep);
            if (!manifestProblems.isEmpty()) {
                manifestProblems.forEach(problem -> errors.add(xmlFile.getPath() + ": " + problem));
                continue;
            }

            byte[] csvBytes;
            try {
                csvBytes = Files.readAllBytes(csvFile.toPath());
            } catch (IOException readFailure) {
                errors.add("Could not read file: " + csvFile.getPath() + " (" + readFailure.getMessage() + ")");
                continue;
            }

            String datasetId = String.format("DSET-%05d", datasetIndex);
            String folderName = datasetId + "-" + object;
            String folder = "data/" + folderName;

            manifest.setLabel(folderName);
            manifest.setChecksum(Checksum.getMd5(csvFile));
            dataStep.setObject(object);
            dataStep.setRecordCount(Math.max(0, FileIO.getCsvRowCount(csvFile) - 1));

            byte[] xmlBytes;
            try {
                XmlMapper xmlMapper = new XmlMapper();
                xmlMapper.enable(SerializationFeature.INDENT_OUTPUT);
                xmlBytes = xmlMapper.writeValueAsBytes(manifest);
            } catch (Exception writeFailure) {
                errors.add(xmlFile.getPath() + ": could not write rewritten XML manifest (" + writeFailure.getMessage() + ").");
                continue;
            }

            entries.add(PlannedEntry.data(folder + "/" + folderName + ".csv", PlannedEntry.Kind.DATA_CSV,
                    csvBytes, null, datasetId, object));
            entries.add(PlannedEntry.data(folder + "/" + folderName + ".xml", PlannedEntry.Kind.DATA_XML,
                    xmlBytes, null, datasetId, object));
        }
    }

    /**
     * Plans a {@code settings/<stem>.json} entry for each settings file after checking that its name
     * is a valid settings type name, that it is valid JSON, and that no other file has the same name.
     *
     * @param settingsFiles the Vault settings {@code .json} files
     * @param entries the list that collects planned entries
     * @param errors the list that collects errors
     */
    private static void planSettings(List<File> settingsFiles, List<PlannedEntry> entries, List<String> errors) {
        Map<String, File> stemToSource = new LinkedHashMap<>();
        ObjectMapper jsonMapper = new ObjectMapper();

        for (File settingsFile : settingsFiles) {
            if (!settingsFile.exists()) {
                errors.add("Missing file: " + settingsFile.getPath());
                continue;
            }

            String stem = stripExtension(settingsFile.getName());
            if (!SETTINGS_STEM_PATTERN.matcher(stem).matches()) {
                errors.add(settingsFile.getPath() + ": settings file name '" + stem
                        + "' is not a valid Vault settings type name (expected lowercase letters, digits, "
                        + "and underscores ending in a namespace suffix, like 'my_setting__c').");
                continue;
            }

            byte[] bytes;
            try {
                bytes = Files.readAllBytes(settingsFile.toPath());
            } catch (IOException readFailure) {
                errors.add("Could not read file: " + settingsFile.getPath() + " (" + readFailure.getMessage() + ")");
                continue;
            }

            try {
                jsonMapper.readTree(bytes);
            } catch (IOException invalidJson) {
                errors.add(settingsFile.getPath() + ": not valid JSON (" + invalidJson.getMessage() + ").");
                continue;
            }

            File existingSource = stemToSource.get(stem);
            if (existingSource != null) {
                errors.add("Duplicate settings file '" + stem + "': defined in " + existingSource.getPath()
                        + " and " + settingsFile.getPath() + ".");
                continue;
            }
            stemToSource.put(stem, settingsFile);

            entries.add(PlannedEntry.settings("settings/" + stem + ".json", bytes, null));
        }
    }

    /**
     * Returns a file name's extension.
     *
     * @param fileName the file name
     * @return the lower-cased extension including the dot, or an empty string if there is none
     */
    private static String extensionOf(String fileName) {
        int dotIndex = fileName.lastIndexOf('.');
        return dotIndex < 0 ? "" : fileName.substring(dotIndex).toLowerCase();
    }

    /**
     * Removes the last extension from a file name.
     *
     * @param fileName the file name
     * @return the name without its last extension, or the name unchanged if it has none
     */
    private static String stripExtension(String fileName) {
        int dotIndex = fileName.lastIndexOf('.');
        return dotIndex < 0 ? fileName : fileName.substring(0, dotIndex);
    }

    /**
     * Returns the sibling file with the same stem and a different extension.
     *
     * @param file the original file
     * @param newExtension the extension to use, including the dot
     * @return the sibling file, which may not exist
     */
    private static File replaceExtension(File file, String newExtension) {
        String path = file.getPath();
        int dotIndex = path.lastIndexOf('.');
        return new File((dotIndex < 0 ? path : path.substring(0, dotIndex)) + newExtension);
    }

    /**
     * Returns a key shared by a file and its sidecars: its directory plus its name without extension.
     *
     * @param file the file
     * @return the directory path and stem, joined by {@code ::}
     */
    private static String ownerKey(File file) {
        return file.getParentFile().getPath() + "::" + stripExtension(file.getName());
    }

    /**
     * Returns a file's path relative to a root directory, with forward slashes on every platform.
     *
     * @param root the root directory
     * @param file a file under {@code root}
     * @return the relative path
     */
    private static String relativize(File root, File file) {
        return root.toPath().relativize(file.toPath()).toString().replace(File.separatorChar, '/');
    }

    /**
     * Resolved inputs for {@link #plan(Inputs)}: the files to lay out and whether the package also
     * includes Java SDK / Web SDK content (needed only to decide whether an otherwise-empty package
     * is an error).
     *
     * @param mdlFiles      {@code .mdl} files, in manifest order
     * @param csvFiles      {@code .csv} files, in manifest order
     * @param settingsFiles Vault settings {@code .json} files
     * @param missingPaths  paths the caller could not resolve to a {@link File} at all; each becomes
     *                      a {@code "Missing file: <path>"} error
     * @param hasJavaSdk    whether the package also includes Java SDK content
     * @param hasWebSdk     whether the package also includes Web SDK content
     */
    public record Inputs(
            List<File> mdlFiles,
            List<File> csvFiles,
            List<File> settingsFiles,
            List<String> missingPaths,
            boolean hasJavaSdk,
            boolean hasWebSdk) {

        /**
         * Normalizes {@code null} lists to empty, immutable lists.
         */
        public Inputs {
            mdlFiles = mdlFiles == null ? List.of() : List.copyOf(mdlFiles);
            csvFiles = csvFiles == null ? List.of() : List.copyOf(csvFiles);
            settingsFiles = settingsFiles == null ? List.of() : List.copyOf(settingsFiles);
            missingPaths = missingPaths == null ? List.of() : List.copyOf(missingPaths);
        }
    }

    /**
     * The immutable result of {@link #plan(Inputs)}: the files to write, plus every validation
     * error, warning, and (for {@link #planFromDeployDirectory}) skipped file found along the way.
     */
    public static final class Plan {

        private final List<PlannedEntry> entries;
        private final List<String> errors;
        private final List<String> warnings;
        private final List<String> skippedFiles;

        /**
         * Creates a plan, copying every list so the plan is immutable.
         *
         * @param entries the planned file entries
         * @param errors the validation errors
         * @param warnings the validation warnings
         * @param skippedFiles the relative paths of files skipped while scanning a deploy directory
         */
        Plan(List<PlannedEntry> entries, List<String> errors, List<String> warnings, List<String> skippedFiles) {
            this.entries = List.copyOf(entries);
            this.errors = List.copyOf(errors);
            this.warnings = List.copyOf(warnings);
            this.skippedFiles = List.copyOf(skippedFiles);
        }

        /**
         * Returns the files to write.
         *
         * @return the planned file entries, in the order they were discovered
         */
        public List<PlannedEntry> entries() {
            return entries;
        }

        /**
         * Returns the errors that block the build.
         *
         * @return every validation error found; non-empty means {@link #write} must not be called
         */
        public List<String> errors() {
            return errors;
        }

        /**
         * Returns the warnings to show the user.
         *
         * @return every validation warning found; these do not block a build
         */
        public List<String> warnings() {
            return warnings;
        }

        /**
         * Returns the files left out of the package.
         *
         * @return relative paths of files that were not recognized as a component, data, or settings
         *         file while scanning a deploy directory (empty unless built via
         *         {@link #planFromDeployDirectory})
         */
        public List<String> skippedFiles() {
            return skippedFiles;
        }

        /**
         * Reports whether the plan has any errors.
         *
         * @return {@code true} if {@link #errors()} is non-empty
         */
        public boolean hasErrors() {
            return !errors.isEmpty();
        }

        /**
         * Counts the components in the plan.
         *
         * @return the number of MDL commands resolved into components
         */
        public int componentCount() {
            return (int) entries.stream().filter(entry -> entry.kind() == PlannedEntry.Kind.COMPONENT_MDL).count();
        }

        /**
         * Lists the package contents for a preview.
         *
         * @return every planned target path, sorted, for a preview UI
         */
        public List<String> targetPaths() {
            return entries.stream()
                    .map(PlannedEntry::targetPath)
                    .sorted()
                    .collect(Collectors.toList());
        }
    }

    /**
     * One planned file in the unordered package layout: a target path within the build directory,
     * its kind, and its content, either as in-memory {@code bytes} or a {@code sourceFile} to copy.
     */
    public static final class PlannedEntry {

        /** The role a planned entry plays in the package layout. */
        public enum Kind {
            /** A component's single MDL command. */
            COMPONENT_MDL,
            /** A component's checksum file: the MD5 of its MDL and its qualified name. */
            COMPONENT_MD5,
            /** A component's dependency file, copied from the source {@code .dep}. */
            COMPONENT_DEPENDENCY,
            /** A dataset's CSV data. */
            DATA_CSV,
            /** A dataset's rewritten XML manifest. */
            DATA_XML,
            /** A Vault settings JSON file. */
            SETTINGS
        }

        private final String targetPath;
        private final Kind kind;
        private final byte[] bytes;
        private final File sourceFile;
        private final String componentType;
        private final String componentName;
        private final String datasetId;
        private final String datasetObject;

        /**
         * Creates an entry; use {@link #component}, {@link #data}, or {@link #settings} instead.
         *
         * @param targetPath the path relative to the build directory
         * @param kind the role of the entry
         * @param bytes the in-memory content, or {@code null} to copy {@code sourceFile}
         * @param sourceFile the file to copy, or {@code null} when {@code bytes} is set
         * @param componentType the component type, or {@code null}
         * @param componentName the component name, or {@code null}
         * @param datasetId the dataset id, or {@code null}
         * @param datasetObject the dataset's Vault object name, or {@code null}
         */
        private PlannedEntry(String targetPath,
                              Kind kind,
                              byte[] bytes,
                              File sourceFile,
                              String componentType,
                              String componentName,
                              String datasetId,
                              String datasetObject) {
            this.targetPath = targetPath;
            this.kind = kind;
            this.bytes = bytes;
            this.sourceFile = sourceFile;
            this.componentType = componentType;
            this.componentName = componentName;
            this.datasetId = datasetId;
            this.datasetObject = datasetObject;
        }

        /**
         * Creates a component entry.
         *
         * @param targetPath the path relative to the build directory
         * @param kind a {@code COMPONENT_*} kind
         * @param bytes the in-memory content, or {@code null} to copy {@code sourceFile}
         * @param sourceFile the file to copy, or {@code null} when {@code bytes} is set
         * @param componentType the component type
         * @param componentName the component name
         * @return the entry
         */
        static PlannedEntry component(String targetPath, Kind kind, byte[] bytes, File sourceFile,
                                       String componentType, String componentName) {
            return new PlannedEntry(targetPath, kind, bytes, sourceFile, componentType, componentName, null, null);
        }

        /**
         * Creates a data entry.
         *
         * @param targetPath the path relative to the build directory
         * @param kind a {@code DATA_*} kind
         * @param bytes the in-memory content, or {@code null} to copy {@code sourceFile}
         * @param sourceFile the file to copy, or {@code null} when {@code bytes} is set
         * @param datasetId the dataset id, for example {@code DSET-00001}
         * @param datasetObject the Vault object name
         * @return the entry
         */
        static PlannedEntry data(String targetPath, Kind kind, byte[] bytes, File sourceFile,
                                  String datasetId, String datasetObject) {
            return new PlannedEntry(targetPath, kind, bytes, sourceFile, null, null, datasetId, datasetObject);
        }

        /**
         * Creates a settings entry.
         *
         * @param targetPath the path relative to the build directory
         * @param bytes the in-memory content, or {@code null} to copy {@code sourceFile}
         * @param sourceFile the file to copy, or {@code null} when {@code bytes} is set
         * @return the entry
         */
        static PlannedEntry settings(String targetPath, byte[] bytes, File sourceFile) {
            return new PlannedEntry(targetPath, Kind.SETTINGS, bytes, sourceFile, null, null, null, null);
        }

        /**
         * Returns where this entry is written.
         *
         * @return the target path, relative to the build directory, with forward slashes
         */
        public String targetPath() {
            return targetPath;
        }

        /**
         * Returns the role of this entry.
         *
         * @return the kind of this entry
         */
        public Kind kind() {
            return kind;
        }

        /**
         * Returns the in-memory content.
         *
         * @return the in-memory content of this entry, or {@code null} if it comes from {@link #sourceFile()}
         */
        public byte[] bytes() {
            return bytes;
        }

        /**
         * Returns the file whose content is copied.
         *
         * @return the file to copy content from, or {@code null} if this entry carries in-memory {@link #bytes()}
         */
        public File sourceFile() {
            return sourceFile;
        }

        /**
         * Returns the component type.
         *
         * @return the component type (for {@code COMPONENT_*} kinds), otherwise {@code null}
         */
        public String componentType() {
            return componentType;
        }

        /**
         * Returns the component name.
         *
         * @return the component name (for {@code COMPONENT_*} kinds), otherwise {@code null}
         */
        public String componentName() {
            return componentName;
        }

        /**
         * Returns the dataset id.
         *
         * @return the dataset id, for example {@code DSET-00001} (for {@code DATA_*} kinds), otherwise {@code null}
         */
        public String datasetId() {
            return datasetId;
        }

        /**
         * Returns the dataset's Vault object.
         *
         * @return the Vault object name (for {@code DATA_*} kinds), otherwise {@code null}
         */
        public String datasetObject() {
            return datasetObject;
        }
    }
}
