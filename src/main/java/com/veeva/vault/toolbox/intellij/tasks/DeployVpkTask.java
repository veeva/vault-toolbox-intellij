package com.veeva.vault.toolbox.intellij.tasks;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.vfs.VirtualFile;
import com.veeva.vault.toolbox.core.config.VaultPackage;
import com.veeva.vault.toolbox.core.results.DeploymentResult;
import com.veeva.vault.toolbox.core.results.ProgressResult;
import com.veeva.vault.toolbox.core.api.VaultApiVersion;
import com.veeva.vault.toolbox.core.vpk.UnorderedDeployGuard;
import com.veeva.vault.toolbox.intellij.metadata.MetadataService;
import com.veeva.vault.toolbox.intellij.ui.Message;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Deploys a Vault package (VPK) to the connected vault and surfaces the resulting
 * info, warning, and error messages in a UI dialog.
 */
public class DeployVpkTask extends ToolboxModalTask {
    private static final Logger logger = LoggerFactory.getLogger(DeployVpkTask.class);
    private static final String SKIPPED_CHECK_NOTE = "Couldn't confirm Vault version; skipping 26R3 check.";

    private final VirtualFile vpkVirtualFile;
    private DeploymentResult deploymentResult;

    /**
     * Creates a modal task that deploys the given VPK file.
     *
     * @param project        the IntelliJ project, may be {@code null}
     * @param vpkVirtualFile the VPK file to deploy
     */
    public DeployVpkTask(@Nullable Project project, @NotNull VirtualFile vpkVirtualFile) {
        super(project, "Deploying VPK", true);
        this.vpkVirtualFile = vpkVirtualFile;
    }

    /**
     * Deploys the VPK in a background thread and tracks progress. Asks the user to log in first if
     * there is no session, so the Production check always runs against a connected Vault. Any
     * failure is recorded in the deployment result, so the user always sees an outcome.
     *
     * @param indicator the progress indicator for the background task
     */
    @Override
    public void run(@NotNull ProgressIndicator indicator) {
        try {
            if (!toolboxProject.prepareRequestFromBackground()) {
                deploymentResult = new DeploymentResult();
                deploymentResult.addErrorMessage("Connect to a Vault to deploy the package.");
                return;
            }
            if (toolboxProject.isProductionVault()) {
                Message message = toolboxProject.newMessage();
                message.append("This tool cannot be run in a Production domain.");
                message.showError();
                return;
            }
            Consumer<ProgressResult> progressUpdater = progressMessage -> {
                if (indicator.isCanceled()) {
                    throw new RuntimeException("Deployment tracking cancelled by user.");
                }
                indicator.setText(progressMessage.getLabel());
            };

            File vpkFile = new File(vpkVirtualFile.getPath());
            String guardNote = null;
            if (UnorderedDeployGuard.isUnorderedPackage(vpkFile)) {
                indicator.setText("Checking Vault version for unordered package support");
                Optional<Boolean> belowUnorderedSupport = Optional.empty();
                String highestApiVersion = null;
                try {
                    List<VaultApiVersion> supportedVersions = toolboxProject.getSupportedApiVersions();
                    belowUnorderedSupport = UnorderedDeployGuard.isBelowUnorderedSupport(supportedVersions);
                    highestApiVersion = supportedVersions.isEmpty() ? null : supportedVersions.get(0).toString();
                } catch (Exception lookupFailure) {
                    logger.warn("Vault version lookup failed; skipping 26R3 check", lookupFailure);
                }

                if (belowUnorderedSupport.isEmpty()) {
                    guardNote = SKIPPED_CHECK_NOTE;
                    indicator.setText(SKIPPED_CHECK_NOTE);
                } else if (belowUnorderedSupport.get() && !confirmDeployToOlderVault(highestApiVersion)) {
                    return;
                }
            }

            VaultPackage vaultPackage = new VaultPackage(toolboxProject.getVaultClient());
            deploymentResult = vaultPackage.deployPackage(vpkFile, progressUpdater);
            if (guardNote != null && deploymentResult != null) {
                deploymentResult.addInfoMessage(guardNote);
            }
        }
        catch (Exception deployFailure) {
            logger.error(deployFailure.getMessage(), deployFailure);
            deploymentResult = new DeploymentResult();
            deploymentResult.addErrorMessage("The deployment failed: "
                    + (deployFailure.getMessage() != null ? deployFailure.getMessage() : deployFailure.getClass().getSimpleName())
                    + ". See idea.log for details.");
        }
    }

    /**
     * Asks whether to deploy an unordered package to a Vault whose API versions stop below v26.3.
     *
     * @param highestVersion the Vault's highest API version, for the message
     * @return {@code true} to deploy anyway
     */
    private boolean confirmDeployToOlderVault(String highestVersion) {
        String prompt = "This VPK uses the unordered package format, which Vault imports from 26R3 (API v26.3).\n"
                + "The connected Vault's highest API version is " + highestVersion + ", so the import may be rejected.\n\n"
                + "To deploy to this Vault, set the package's Package Format to Ordered and rebuild it.";
        AtomicBoolean deployConfirmed = new AtomicBoolean(false);
        ApplicationManager.getApplication().invokeAndWait(() -> deployConfirmed.set(
                Messages.showOkCancelDialog(toolboxProject.getProject(), prompt,
                        "Vault Not on 26R3", "Deploy Anyway", "Cancel",
                        Messages.getWarningIcon()) == Messages.OK),
                ModalityState.any());
        return deployConfirmed.get();
    }

    /**
     * Reloads the cached Vault metadata, so the deployed components show up in the Query Builder,
     * Schema Explorer, and completion, then aggregates and displays the deployment result (info,
     * warnings, errors) in a UI dialog. The reload also runs after a failed deployment, because
     * Vault keeps the package steps that were deployed before the failure.
     */
    @Override
    public void onSuccess() {
        super.onSuccess();
        try {
            if (toolboxProject == null || deploymentResult == null) {
                return;
            }
            MetadataService.getInstance(toolboxProject.getProject()).onVaultConfigurationChanged();
            Message message = toolboxProject.newMessage();
            for (String error : deploymentResult.getErrorMessages()) {
                message.append(error, true);
            }
            for (String warning : deploymentResult.getWarnMessages()) {
                message.append(warning, true);
            }
            for (String info : deploymentResult.getInfoMessages()) {
                message.append(info, true);
            }

            if (deploymentResult.isError() || !deploymentResult.getErrorMessages().isEmpty()) {
                message.setTitle("Deployment Error");
                message.showError();
            } else if (deploymentResult.isWarning() || !deploymentResult.getWarnMessages().isEmpty()) {
                message.setTitle("Deployment Warning");
                message.showWarning();
            } else {
                message.setTitle("Deployment Complete");
                message.showInformation();
            }
        }
        catch (Exception completionFailure) {
            logger.error(completionFailure.getMessage(), completionFailure);
        }
    }
}
