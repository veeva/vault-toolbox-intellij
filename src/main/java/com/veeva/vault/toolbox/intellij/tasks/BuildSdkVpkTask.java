package com.veeva.vault.toolbox.intellij.tasks;

import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VfsUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.veeva.vault.toolbox.core.config.VaultPackage;
import com.veeva.vault.toolbox.core.models.VpkBuildManifest;
import com.veeva.vault.toolbox.core.vpk.UnorderedPackageLayout;
import com.veeva.vault.toolbox.intellij.settings.AppSettings;
import com.veeva.vault.toolbox.core.utils.FileIO;
import com.veeva.vault.toolbox.intellij.ui.Message;
import org.apache.commons.io.FileUtils;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.util.List;

/**
 * Builds a Java SDK VPK from the Java sources rooted at the supplied virtual file.
 * The package is assembled with both the SDK code and any associated MDL components
 * staged in {@code mdl/deploy/}.
 */
public class BuildSdkVpkTask extends ToolboxTask {
    private static final Logger logger = LoggerFactory.getLogger(BuildSdkVpkTask.class);
    private static final String JAVA_SOURCE_ROOT = "/src/main/java/com/veeva/vault/custom";

    private final VirtualFile sdkSourceRoot;
    private File vpkOutputFolder;
    private boolean buildFailed;

    /**
     * Creates a task that packages the Java SDK sources under the given directory.
     *
     * @param project       the IntelliJ project, may be {@code null}
     * @param sdkSourceRoot the root directory containing the Java SDK sources to package
     */
    public BuildSdkVpkTask(@Nullable Project project, @NotNull VirtualFile sdkSourceRoot) {
        super(project, "Building VPK");
        this.sdkSourceRoot = sdkSourceRoot;
    }

    /**
     * Orchestrates the VPK creation process in a background thread.
     *
     * @param indicator the progress indicator for the background task
     */
    @Override
    public void run(@NotNull ProgressIndicator indicator) {
        try {
            createVpk();
        }
        catch (Exception buildFailure) {
            logger.error(buildFailure.getMessage(), buildFailure);
        }
    }

    /**
     * Handles the core logic of assembling the VPK, including generating the manifest,
     * staging MDL components, and copying Java SDK source code.
     */
    private void createVpk() {
        try {
            String javaSourcePath = sdkSourceRoot.getPath();
            javaSourcePath = javaSourcePath.substring(javaSourcePath.lastIndexOf(JAVA_SOURCE_ROOT));

            File projectVpkFolder = new File(toolboxProject.getVpkDirectory().getPath(), toolboxProject.getProject().getName());
            vpkOutputFolder = projectVpkFolder;
            File buildDirectory = new File(projectVpkFolder.getPath(), "/build");
            if (buildDirectory.exists()) {
                try {
                    FileUtils.deleteDirectory(buildDirectory);
                } catch (Exception deleteFailure) {
                    logger.error(deleteFailure.getMessage(), deleteFailure);
                }
            }

            VaultPackage vaultPackage = new VaultPackage(toolboxProject.getVaultClient());
            vaultPackage.setName(toolboxProject.getProject().getName().replace(" ", "-").toUpperCase());
            vaultPackage.setSource(new VaultPackage.Source());

            if (toolboxProject.getVaultUser() != null) {
                vaultPackage.getSource().setAuthor(toolboxProject.getVaultUser().getUserName());
                vaultPackage.getSource().setVault(toolboxProject.getVaultId());
            }

            vaultPackage.setJavaSdk(new VaultPackage.JavaSdk());
            vaultPackage.getJavaSdk().setDeploymentOption(VaultPackage.JavaSdk.DeploymentOption.INCREMENTAL);
            vaultPackage.setPackageType(VaultPackage.PackageType.MIGRATION);
            vaultPackage.setDescription("VPK Deployment SDK");
            vaultPackage.setSummary("VPK Deployment SDK");

            if (AppSettings.getDefaultVpkFormat() == VpkBuildManifest.Format.UNORDERED) {
                createUnorderedVpk(vaultPackage, projectVpkFolder, buildDirectory, javaSourcePath);
                return;
            }

            vaultPackage.createXmlFile(buildDirectory);

            File componentBuildDirectory = new File(buildDirectory, "/components");
            File deployComponentDirectory = new File(toolboxProject.getMdlDirectory().getPath(), "deploy");
            VirtualFile componentDirectory = VfsUtil.findFileByIoFile(deployComponentDirectory, true);
            copyToBuild(componentBuildDirectory, componentDirectory, "");

            File codeBuildDirectory = new File(buildDirectory, "/javasdk");
            copyToBuild(codeBuildDirectory, sdkSourceRoot, javaSourcePath);

            File vpkFile = new File(projectVpkFolder.getPath(), "/" + toolboxProject.getProject().getName() + ".vpk");
            vaultPackage.pack(buildDirectory, vpkFile);

            VirtualFile projectVpkVirtualFolder = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(projectVpkFolder);
            if (projectVpkVirtualFolder != null) {
                projectVpkVirtualFolder.refresh(false, true);
            }

            Message message = toolboxProject.newMessage();
            message.append("Created VPK package : " + vaultPackage.getName() + "\n");
            message.showInformation();
        }
        catch (Exception buildFailure) {
            logger.error(buildFailure.getMessage(), buildFailure);
        }
    }

    /**
     * Unordered (26R3+) variant: lays out {@code mdl/deploy/**} by component type and name instead of
     * copying it verbatim, validates the whole package first, and writes nothing on errors.
     *
     * @param vaultPackage     the package descriptor whose manifest is written into the build directory
     * @param projectVpkFolder the folder that receives the finished {@code .vpk} file
     * @param buildDirectory   the staging directory the package is assembled in
     * @param javaSourcePath   the Java source path, relative to the project, copied under {@code javasdk/}
     * @throws Exception if writing the manifest, the component layout, or the archive fails
     */
    private void createUnorderedVpk(VaultPackage vaultPackage, File projectVpkFolder, File buildDirectory,
                                    String javaSourcePath) throws Exception {
        File deployComponentDirectory = new File(toolboxProject.getMdlDirectory().getPath(), "deploy");
        UnorderedPackageLayout.Plan plan = deployComponentDirectory.isDirectory()
                ? UnorderedPackageLayout.planFromDeployDirectory(deployComponentDirectory, true, false)
                : UnorderedPackageLayout.plan(new UnorderedPackageLayout.Inputs(
                        List.of(), List.of(), List.of(), List.of(), true, false));

        if (plan.hasErrors()) {
            buildFailed = true;
            Message message = toolboxProject.newMessage();
            message.setTitle("VPK Not Built");
            message.append("The package was not built. Fix these problems in mdl/deploy and build again:", true);
            for (String error : plan.errors()) {
                message.append(" • " + error, true);
            }
            message.showError();
            return;
        }

        vaultPackage.createUnorderedXmlFile(buildDirectory);
        UnorderedPackageLayout.write(plan, buildDirectory);
        copyToBuild(new File(buildDirectory, "/javasdk"), sdkSourceRoot, javaSourcePath);

        File vpkFile = new File(projectVpkFolder.getPath(), "/" + toolboxProject.getProject().getName() + ".vpk");
        vaultPackage.packUnordered(buildDirectory, vpkFile);

        VirtualFile projectVpkVirtualFolder = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(projectVpkFolder);
        if (projectVpkVirtualFolder != null) {
            projectVpkVirtualFolder.refresh(false, true);
        }

        Message message = toolboxProject.newMessage();
        message.append("Created unordered VPK package : " + vaultPackage.getName(), true);
        message.append(plan.componentCount() + " component(s) laid out by type from mdl/deploy.", true);
        boolean hasNotes = !plan.warnings().isEmpty() || !plan.skippedFiles().isEmpty();
        for (String warning : plan.warnings()) {
            message.append(" • " + warning, true);
        }
        if (!plan.skippedFiles().isEmpty()) {
            message.append("Skipped (not a component or data file):", true);
            for (String skipped : plan.skippedFiles()) {
                message.append(" • " + skipped, true);
            }
        }
        if (hasNotes) {
            message.showWarning();
        } else {
            message.showInformation();
        }
    }

    /**
     * Recursively copies a virtual file tree into the VPK build directory, mirroring
     * its directory structure under {@code parentName}.
     *
     * @param vpkBuildDirectory the destination root within the VPK build folder
     * @param selectedFile      the source file or directory in the IntelliJ VFS
     * @param parentName        the relative path within the destination root
     */
    private void copyToBuild(File vpkBuildDirectory, VirtualFile selectedFile, String parentName) {
        try {
            if (selectedFile.isDirectory()) {
                File directory = new File(vpkBuildDirectory, parentName);
                FileIO.makeDirectories(directory);
            }
            for (VirtualFile childFile : selectedFile.getChildren()) {
                if (childFile.isDirectory()) {
                    copyToBuild(vpkBuildDirectory, childFile, parentName + "/" + childFile.getName());
                } else {
                    File targetFile = new File(vpkBuildDirectory, parentName + "/" + childFile.getName());
                    try {
                        FileUtils.writeStringToFile(targetFile, new String(childFile.contentsToByteArray()), "UTF-8");
                    } catch (Exception copyFailure) {
                        logger.error(copyFailure.getMessage(), copyFailure);
                    }
                }
            }
        }
        catch (Exception copyFailure) {
            logger.error(copyFailure.getMessage(), copyFailure);
        }
    }

    /**
     * Refreshes the project view and shows a success notification when the task completes successfully.
     */
    @Override
    public void onSuccess() {
        super.onSuccess();
        try {
            if (toolboxProject != null && !buildFailed) {
                Message message = toolboxProject.newMessage();
                message.setTitle("VPK");
                message.append("VPK Created");
                message.showInformation();

                VirtualFile vpkOutputVirtualFolder = VfsUtil.findFileByIoFile(vpkOutputFolder, true);
                selectInProjectView(vpkOutputVirtualFolder);
            }
        }
        catch (Exception completionFailure) {
            logger.error(completionFailure.getMessage(), completionFailure);
        }
    }
}
