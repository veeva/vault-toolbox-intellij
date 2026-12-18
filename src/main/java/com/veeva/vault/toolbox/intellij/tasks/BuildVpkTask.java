package com.veeva.vault.toolbox.intellij.tasks;

import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VfsUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.veeva.vault.toolbox.core.config.VaultPackage;
import com.veeva.vault.toolbox.core.models.VpkBuildManifest;
import com.veeva.vault.toolbox.intellij.settings.AppSettings;
import com.veeva.vault.toolbox.intellij.ui.Message;
import com.veeva.vault.vapil.api.model.common.User;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Builds a VPK from a manifest file and, optionally, immediately deploys the resulting
 * package to the connected vault. The build output is placed in the manifest project's
 * own {@code packages/} and {@code build/} folders.
 */
public class BuildVpkTask extends ToolboxTask {
    private static final Logger logger = LoggerFactory.getLogger(BuildVpkTask.class);
    private static final Integer DEFAULT_VAULT_ID = 1;

    private final VirtualFile manifestVirtualFile;
    private final boolean deploy;
    private final Runnable onComplete;
    private final List<String> buildErrors = new ArrayList<>();
    private final List<String> buildWarnings = new ArrayList<>();

    /**
     * Creates a build task with no completion callback.
     *
     * @param project             the IntelliJ project, may be {@code null}
     * @param manifestVirtualFile the package manifest JSON file
     * @param deploy              {@code true} to deploy the resulting VPK after building
     */
    public BuildVpkTask(@Nullable Project project, @NotNull VirtualFile manifestVirtualFile, boolean deploy) {
        this(project, manifestVirtualFile, deploy, null);
    }

    /**
     * Creates a build task that runs {@code onComplete} after a successful build.
     *
     * @param project             the IntelliJ project, may be {@code null}
     * @param manifestVirtualFile the package manifest JSON file
     * @param deploy              {@code true} to deploy the resulting VPK after building
     * @param onComplete          optional callback invoked after a successful build
     */
    public BuildVpkTask(@Nullable Project project, @NotNull VirtualFile manifestVirtualFile, boolean deploy, Runnable onComplete) {
        super(project, "Building VPK");
        this.manifestVirtualFile = manifestVirtualFile;
        this.deploy = deploy;
        this.onComplete = onComplete;
    }

    /**
     * Executes the VPK build process.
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
     * Builds a VPK from a manifest file and optionally triggers its deployment. The package author is
     * the username saved in the settings, or the connected Vault user when none is saved; the source
     * Vault ID comes from the active connection, or a placeholder ID when building offline. Every reason
     * the package was not built is added to the build errors, so {@link #onSuccess()} never reports a
     * package that does not exist.
     */
    private void createVpk() {
        try {
            File manifestFile = new File(manifestVirtualFile.getPath());

            String username = AppSettings.getInstance().getState().username;
            Integer vaultId = DEFAULT_VAULT_ID;
            if (toolboxProject.isConnected() && toolboxProject.getVaultId() != null) {
                vaultId = toolboxProject.getVaultId();
            }
            if (username == null || username.isBlank()) {
                if (toolboxProject.prepareRequestFromBackground()) {
                    User vaultUser = toolboxProject.getVaultUser();
                    username = vaultUser != null ? vaultUser.getUserName() : null;
                    vaultId = toolboxProject.getVaultId();
                }
            }

            if (username == null || username.isBlank() || vaultId == null) {
                buildErrors.add("Connect to a Vault to build the package.");
                return;
            }

            File packagesDirectory = manifestFile.getParentFile();
            File projectDirectory = packagesDirectory.getParentFile();

            VaultPackage vaultPackage = new VaultPackage(toolboxProject.getVaultClient());
            File relativeRoot = new File(toolboxProject.getProject().getBasePath());
            VpkBuildManifest buildManifest = VpkBuildManifest.load(manifestFile);
            if (buildManifest == null) {
                buildErrors.add("Could not read the package file " + manifestFile.getName()
                        + ". Check that it is valid JSON.");
                return;
            }
            File finalVpkFile;
            if (buildManifest.resolvedFormat() == VpkBuildManifest.Format.UNORDERED) {
                VaultPackage.UnorderedBuildResult result = vaultPackage.buildUnordered(
                        buildManifest, projectDirectory, relativeRoot, username, vaultId);
                buildWarnings.addAll(result.getWarnings());
                if (result.hasErrors()) {
                    buildErrors.addAll(result.getErrors());
                    return;
                }
                finalVpkFile = result.getVpkFile();
            } else {
                for (String missing : VaultPackage.findMissingComponentFiles(buildManifest, relativeRoot)) {
                    buildWarnings.add("Missing file, not included in the package: " + missing);
                }
                for (String problem : VaultPackage.findDataManifestProblems(buildManifest, relativeRoot)) {
                    buildWarnings.add("Vault will reject this data step: " + problem);
                }
                finalVpkFile = vaultPackage.buildFromManifest(
                        manifestFile,
                        projectDirectory,
                        relativeRoot,
                        username,
                        vaultId);
            }

            if (finalVpkFile == null || !finalVpkFile.exists()) {
                buildErrors.add("The VPK file was not created. See idea.log for details.");
                return;
            }

            if (deploy) {
                VirtualFile vpkVirtualFile = VfsUtil.findFileByIoFile(finalVpkFile, true);
                DeployVpkTask deployTask = new DeployVpkTask(toolboxProject.getProject(), vpkVirtualFile);
                deployTask.queue();
            }

            VirtualFile projectVirtualDirectory = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(projectDirectory);
            if (projectVirtualDirectory != null) {
                projectVirtualDirectory.refresh(false, true);
            }
        }
        catch (Exception buildFailure) {
            logger.error(buildFailure.getMessage(), buildFailure);
            buildErrors.add("The build failed: " + (buildFailure.getMessage() != null ? buildFailure.getMessage() : buildFailure.getClass().getSimpleName())
                    + ". See idea.log for details.");
        }
    }

    /**
     * Appends a "Warnings:" section listing every collected build warning to the message.
     * Does nothing when there are no warnings.
     *
     * @param message the message to append the warnings to
     */
    private void appendWarnings(Message message) {
        if (buildWarnings.isEmpty()) {
            return;
        }
        message.newLine();
        message.append("Warnings:", true);
        for (String warning : buildWarnings) {
            message.append(" • " + warning, true);
        }
    }

    /**
     * Displays success message and refreshes project view on successful build.
     */
    @Override
    public void onSuccess() {
        super.onSuccess();
        try {
            if (toolboxProject != null) {
                Message message = toolboxProject.newMessage();
                if (!buildErrors.isEmpty()) {
                    message.setTitle("VPK Not Built");
                    message.append("The package was not built. Fix these problems and build again:", true);
                    for (String error : buildErrors) {
                        message.append(" • " + error, true);
                    }
                    appendWarnings(message);
                    message.showError();
                    return;
                }
                message.setTitle("VPK");
                message.append("VPK Created", true);
                if (!buildWarnings.isEmpty()) {
                    appendWarnings(message);
                    message.showWarning();
                } else {
                    message.showInformation();
                }

                if (onComplete != null) {
                    onComplete.run();
                }
                selectInProjectView(manifestVirtualFile.getParent());
            }
        }
        catch (Exception completionFailure) {
            logger.error(completionFailure.getMessage(), completionFailure);
        }
    }
}
