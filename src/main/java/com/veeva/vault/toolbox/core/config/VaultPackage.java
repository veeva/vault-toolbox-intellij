package com.veeva.vault.toolbox.core.config;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonGetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.dataformat.xml.XmlMapper;
import com.fasterxml.jackson.dataformat.xml.annotation.JacksonXmlProperty;
import com.veeva.vault.toolbox.core.models.CsvDataStep;
import com.veeva.vault.toolbox.core.models.CsvManifest;
import com.veeva.vault.toolbox.core.models.StepManifest;
import com.veeva.vault.toolbox.core.models.VpkBuildManifest;
import com.veeva.vault.toolbox.core.results.DeploymentResult;
import com.veeva.vault.toolbox.core.results.ProgressResult;
import com.veeva.vault.toolbox.core.utils.Checksum;
import com.veeva.vault.toolbox.core.utils.FileIO;
import com.veeva.vault.toolbox.core.vpk.DataStepManifestCheck;
import com.veeva.vault.toolbox.core.vpk.UnorderedPackageLayout;
import com.veeva.vault.vapil.api.client.VaultClient;
import com.veeva.vault.vapil.api.model.VaultModel;
import com.veeva.vault.vapil.api.model.common.Job;
import com.veeva.vault.vapil.api.model.response.JobCreateResponse;
import com.veeva.vault.vapil.api.model.response.JobStatusResponse;
import com.veeva.vault.vapil.api.model.response.MdlResponse;
import com.veeva.vault.vapil.api.model.response.PackageDeploymentResultsResponse;
import com.veeva.vault.vapil.api.model.response.PackageImportResultsResponse;
import com.veeva.vault.vapil.api.request.ConfigurationMigrationRequest;
import com.veeva.vault.vapil.api.request.JobRequest;
import org.apache.commons.io.FileUtils;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import static com.veeva.vault.toolbox.core.utils.FileIO.makeDirectories;

/**
 * Represents a Vault Package (VPK) and provides operations to build, package,
 * and deploy it through the Vault Configuration Migration API.
 *
 * <p>Instances are also serialized to and from {@code vaultpackage.xml} via
 * Jackson, so the XML annotations on the fields are part of the public package
 * format.
 */
public class VaultPackage extends VaultModel {

    /** File name of the package manifest at the root of a VPK. */
    public static final String VAULT_PACKAGE_FILENAME = "vaultpackage.xml";

    /**
     * Folder that a Java SDK source path must contain; everything from it onward is copied under
     * {@code javasdk/} in the package.
     */
    static final String JAVA_SDK_SOURCE_ROOT = "src/main/java/com/veeva/vault/custom";

    private static final Logger logger = LoggerFactory.getLogger(VaultPackage.class);

    /** Seconds to wait between job status checks. */
    private static final int JOB_WAIT_SECONDS = 11;
    /** Maximum number of job status checks before giving up on a job (about ten minutes). */
    private static final int MAX_STATUS_RETRIES = 55;
    /** Path segment that precedes the package ID in an import job's artifact link. */
    private static final String PACKAGE_PATH_TOKEN = "/vault_package__v/";
    /** Path segment that follows the package ID in an import job's artifact link. */
    private static final String IMPORT_RESULTS_PATH_TOKEN = "/actions/import/results";
    private static final String PACKAGE_STATUS_IMPORTED = "imported__v";
    private static final String PACKAGE_STATUS_VERIFIED = "verified__v";
    private static final String PACKAGE_STATUS_FAILED = "failed__v";
    private static final String PACKAGE_STATUS_DEPLOYED = "deployed__v";
    private static final String PACKAGE_STATUS_WARNINGS = "warnings_encountered__v";

    /** Job statuses after which a job will not change again. */
    private static final Set<String> TERMINAL_JOB_STATUSES =
            Set.of("SUCCESS", "FAILED", "ERRORS_ENCOUNTERED", "COMPLETED");
    /** Job statuses for a job that Vault stopped before it ran to completion. */
    private static final Set<String> STOPPED_JOB_STATUSES = Set.of("CANCELLED", "MISSED_SCHEDULE");
    /**
     * Extensions of the files that are zipped into a VPK; other files in the build directory are left out.
     * Web SDK distributions are copied in full, so the list covers the assets a bundled Custom Page ships:
     * scripts, source maps, stylesheets, markup, images and fonts.
     */
    private static final Set<String> SUPPORTED_VPK_EXTENSIONS = Set.of(
            ".csv", ".dep", ".java", ".json", ".mdl", ".md5", ".xml",
            ".js", ".mjs", ".cjs", ".map", ".css", ".html", ".htm",
            ".png", ".jpg", ".jpeg", ".gif", ".svg", ".webp", ".ico",
            ".woff", ".woff2", ".ttf", ".otf", ".eot");

    /** XML namespace for the Vault Package manifest. */
    @JacksonXmlProperty(isAttribute = true)
    private String xmlns = "https://veevavault.com/";

    /**
     * Whether package steps are ordered ({@code step_ordered} attribute). {@code null} (the default)
     * omits the attribute entirely, so Ordered packages serialize exactly as before; unordered
     * (26R3+) packages set it to {@code false}.
     */
    @JacksonXmlProperty(isAttribute = true, localName = "step_ordered")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Boolean stepOrdered;

    /** The name of the package. */
    @JacksonXmlProperty(localName = "name")
    private String name;

    /** The source information for the package, including Vault ID and author. */
    @JacksonXmlProperty(localName = "source")
    private Source source;

    /** The type of package (e.g., migration, test data). */
    @JacksonXmlProperty(localName = "packagetype")
    private String packageType = PackageType.MIGRATION.getValue();

    /** A brief summary of the package contents. */
    @JacksonXmlProperty(localName = "summary")
    private String summary;

    /** A detailed description of the package. */
    @JacksonXmlProperty(localName = "description")
    private String description;

    /** Java SDK configuration for the package. */
    @JacksonXmlProperty(localName = "javasdk")
    private JavaSdk javaSdk;

    /** The authenticated Vault API client used for deployment operations. */
    private final VaultClient vaultClient;

    /**
     * Creates a new {@code VaultPackage} bound to the given Vault client.
     *
     * @param vaultClient the authenticated Vault API client used for deployment
     *                    operations
     */
    @JsonIgnore
    public VaultPackage(VaultClient vaultClient) {
        this.vaultClient = vaultClient;
    }

    /**
     * Gets the name of the package.
     *
     * @return the package name
     */
    @JsonGetter
    public String getName() {
        return name;
    }

    /**
     * Sets the name of the package.
     *
     * @param name the new package name
     */
    @JsonSetter
    public void setName(String name) {
        this.name = name;
    }

    /**
     * Gets the source of the package.
     *
     * @return the package source
     */
    @JsonGetter
    public Source getSource() {
        return source;
    }

    /**
     * Sets the source of the package.
     *
     * @param source the new package source
     */
    @JsonSetter
    public void setSource(Source source) {
        this.source = source;
    }

    /**
     * Gets the package type.
     *
     * @return the package type
     */
    @JsonGetter
    public String getPackageType() {
        return packageType;
    }

    /**
     * Sets the package type as a string.
     *
     * @param packageType the new package type
     */
    @JsonAnySetter
    public void setPackageType(String packageType) {
        this.packageType = packageType;
    }

    /**
     * Sets the package type.
     *
     * @param packageType the new package type
     */
    @JsonIgnore
    public void setPackageType(PackageType packageType) {
        this.packageType = packageType.getValue();
    }

    /**
     * Gets the summary of the package.
     *
     * @return the package summary
     */
    @JsonGetter
    public String getSummary() {
        return summary;
    }

    /**
     * Sets the summary of the package.
     *
     * @param summary the new summary
     */
    @JsonSetter
    public void setSummary(String summary) {
        this.summary = summary;
    }

    /**
     * Gets the description of the package.
     *
     * @return the package description
     */
    @JsonGetter
    public String getDescription() {
        return description;
    }

    /**
     * Sets the description of the package.
     *
     * @param description the new description
     */
    @JsonSetter
    public void setDescription(String description) {
        this.description = description;
    }

    /**
     * Gets the Java SDK configuration.
     *
     * @return the Java SDK configuration
     */
    @JsonGetter
    public JavaSdk getJavaSdk() {
        return javaSdk;
    }

    /**
     * Sets the Java SDK configuration.
     *
     * @param javaSdk the new Java SDK configuration
     */
    @JsonSetter
    public void setJavaSdk(JavaSdk javaSdk) {
        this.javaSdk = javaSdk;
    }

    /**
     * Gets the {@code step_ordered} attribute value.
     *
     * @return {@code false} for unordered packages, otherwise {@code null}
     */
    @JsonGetter
    public Boolean getStepOrdered() {
        return stepOrdered;
    }

    /**
     * Sets the {@code step_ordered} attribute value; {@code null} omits the attribute.
     *
     * @param stepOrdered the attribute value
     */
    @JsonSetter
    public void setStepOrdered(Boolean stepOrdered) {
        this.stepOrdered = stepOrdered;
    }

    /**
     * Writes this package as an unordered (26R3+) {@value #VAULT_PACKAGE_FILENAME} into
     * {@code outputDirectory}: sets {@code step_ordered="false"} and uses the lowercase
     * {@code <vaultpackage>} root element that Vault itself writes. The Ordered
     * {@link #createXmlFile(File)} output is left untouched.
     *
     * @param outputDirectory the directory in which to write the manifest
     * @return the manifest file, or {@code null} if writing failed
     */
    @JsonIgnore
    public File createUnorderedXmlFile(File outputDirectory) {
        setStepOrdered(Boolean.FALSE);
        File xmlFile = new File(outputDirectory, VAULT_PACKAGE_FILENAME);
        makeDirectories(outputDirectory);
        try {
            XmlMapper xmlMapper = new XmlMapper();
            xmlMapper.enable(SerializationFeature.INDENT_OUTPUT);
            xmlMapper.writer().withRootName("vaultpackage").writeValue(xmlFile, this);
            return xmlFile;
        } catch (Exception failure) {
            logger.error("Failed to write " + VAULT_PACKAGE_FILENAME, failure);
            return null;
        }
    }

    /**
     * Writes this package as {@value #VAULT_PACKAGE_FILENAME} into
     * {@code outputDirectory}, creating the directory if necessary.
     *
     * @param outputDirectory the directory in which to write the manifest
     * @return the manifest file, or {@code null} if writing failed
     */
    @JsonIgnore
    public File createXmlFile(File outputDirectory) {
        File xmlFile = new File(outputDirectory, VAULT_PACKAGE_FILENAME);
        makeDirectories(outputDirectory);

        try {
            XmlMapper xmlMapper = new XmlMapper();
            xmlMapper.enable(SerializationFeature.INDENT_OUTPUT);
            xmlMapper.writeValue(xmlFile, this);
            return xmlFile;
        } catch (Exception failure) {
            logger.error("Failed to write " + VAULT_PACKAGE_FILENAME, failure);
            return null;
        }
    }

    /**
     * Prepares the contents of {@code sourceDirectory} (refreshing checksums
     * and per-component manifests) and zips all supported files into a VPK
     * archive at {@code packageFile}.
     *
     * @param sourceDirectory the directory containing the package contents
     * @param packageFile     the output VPK archive
     */
    @JsonIgnore
    public void pack(File sourceDirectory, File packageFile) {
        try {
            prepareVpkFiles(sourceDirectory);
            FileIO.zipFiles(packageFile, getVpkFiles(sourceDirectory), sourceDirectory, null, false);
        } catch (Exception failure) {
            logger.error("Failed to pack VPK at " + packageFile, failure);
        }
    }

    /**
     * Builds a VPK described by a {@link VpkBuildManifest}: copies Java SDK
     * sources, Web SDK distributions, and component files into a build
     * directory, writes the {@code vaultpackage.xml} manifest, and zips the
     * result into a {@code .vpk} archive.
     *
     * @param buildManifestFile the build manifest file describing the package
     * @param workingDirectory  directory used as the build root and package
     *                          output location
     * @param relativeRoot      directory used to resolve the relative paths
     *                          referenced by the build manifest
     * @param username          fallback author when the manifest does not
     *                          specify one
     * @param vaultId           Vault ID written to the package source element
     * @return the resulting VPK file
     */
    public File buildFromManifest(File buildManifestFile,
                                  File workingDirectory,
                                  File relativeRoot,
                                  String username,
                                  Integer vaultId) {
        VpkBuildManifest buildManifest = VpkBuildManifest.load(buildManifestFile);
        if (buildManifest != null && buildManifest.resolvedFormat() == VpkBuildManifest.Format.UNORDERED) {
            return buildUnordered(buildManifest, workingDirectory, relativeRoot, username, vaultId).getVpkFile();
        }

        File buildDirectory = new File(workingDirectory.getPath(), "build");
        if (buildDirectory.exists()) {
            try {
                FileUtils.deleteDirectory(buildDirectory);
            } catch (Exception failure) {
                logger.error(failure.getMessage(), failure);
            }
        }
        makeDirectories(buildDirectory);

        setName(buildManifest.getName());
        if (getSource() == null) {
            setSource(new Source());
        }
        getSource().setVault(vaultId);
        getSource().setAuthor(StringUtils.isNotBlank(buildManifest.getAuthor())
                ? buildManifest.getAuthor()
                : username);

        VpkBuildManifest.JavaSdk buildManifestJavaSdk = buildManifest.getJavaSdk();
        if (buildManifestJavaSdk != null) {
            setJavaSdk(new JavaSdk());
            getJavaSdk().setDeploymentOption(buildManifestJavaSdk.getDeploymentOption());

            String localPath = buildManifestJavaSdk.getPath().replace('\\', '/');
            localPath = localPath.substring(localPath.lastIndexOf("src/main/java/com/veeva/vault/custom"));
            File javaSdkBuildDirectory = new File(buildDirectory.getPath(), "javasdk/" + localPath);
            copyFiles(new File(relativeRoot.getPath(), buildManifestJavaSdk.getPath()), javaSdkBuildDirectory);
        }

        VpkBuildManifest.WebSdk webSdk = buildManifest.getWebSdk();
        if (webSdk != null && webSdk.getDistributions() != null) {
            if (buildManifestJavaSdk == null) {
                setJavaSdk(new JavaSdk());
                getJavaSdk().setDeploymentOption(JavaSdk.DeploymentOption.INCREMENTAL);
            }

            for (VpkBuildManifest.WebSdk.Distribution distribution : webSdk.getDistributions()) {
                if (distribution.getShell() != null) {
                    File shell = new File(relativeRoot.getPath(), distribution.getShell());
                    if (shell.exists()) {
                        try {
                            ProcessBuilder shellProcessBuilder = new ProcessBuilder("sh", shell.getName());
                            shellProcessBuilder.directory(shell.getParentFile());
                            shellProcessBuilder.start();
                        } catch (IOException failure) {
                            logger.error(failure.getMessage(), failure);
                        }
                    }
                }

                File distributionDirectory = new File(buildDirectory.getPath(), "websdk/" + distribution.getName());
                makeDirectories(distributionDirectory);

                copyFiles(new File(relativeRoot.getPath(), distribution.getPath()),
                        new File(distributionDirectory.getPath(), "dist"));
                copyFiles(new File(relativeRoot.getPath(), distribution.getManifest()),
                        new File(distributionDirectory.getPath(), "distribution-manifest.json"));
            }
        }

        if (buildManifest.getPackageType() != null) {
            setPackageType(buildManifest.getPackageType());
        }
        setDescription(buildManifest.getDescription());
        setSummary(buildManifest.getSummary());

        List<VpkBuildManifest.Component> components = buildManifest.getComponents();
        if (components != null) {
            for (VpkBuildManifest.Component component : components) {
                File sourceFile = new File(relativeRoot.getPath(), component.getPath());
                File targetFile = new File(buildDirectory.getPath(),
                        "components/" + component.getStep() + "/" + sourceFile.getName());
                copyFiles(sourceFile, targetFile);

                if (sourceFile.getName().toLowerCase().endsWith(".csv")) {
                    File xmlSourceFile = replaceExtension(sourceFile, ".xml");
                    if (xmlSourceFile.exists()) {
                        copyFiles(xmlSourceFile, new File(targetFile.getParent(), xmlSourceFile.getName()));
                    }
                }
            }
        }

        createXmlFile(buildDirectory);
        File vpkFile = new File(workingDirectory.getPath(), "packages/" + buildManifest.getName() + ".vpk");
        pack(buildDirectory, vpkFile);
        return vpkFile;
    }

    /**
     * Lists component paths in {@code buildManifest} that don't exist under {@code relativeRoot}.
     * Ordered builds still skip these (unchanged behaviour); callers show them as a warning.
     *
     * @param buildManifest the package manifest
     * @param relativeRoot  the directory the manifest's paths are relative to
     * @return the missing component paths, in manifest order
     */
    public static List<String> findMissingComponentFiles(VpkBuildManifest buildManifest, File relativeRoot) {
        List<String> missing = new ArrayList<>();
        if (buildManifest != null && buildManifest.getComponents() != null) {
            for (VpkBuildManifest.Component component : buildManifest.getComponents()) {
                if (component.getPath() == null || !new File(relativeRoot.getPath(), component.getPath()).exists()) {
                    missing.add(component.getPath());
                }
            }
        }
        return missing;
    }

    /**
     * Checks the {@code .xml} manifest beside each data {@code .csv} in the package for values Vault
     * rejects at import (see {@link DataStepManifestCheck}). Used to warn before an Ordered build; it
     * does not change what the build writes. Missing CSV or XML files are not reported here.
     *
     * @param buildManifest the package manifest
     * @param relativeRoot  the directory the manifest's paths are relative to
     * @return one message per problem, each prefixed with the XML file path
     */
    public static List<String> findDataManifestProblems(VpkBuildManifest buildManifest, File relativeRoot) {
        List<String> problems = new ArrayList<>();
        if (buildManifest == null || buildManifest.getComponents() == null) {
            return problems;
        }
        for (VpkBuildManifest.Component component : buildManifest.getComponents()) {
            String path = component.getPath();
            if (path == null || !path.toLowerCase(Locale.ROOT).endsWith(".csv")) {
                continue;
            }
            File xmlFile = new File(relativeRoot.getPath(), path.substring(0, path.length() - 4) + ".xml");
            if (xmlFile.isFile()) {
                problems.addAll(DataStepManifestCheck.findProblems(xmlFile));
            }
        }
        return problems;
    }

    /**
     * Resolves an unordered package's manifest paths and plans its layout without writing anything.
     * Used for the build itself and for previewing the package.
     *
     * @param buildManifest the package manifest
     * @param relativeRoot  the directory the manifest's paths are relative to
     * @return the plan plus any errors found while resolving paths
     */
    public static UnorderedBuildResult planUnordered(VpkBuildManifest buildManifest, File relativeRoot) {
        List<File> mdlFiles = new ArrayList<>();
        List<File> csvFiles = new ArrayList<>();
        List<File> settingsFiles = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        List<String> extraErrors = new ArrayList<>();

        if (buildManifest.getComponents() != null) {
            for (VpkBuildManifest.Component component : buildManifest.getComponents()) {
                String path = component.getPath();
                File file = path != null ? new File(relativeRoot.getPath(), path) : null;
                if (file == null || !file.isFile()) {
                    missing.add(String.valueOf(path));
                    continue;
                }
                String lowerCaseName = file.getName().toLowerCase();
                if (lowerCaseName.endsWith(".mdl")) {
                    mdlFiles.add(file);
                } else if (lowerCaseName.endsWith(".csv")) {
                    csvFiles.add(file);
                } else if (lowerCaseName.endsWith(".json")) {
                    extraErrors.add(path + ": .json files go in the Settings section of an unordered package, "
                            + "not in Components.");
                } else {
                    extraErrors.add(path + ": unsupported component file type.");
                }
            }
        }
        if (buildManifest.getSettings() != null) {
            for (String path : buildManifest.getSettings()) {
                File file = path != null ? new File(relativeRoot.getPath(), path) : null;
                if (file == null || !file.isFile()) {
                    missing.add(String.valueOf(path));
                } else {
                    settingsFiles.add(file);
                }
            }
        }

        boolean hasJavaSdk = buildManifest.getJavaSdk() != null;
        if (hasJavaSdk) {
            String javaSdkPath = buildManifest.getJavaSdk().getPath();
            if (javaSdkPath == null || !javaSdkPath.replace('\\', '/').contains(JAVA_SDK_SOURCE_ROOT)) {
                extraErrors.add("Java SDK path must be inside " + JAVA_SDK_SOURCE_ROOT + ": " + javaSdkPath);
            }
        }
        boolean hasWebSdk = buildManifest.getWebSdk() != null
                && buildManifest.getWebSdk().getDistributions() != null
                && !buildManifest.getWebSdk().getDistributions().isEmpty();

        UnorderedPackageLayout.Plan plan = UnorderedPackageLayout.plan(new UnorderedPackageLayout.Inputs(
                mdlFiles, csvFiles, settingsFiles, missing, hasJavaSdk, hasWebSdk));
        return new UnorderedBuildResult(null, plan, extraErrors);
    }

    /**
     * Builds an unordered (26R3+) VPK: validates the whole package first and writes nothing if
     * there are errors; otherwise stages Java SDK and Web SDK sources exactly as Ordered builds do,
     * writes {@code components/<Type>/<name>/}, {@code data/DSET-<n>-<object>/} and
     * {@code settings/}, writes an unordered {@value #VAULT_PACKAGE_FILENAME}, and zips the result.
     *
     * <p>Unlike {@link #pack(File, File)}, this does not regenerate checksums afterwards: the
     * layout writer already produced them, and the Ordered checksum format would be wrong for the
     * unordered folder layout.
     *
     * @param buildManifest    the package manifest
     * @param workingDirectory directory used as the build root and package output location
     * @param relativeRoot     directory used to resolve the manifest's relative paths
     * @param username         fallback author when the manifest does not specify one
     * @param vaultId          Vault ID written to the package source element
     * @return the result; {@link UnorderedBuildResult#getVpkFile()} is {@code null} if validation failed
     */
    public UnorderedBuildResult buildUnordered(VpkBuildManifest buildManifest,
                                               File workingDirectory,
                                               File relativeRoot,
                                               String username,
                                               Integer vaultId) {
        UnorderedBuildResult planResult = planUnordered(buildManifest, relativeRoot);
        if (planResult.hasErrors()) {
            return planResult;
        }

        File buildDirectory = new File(workingDirectory.getPath(), "build");
        if (buildDirectory.exists()) {
            try {
                FileUtils.deleteDirectory(buildDirectory);
            } catch (Exception failure) {
                logger.error(failure.getMessage(), failure);
            }
        }
        makeDirectories(buildDirectory);

        setName(buildManifest.getName());
        if (getSource() == null) {
            setSource(new Source());
        }
        getSource().setVault(vaultId);
        getSource().setAuthor(StringUtils.isNotBlank(buildManifest.getAuthor())
                ? buildManifest.getAuthor()
                : username);

        stageSdkSources(buildManifest, buildDirectory, relativeRoot);

        if (buildManifest.getPackageType() != null) {
            setPackageType(buildManifest.getPackageType());
        }
        setDescription(buildManifest.getDescription());
        setSummary(buildManifest.getSummary());

        UnorderedPackageLayout.write(planResult.getPlan(), buildDirectory);
        if (createUnorderedXmlFile(buildDirectory) == null) {
            return new UnorderedBuildResult(null, planResult.getPlan(),
                    List.of("Failed to write " + VAULT_PACKAGE_FILENAME + " in " + buildDirectory.getPath()));
        }

        File vpkFile = new File(workingDirectory.getPath(), "packages/" + buildManifest.getName() + ".vpk");
        try {
            packUnordered(buildDirectory, vpkFile);
        } catch (Exception failure) {
            logger.error("Failed to pack VPK at " + vpkFile, failure);
            return new UnorderedBuildResult(null, planResult.getPlan(),
                    List.of("Failed to write " + vpkFile.getName() + ": " + failure.getMessage()));
        }
        return new UnorderedBuildResult(vpkFile, planResult.getPlan(), List.of());
    }

    /**
     * Zips an already-laid-out unordered build directory into a VPK without regenerating
     * checksums (see {@link #buildUnordered}).
     *
     * @param buildDirectory the staged package contents
     * @param packageFile    the output VPK archive
     * @throws Exception if the archive cannot be written
     */
    @JsonIgnore
    public void packUnordered(File buildDirectory, File packageFile) throws Exception {
        makeDirectories(packageFile.getParentFile());
        FileIO.zipFiles(packageFile, getVpkFiles(buildDirectory), buildDirectory, null, false);
    }

    /**
     * Copies Java SDK sources and Web SDK distributions into the build directory, mirroring the
     * Ordered build's staging so both formats package SDK code identically. Also runs each
     * distribution's build shell script, if it has one, without waiting for it to finish.
     * When there is Web SDK content but no Java SDK content, the {@code <javasdk>} element is set to
     * the {@code incremental} deployment option.
     *
     * @param buildManifest the package manifest
     * @param buildDirectory the directory the package is staged in
     * @param relativeRoot the directory the manifest's paths are relative to
     */
    private void stageSdkSources(VpkBuildManifest buildManifest, File buildDirectory, File relativeRoot) {
        VpkBuildManifest.JavaSdk buildManifestJavaSdk = buildManifest.getJavaSdk();
        if (buildManifestJavaSdk != null) {
            setJavaSdk(new JavaSdk());
            getJavaSdk().setDeploymentOption(buildManifestJavaSdk.getDeploymentOption());

            String localPath = buildManifestJavaSdk.getPath().replace('\\', '/');
            localPath = localPath.substring(localPath.lastIndexOf(JAVA_SDK_SOURCE_ROOT));
            File javaSdkBuildDirectory = new File(buildDirectory.getPath(), "javasdk/" + localPath);
            copyFiles(new File(relativeRoot.getPath(), buildManifestJavaSdk.getPath()), javaSdkBuildDirectory);
        }

        VpkBuildManifest.WebSdk webSdk = buildManifest.getWebSdk();
        if (webSdk != null && webSdk.getDistributions() != null) {
            if (buildManifestJavaSdk == null) {
                setJavaSdk(new JavaSdk());
                getJavaSdk().setDeploymentOption(JavaSdk.DeploymentOption.INCREMENTAL);
            }

            for (VpkBuildManifest.WebSdk.Distribution distribution : webSdk.getDistributions()) {
                if (distribution.getShell() != null) {
                    File shell = new File(relativeRoot.getPath(), distribution.getShell());
                    if (shell.exists()) {
                        try {
                            ProcessBuilder shellProcessBuilder = new ProcessBuilder("sh", shell.getName());
                            shellProcessBuilder.directory(shell.getParentFile());
                            shellProcessBuilder.start();
                        } catch (IOException failure) {
                            logger.error(failure.getMessage(), failure);
                        }
                    }
                }

                File distributionDirectory = new File(buildDirectory.getPath(), "websdk/" + distribution.getName());
                makeDirectories(distributionDirectory);

                copyFiles(new File(relativeRoot.getPath(), distribution.getPath()),
                        new File(distributionDirectory.getPath(), "dist"));
                copyFiles(new File(relativeRoot.getPath(), distribution.getManifest()),
                        new File(distributionDirectory.getPath(), "distribution-manifest.json"));
            }
        }
    }

    /**
     * Outcome of planning or building an unordered package.
     */
    public static final class UnorderedBuildResult {

        /** The built VPK, or {@code null} if nothing was built. */
        private final File vpkFile;
        private final UnorderedPackageLayout.Plan plan;
        private final List<String> errors;

        /**
         * Creates a result whose errors are {@code extraErrors} followed by the plan's own errors.
         *
         * @param vpkFile the built VPK, or {@code null} if nothing was built
         * @param plan the layout plan
         * @param extraErrors errors found outside the layout plan, such as unresolved paths
         */
        UnorderedBuildResult(File vpkFile, UnorderedPackageLayout.Plan plan, List<String> extraErrors) {
            this.vpkFile = vpkFile;
            this.plan = plan;
            List<String> allErrors = new ArrayList<>(extraErrors);
            allErrors.addAll(plan.errors());
            this.errors = List.copyOf(allErrors);
        }

        /**
         * Returns the built VPK.
         *
         * @return the built VPK, or {@code null} if nothing was built
         */
        public File getVpkFile() {
            return vpkFile;
        }

        /**
         * Returns the layout plan the build used.
         *
         * @return the layout plan
         */
        public UnorderedPackageLayout.Plan getPlan() {
            return plan;
        }

        /**
         * Returns the errors that block the build.
         *
         * @return every blocking error (path resolution and layout validation)
         */
        public List<String> getErrors() {
            return errors;
        }

        /**
         * Returns the plan's warnings.
         *
         * @return non-blocking warnings
         */
        public List<String> getWarnings() {
            return plan.warnings();
        }

        /**
         * Reports whether the build is blocked.
         *
         * @return {@code true} if the package must not be built
         */
        public boolean hasErrors() {
            return !errors.isEmpty();
        }
    }

    /**
     * Imports {@code packageFile} into Vault, polls the import job until
     * completion, verifies the package, deploys it, and aggregates the
     * deployment outcome into a {@link DeploymentResult}.
     *
     * @param packageFile      the VPK archive to import and deploy
     * @param progressConsumer callback that receives progress updates throughout
     *                         the import, verification, and deployment phases
     * @return a {@link DeploymentResult} describing the outcome and any errors,
     *         warnings, or informational messages produced by Vault
     */
    @JsonIgnore
    public DeploymentResult deployPackage(File packageFile, Consumer<ProgressResult> progressConsumer) {
        DeploymentResult deploymentResult = new DeploymentResult();
        try {
            progressConsumer.accept(new ProgressResult("Preparing Deployment"));

            JobCreateResponse importJobResponse = vaultClient.newRequest(ConfigurationMigrationRequest.class)
                    .setInputPath(packageFile.getAbsolutePath())
                    .importPackage();

            if (importJobResponse.isFailure() || importJobResponse.getJobId() == null) {
                deploymentResult.addErrorMessage("Vault rejected package import: "
                        + describeJobError(importJobResponse));
                return deploymentResult;
            }

            JobStatusResponse importStatusResponse = getJobStatusWithRetry(
                    importJobResponse.getJobId(), progressConsumer, "Import");

            if (!confirmJobFinished(importStatusResponse, importJobResponse.getJobId(), "Import", deploymentResult)) {
                return deploymentResult;
            }
            String importStatus = importStatusResponse.getData().getStatus();

            progressConsumer.accept(new ProgressResult("Checking Deployment Status"));

            Job.Link packageLink = importStatusResponse.getData().getLinks().stream()
                    .filter(link -> "artifacts".equals(link.getRel()))
                    .findFirst()
                    .orElse(null);

            if (packageLink == null) {
                deploymentResult.addErrorMessage("Vault job completed with status '" + importStatus
                        + "' but returned no artifact logs. The package may be entirely empty or invalid.");
                return deploymentResult;
            }

            String packageId = extractPackageId(packageLink.getHref());

            PackageImportResultsResponse importResults = vaultClient
                    .newRequest(ConfigurationMigrationRequest.class)
                    .retrievePackageImportResults(packageId);

            if (!importResults.isSuccessful()) {
                deploymentResult.addErrorMessage(importResults.getResponseMessage());
                return deploymentResult;
            }

            progressConsumer.accept(new ProgressResult("Imported Package"));

            String packageStatus = importResults.getVaultPackage().getPackageStatus();
            if (!PACKAGE_STATUS_IMPORTED.equals(packageStatus) && !PACKAGE_STATUS_VERIFIED.equals(packageStatus)) {
                deploymentResult.addErrorMessage("Package verification failed with status: " + packageStatus);
                return deploymentResult;
            }

            progressConsumer.accept(new ProgressResult("Deploying Package"));

            JobCreateResponse deployJobResponse = vaultClient
                    .newRequest(ConfigurationMigrationRequest.class)
                    .deployPackage(packageId);

            if (deployJobResponse.isFailure() || deployJobResponse.getJobId() == null) {
                deploymentResult.addErrorMessage("Vault rejected package deployment: "
                        + describeJobError(deployJobResponse));
                return deploymentResult;
            }

            JobStatusResponse deployStatusResponse = getJobStatusWithRetry(
                    deployJobResponse.getJobId(), progressConsumer, "Deployment");

            if (!confirmJobFinished(deployStatusResponse, deployJobResponse.getJobId(), "Deployment", deploymentResult)) {
                return deploymentResult;
            }

            PackageDeploymentResultsResponse deployResults = vaultClient
                    .newRequest(ConfigurationMigrationRequest.class)
                    .retrievePackageDeployResults(packageId);

            if (deployResults.isFailure() || deployResults.getResponseDetails() == null) {
                deploymentResult.addErrorMessage("Vault API failed to return the deployment results: "
                        + deployResults.getResponseMessage());
                return deploymentResult;
            }

            recordDeploymentOutcome(deployResults, packageFile, progressConsumer, deploymentResult);

        } catch (Exception failure) {
            logger.error("Exception during deployment", failure);
            deploymentResult.addErrorMessage("Exception during deployment: " + failure.getMessage());
        }
        return deploymentResult;
    }

    /**
     * Describes the error contained within a job creation response.
     *
     * @param response the job creation response
     * @return the error message
     */
    private static String describeJobError(JobCreateResponse response) {
        String message = response.getResponseMessage();
        if (response.getErrors() != null && !response.getErrors().isEmpty()) {
            message += " - " + response.getErrors().get(0).getMessage();
        }
        return message;
    }

    /**
     * Extracts the package ID from the given href string.
     *
     * @param href the href string
     * @return the extracted package ID
     */
    private static String extractPackageId(String href) {
        int start = href.lastIndexOf(PACKAGE_PATH_TOKEN) + PACKAGE_PATH_TOKEN.length();
        int end = href.lastIndexOf(IMPORT_RESULTS_PATH_TOKEN);
        return href.substring(start, end);
    }

    /**
     * Aggregates the results of a package deployment into the {@link DeploymentResult}.
     *
     * @param deployResults    the results returned from the Vault API
     * @param packageFile      the original VPK file
     * @param progressConsumer callback for progress updates
     * @param deploymentResult the result object to populate
     */
    private void recordDeploymentOutcome(PackageDeploymentResultsResponse deployResults,
                                         File packageFile,
                                         Consumer<ProgressResult> progressConsumer,
                                         DeploymentResult deploymentResult) {
        PackageDeploymentResultsResponse.ResponseDetails details = deployResults.getResponseDetails();
        String status = details.getPackageStatus();
        String packageName = packageFile.getName()
                .replaceAll("(?i)\\.vpk$", "")
                .replaceAll("(?i)\\.zip$", "");

        Severity severity = new Severity();
        String statusSuffix = describeStatus(status, severity);

        String friendlyMessage = "Package " + packageName + " has " + statusSuffix + ".";
        progressConsumer.accept(new ProgressResult(friendlyMessage));

        String deployedCount = readDeployedCount(details);
        String failedCount = stringValue(details.get("failed"), "0");
        String warningsCount = stringValue(details.get("deployed_with_warnings"), "0");

        if (!"0".equals(failedCount)) severity.hasErrors = true;
        if (!"0".equals(warningsCount)) severity.hasWarnings = true;

        String summaryLine = "Summary: " + deployedCount + " Deployed, "
                + failedCount + " Failed, " + warningsCount + " Warnings";

        addBySeverity(deploymentResult, friendlyMessage, severity);
        addBySeverity(deploymentResult, summaryLine, severity);

        recordDeploymentLogs(details, deploymentResult, severity);
        recordPackageStepResults(details, deploymentResult);
    }

    /**
     * Translates a Vault package status into a human-readable description and updates the severity level.
     *
     * @param status   the raw status string from Vault
     * @param severity the severity tracker to update
     * @return a human-readable status description
     */
    private static String describeStatus(String status, Severity severity) {
        if (status == null) {
            return "finished with status: null";
        }
        if (PACKAGE_STATUS_DEPLOYED.equalsIgnoreCase(status)) {
            return "been successfully deployed";
        }
        if (PACKAGE_STATUS_FAILED.equalsIgnoreCase(status)) {
            severity.hasErrors = true;
            return "failed to deploy";
        }
        if (PACKAGE_STATUS_VERIFIED.equalsIgnoreCase(status)) {
            return "been successfully verified";
        }
        if (PACKAGE_STATUS_WARNINGS.equalsIgnoreCase(status)) {
            severity.hasWarnings = true;
            return "been deployed with warnings";
        }
        if ("error".equalsIgnoreCase(status)
                || "error__v".equalsIgnoreCase(status)
                || "errors_encountered__v".equalsIgnoreCase(status)) {
            severity.hasErrors = true;
            return "encountered an error";
        }
        String lowerCaseStatus = status.toLowerCase();
        if (lowerCaseStatus.contains("error") || lowerCaseStatus.contains("fail")) {
            severity.hasErrors = true;
        }
        return "finished with status: " + status.replace("__v", "").replace("_", " ");
    }

    /**
     * Records any deployment log filenames returned by Vault into the deployment result.
     *
     * @param details          the response details containing the log list
     * @param deploymentResult the result object to populate
     * @param severity         the current severity context
     */
    private static void recordDeploymentLogs(PackageDeploymentResultsResponse.ResponseDetails details,
                                             DeploymentResult deploymentResult,
                                             Severity severity) {
        Object rawLogs = details.get("deployment_log");
        if (!(rawLogs instanceof List<?> logs) || logs.isEmpty()) {
            return;
        }

        addBySeverity(deploymentResult, "\nVault Deployment Logs:", severity);
        for (Object rawLog : logs) {
            String filename = readField(rawLog, "filename");
            if (filename != null) {
                addBySeverity(deploymentResult, " • " + filename, severity);
            }
        }
    }

    /**
     * Records detailed results for each package step and component into the deployment result.
     *
     * @param details          the response details containing step and component results
     * @param deploymentResult the result object to populate
     */
    private static void recordPackageStepResults(PackageDeploymentResultsResponse.ResponseDetails details,
                                                 DeploymentResult deploymentResult) {
        Object rawSteps = details.get("package_steps");
        if (!(rawSteps instanceof List<?> steps)) {
            return;
        }

        for (Object rawStep : steps) {
            Object rawComponents = readObject(rawStep, "package_components");
            if (!(rawComponents instanceof List<?> components)) {
                continue;
            }

            for (Object rawComponent : components) {
                String componentStatus = readField(rawComponent, "status");
                String componentMessage = readField(rawComponent, "response_message");
                String componentName = readField(rawComponent, "name");
                String componentType = readField(rawComponent, "type");

                if (componentMessage == null || componentMessage.isEmpty() || "SUCCESS".equalsIgnoreCase(componentMessage)) {
                    continue;
                }

                String detailedMessage = componentName + " (" + componentType + "): " + componentMessage;
                if (PACKAGE_STATUS_FAILED.equalsIgnoreCase(componentStatus)) {
                    deploymentResult.addErrorMessage(detailedMessage);
                } else if (PACKAGE_STATUS_WARNINGS.equalsIgnoreCase(componentStatus)
                        || componentMessage.toLowerCase().contains("warning")) {
                    deploymentResult.addWarnMessage(detailedMessage);
                } else {
                    deploymentResult.addInfoMessage(detailedMessage);
                }
            }
        }
    }

    /**
     * Adds a message to the deployment result based on the specified severity.
     *
     * @param result   the result object to populate
     * @param message  the message to add
     * @param severity the severity context
     */
    private static void addBySeverity(DeploymentResult result, String message, Severity severity) {
        if (severity.hasErrors) {
            result.addErrorMessage(message);
        } else if (severity.hasWarnings) {
            result.addWarnMessage(message);
        } else {
            result.addInfoMessage(message);
        }
    }

    /**
     * Reads a string field from a container object (either a {@link VaultModel} or a {@link Map}).
     *
     * @param container the object to read from
     * @param key       the field name
     * @return the string value, or {@code null} if not found or not a string
     */
    private static String readField(Object container, String key) {
        Object value = readObject(container, key);
        return value instanceof String text ? text : null;
    }

    /**
     * Reads an object from a container (either a {@link VaultModel} or a {@link Map}).
     *
     * @param container the object to read from
     * @param key       the field name
     * @return the object value, or {@code null} if not found
     */
    private static Object readObject(Object container, String key) {
        if (container instanceof VaultModel model) {
            return model.get(key);
        }
        if (container instanceof Map<?, ?> map) {
            return map.get(key);
        }
        return null;
    }

    /**
     * Returns the string representation of an object, or a fallback value if the object is null.
     *
     * @param value    the object to convert
     * @param fallback the value to return if {@code value} is {@code null}
     * @return the string value
     */
    private static String stringValue(Object value, String fallback) {
        return value != null ? String.valueOf(value) : fallback;
    }

    /**
     * Number of deployed steps from a deploy results response. VAPIL maps the response's
     * {@code deployed} value to {@code getDeployedComponents()} and stores it under the key
     * {@code deployed_components}, so {@code details.get("deployed")} is always empty.
     *
     * @param details the deploy results details
     * @return the deployed count, or {@code "0"} if Vault returned none
     */
    static String readDeployedCount(PackageDeploymentResultsResponse.ResponseDetails details) {
        Integer deployed = details.getDeployedComponents();
        return deployed != null ? String.valueOf(deployed) : stringValue(details.get("deployed"), "0");
    }

    /**
     * Retrieves the status of a Vault job, retrying if necessary.
     *
     * @param jobId            the ID of the job to poll
     * @param progressConsumer callback for progress updates
     * @param jobType          a label for the job type (e.g., "Import", "Deployment")
     * @return the last {@link JobStatusResponse} read, which may still be running if polling ran out;
     *         {@code null} if the wait was interrupted
     */
    private JobStatusResponse getJobStatusWithRetry(int jobId,
                                                    Consumer<ProgressResult> progressConsumer,
                                                    String jobType) {
        try {
            Thread.sleep(1000);
        } catch (InterruptedException interruption) {
            Thread.currentThread().interrupt();
            logger.error(interruption.getMessage());
        }

        JobStatusResponse jobStatusResponse = null;
        for (int tries = 0; tries < MAX_STATUS_RETRIES; tries++) {
            if (tries > 0 && !waitWithProgress(jobId, jobType, progressConsumer)) {
                return null;
            }

            progressConsumer.accept(new ProgressResult("Checking job status for Job ID = " + jobId));
            jobStatusResponse = vaultClient.newRequest(JobRequest.class).retrieveJobStatus(jobId);

            String status = jobStatusResponse.getData() != null ? jobStatusResponse.getData().getStatus() : null;
            if (status != null && (TERMINAL_JOB_STATUSES.contains(status) || STOPPED_JOB_STATUSES.contains(status))) {
                return jobStatusResponse;
            }
        }
        return jobStatusResponse;
    }

    /**
     * Checks that a polled job finished, and otherwise records why it did not: a job Vault stopped
     * is an error, and a job still running when polling ended (or when the wait was interrupted)
     * is a warning that points the user to Vault for the result.
     *
     * @param jobStatusResponse the last status read for the job, or {@code null} if polling was interrupted
     * @param jobId             the job ID
     * @param jobType           a label for the job type, for example "Import"
     * @param deploymentResult  the result that receives the error or warning
     * @return {@code true} if the job reached a finished status
     */
    static boolean confirmJobFinished(JobStatusResponse jobStatusResponse, int jobId, String jobType,
                                      DeploymentResult deploymentResult) {
        String status = jobStatusResponse != null && jobStatusResponse.getData() != null
                ? jobStatusResponse.getData().getStatus()
                : null;
        if (status != null && TERMINAL_JOB_STATUSES.contains(status)) {
            return true;
        }
        if (status != null && STOPPED_JOB_STATUSES.contains(status)) {
            deploymentResult.addErrorMessage("Vault stopped the " + jobType.toLowerCase(Locale.ROOT)
                    + " job (Job ID " + jobId + ") with status " + status + ".");
        } else {
            deploymentResult.addWarnMessage("Vault is still running the " + jobType.toLowerCase(Locale.ROOT)
                    + " job (Job ID " + jobId + "). Check Admin > Deployment > Inbound Packages for the result.");
        }
        return false;
    }

    /**
     * Waits for a specified interval while providing progress updates for a specific job type.
     *
     * @param jobId            the ID of the job being waited on
     * @param jobType          the label for the job type
     * @param progressConsumer callback for progress updates
     * @return {@code true} if the wait completed; {@code false} if interrupted
     */
    private static boolean waitWithProgress(int jobId, String jobType, Consumer<ProgressResult> progressConsumer) {
        try {
            for (int i = 0; i < JOB_WAIT_SECONDS; i++) {
                progressConsumer.accept(new ProgressResult("Waiting " + (JOB_WAIT_SECONDS - i)
                        + " seconds for " + jobType + " Job ID = " + jobId));
                Thread.sleep(1000);
            }
            return true;
        } catch (InterruptedException interruption) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /**
     * Scans the directory for all files matching supported VPK extensions.
     *
     * @param directory the directory to scan
     * @return a list of matching files
     */
    private List<File> getVpkFiles(File directory) {
        return FileIO.getFiles(directory, SUPPORTED_VPK_EXTENSIONS);
    }

    /**
     * Prepares VPK components by generating MD5 checksums and per-component manifests (XML).
     *
     * @param directory the directory containing the components
     */
    private void prepareVpkFiles(File directory) {
        List<File> files = getVpkFiles(directory);
        if (files == null) {
            return;
        }

        for (File componentFile : files) {
            try {
                String fileName = componentFile.getName();
                String componentName = fileName.substring(0, fileName.lastIndexOf("."));
                String md5 = Checksum.getMd5(componentFile);
                String lowerCaseName = fileName.toLowerCase();

                if (lowerCaseName.endsWith(".mdl")) {
                    prepareMdlFile(componentFile, componentName, md5);
                } else if (lowerCaseName.endsWith(".csv")) {
                    prepareCsvFile(componentFile, md5);
                }
            } catch (IOException failure) {
                logger.error(failure.getMessage(), failure);
            }
        }
    }

    /**
     * Prepares an MDL component for packaging.
     *
     * @param componentFile the MDL file
     * @param componentName the name of the component
     * @param md5           the MD5 checksum of the file
     * @throws IOException if file access fails
     */
    private void prepareMdlFile(File componentFile, String componentName, String md5) throws IOException {
        String content = new String(Files.readAllBytes(componentFile.toPath()), StandardCharsets.UTF_8);
        if (isMultiMdl(content)) {
            prepareMultiMdlManifest(componentFile, componentName, md5);
        } else {
            prepareSingleMdlChecksum(componentFile, componentName, md5);
        }
    }

    /**
     * Prepares a manifest (XML) for a multi-command MDL file.
     *
     * @param componentFile the MDL file
     * @param componentName the name of the component
     * @param md5           the MD5 checksum of the file
     * @throws IOException if file access fails
     */
    private void prepareMultiMdlManifest(File componentFile, String componentName, String md5) throws IOException {
        File md5File = replaceExtension(componentFile, ".md5");
        if (md5File.exists()) {
            md5File.delete();
        }

        File xmlFile = replaceExtension(componentFile, ".xml");
        logger.info(xmlFile.getAbsolutePath());

        StepManifest stepManifest;
        if (xmlFile.exists()) {
            String xmlContent = new String(Files.readAllBytes(xmlFile.toPath()), StandardCharsets.UTF_8);
            stepManifest = new XmlMapper().readValue(xmlContent, StepManifest.class);
        } else {
            stepManifest = new StepManifest();
            stepManifest.setLabel(componentName);
        }

        if (!md5.equals(stepManifest.getChecksum())) {
            stepManifest.setChecksum(md5);
            logger.info("RECREATE: " + xmlFile);
            XmlMapper xmlMapper = new XmlMapper();
            xmlMapper.enable(SerializationFeature.INDENT_OUTPUT);
            xmlMapper.writeValue(xmlFile, stepManifest);
        } else {
            logger.info("VALID: " + xmlFile);
        }
    }

    /**
     * Prepares a simple checksum file (.md5) for a single-command MDL file.
     *
     * @param componentFile the MDL file
     * @param componentName the name of the component
     * @param md5           the MD5 checksum of the file
     * @throws IOException if file access fails
     */
    private void prepareSingleMdlChecksum(File componentFile, String componentName, String md5) throws IOException {
        File md5File = new File(componentFile.getParent(), componentName + ".md5");
        String validContent = md5 + " " + componentName;

        if (!md5File.exists()) {
            logger.info("CREATE: " + md5File);
            FileIO.writeFileContent(md5File, validContent);
            return;
        }

        String existingContent = new String(Files.readAllBytes(md5File.toPath()), StandardCharsets.UTF_8);
        if (!validContent.equals(existingContent)) {
            logger.info("RECREATE: " + md5File);
            FileIO.writeFileContent(md5File, validContent);
        } else {
            logger.info("VALID: " + md5File);
        }
    }

    /**
     * Prepares a manifest (XML) for a CSV data component.
     *
     * @param componentFile the CSV file
     * @param md5           the MD5 checksum of the file
     * @throws IOException if file access fails
     */
    private void prepareCsvFile(File componentFile, String md5) throws IOException {
        File xmlFile = replaceExtension(componentFile, ".xml");
        CsvManifest csvManifest;
        if (xmlFile.exists()) {
            String xmlContent = new String(Files.readAllBytes(xmlFile.toPath()), StandardCharsets.UTF_8);
            csvManifest = new XmlMapper().readValue(xmlContent, CsvManifest.class);
        } else {
            csvManifest = new CsvManifest();
            csvManifest.setLabel(componentFile.getName());
            csvManifest.setCsvDataStep(new CsvDataStep());
        }

        boolean hasChange = false;
        if (!md5.equals(csvManifest.getChecksum())) {
            csvManifest.setChecksum(md5);
            hasChange = true;
        }

        CsvDataStep csvDataStep = csvManifest.getCsvDataStep();
        if (csvDataStep != null) {
            int rowCount = FileIO.getCsvRowCount(componentFile) - 1;
            if (csvDataStep.getRecordCount() == null || csvDataStep.getRecordCount() != rowCount) {
                csvDataStep.setRecordCount(rowCount);
                hasChange = true;
            }
        }

        if (hasChange) {
            XmlMapper xmlMapper = new XmlMapper();
            xmlMapper.enable(SerializationFeature.INDENT_OUTPUT);
            xmlMapper.writeValue(xmlFile, csvManifest);
        }
    }

    /**
     * Replaces the file extension of the given file with a new one.
     *
     * @param file         the original file
     * @param newExtension the new extension (including the dot)
     * @return a new File object with the updated extension
     */
    private static File replaceExtension(File file, String newExtension) {
        String path = file.getAbsolutePath();
        return new File(path.substring(0, path.lastIndexOf(".")) + newExtension);
    }

    /**
     * Heuristically determines if an MDL file contains multiple commands: removes all whitespace and
     * counts command verbs that start the text or follow a {@code ;}.
     *
     * @param mdl the MDL content to analyze
     * @return {@code true} if multiple commands are detected; {@code false} otherwise
     */
    private static boolean isMultiMdl(String mdl) {
        if (mdl == null) {
            return false;
        }
        String compactMdl = ";" + StringUtils.normalizeSpace(mdl).replace(" ", "");
        int commandCount = 0;
        for (MdlResponse.CommandType commandType : MdlResponse.CommandType.values()) {
            commandCount += StringUtils.countMatches(compactMdl, ";" + commandType.getValue());
        }
        return commandCount > 1;
    }

    /**
     * Recursively copies files or directories from source to target.
     *
     * @param source the source file or directory
     * @param target the target file or directory
     */
    private void copyFiles(File source, File target) {
        if (source.isDirectory()) {
            makeDirectories(target);
            File[] files = source.listFiles();
            if (files != null) {
                for (File file : files) {
                    copyFiles(file, new File(target, file.getName()));
                }
            }
            return;
        }

        try {
            makeDirectories(target.getParentFile());
            Files.copy(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException failure) {
            logger.error(failure.getMessage(), failure);
        }
    }

    /** Tracker for the highest severity level encountered during deployment. */
    private static final class Severity {

        /** Whether any error was seen; errors take precedence over warnings. */
        boolean hasErrors;

        /** Whether any warning was seen. */
        boolean hasWarnings;
    }

    /** Vault package types accepted by the Configuration Migration API. */
    public enum PackageType {
        MIGRATION("migration__v"),
        TESTDATA("test_data__sys");

        private final String value;

        /**
         * Constructs the PackageType.
         *
         * @param value the string value
         */
        PackageType(String value) {
            this.value = value;
        }

        /**
         * Gets the string value of the package type.
         *
         * @return the string value
         */
        public String getValue() {
            return value;
        }
    }

    /**
     * Java SDK section of the package manifest. Carries the deployment option
     * that controls how the Java SDK contents are applied during deployment.
     */
    public static class JavaSdk extends VaultModel {

        /** Strategies for applying Java SDK contents during deployment. */
        public enum DeploymentOption {
            NONE("none"),
            DELETE_ALL("delete_all"),
            INCREMENTAL("incremental"),
            REPLACE_ALL("replace_all");

            private final String value;

            /**
             * Constructs the DeploymentOption.
             *
             * @param value the string value
             */
            DeploymentOption(String value) {
                this.value = value;
            }

            /**
             * Gets the string value of the deployment option.
             *
             * @return the string value
             */
            public String getValue() {
                return value;
            }
        }

        @JacksonXmlProperty(localName = "deployment_option")
        private String deploymentOption;

        /**
         * Constructs a new JavaSdk.
         */
        @JsonIgnore
        public JavaSdk() {
        }

        /**
         * Constructs a new JavaSdk with the given deployment option.
         *
         * @param deploymentOption the deployment option
         */
        @JsonIgnore
        public JavaSdk(DeploymentOption deploymentOption) {
            setDeploymentOption(deploymentOption);
        }

        /**
         * Gets the deployment option.
         *
         * @return the deployment option
         */
        @JsonGetter
        public String getDeploymentOption() {
            return deploymentOption;
        }

        /**
         * Sets the deployment option.
         *
         * @param deploymentOption the new deployment option
         * @return this JavaSdk instance
         */
        @JsonAnySetter
        public JavaSdk setDeploymentOption(String deploymentOption) {
            this.deploymentOption = deploymentOption;
            return this;
        }

        /**
         * Sets the deployment option using the enum.
         *
         * @param deploymentOption the new deployment option
         */
        @JsonIgnore
        public void setDeploymentOption(DeploymentOption deploymentOption) {
            this.deploymentOption = deploymentOption.getValue();
        }
    }

    /** Source section of the package manifest, identifying its origin Vault. */
    public static class Source extends VaultModel {

        @JacksonXmlProperty(localName = "vault")
        private Integer vault;

        @JacksonXmlProperty(localName = "author")
        private String author;

        /**
         * Gets the vault ID.
         *
         * @return the vault ID
         */
        @JsonGetter
        public Integer getVault() {
            return vault;
        }

        /**
         * Sets the vault ID.
         *
         * @param vault the new vault ID
         */
        @JsonSetter
        public void setVault(Integer vault) {
            this.vault = vault;
        }

        /**
         * Gets the author.
         *
         * @return the author
         */
        @JsonGetter
        public String getAuthor() {
            return author;
        }

        /**
         * Sets the author.
         *
         * @param author the new author
         */
        @JsonSetter
        public void setAuthor(String author) {
            this.author = author;
        }
    }
}
