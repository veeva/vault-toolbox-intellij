package com.veeva.vault.toolbox.intellij.tasks;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiFile;
import com.veeva.vault.toolbox.intellij.services.Deploy;
import com.veeva.vault.toolbox.intellij.ui.Message;
import com.veeva.vault.vapil.api.model.response.VaultResponse;
import com.veeva.vault.vapil.api.request.SDKRequest;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;

import static com.veeva.vault.toolbox.core.utils.Checksum.getMd5;

/**
 * Uploads a single SDK source file to the connected vault and, on success, records
 * its checksum so the project tracks it as deployed.
 */
public class DeploySdkTask extends ToolboxTask {
	private static final Logger logger = LoggerFactory.getLogger(DeploySdkTask.class);

	private final PsiFile psiFile;
	private VaultResponse vaultResponse;

	/**
	 * @param project the IntelliJ project, may be {@code null}
	 * @param psiFile the SDK source file to deploy
	 */
	public DeploySdkTask(@Nullable Project project, @NotNull PsiFile psiFile) {
		super(project, "Deploying SDK");
		this.psiFile = psiFile;
	}

	/**
	 * Uploads the SDK source file in a background thread and records its checksum on success.
	 *
	 * @param indicator the progress indicator for the background task
	 */
	@Override
	public void run(@NotNull ProgressIndicator indicator) {
		try {
			if (toolboxProject.isProductionVault()) {
				Message message = toolboxProject.newMessage();
				message.append("This tool cannot be run in a Production domain.");
				message.showError();
				return;
			}
			String[] fileInfo = {null, null, null};
			ApplicationManager.getApplication().runReadAction(() -> {
				fileInfo[0] = psiFile.getText();
				fileInfo[1] = psiFile.getName();
				fileInfo[2] = psiFile.getVirtualFile().getPath();
			});
			String fileContent = fileInfo[0];
			vaultResponse = toolboxProject.getVaultClient().newRequest(SDKRequest.class)
					.setBinaryFile(fileInfo[1], fileContent.getBytes(StandardCharsets.UTF_8))
					.addOrReplaceSingleSourceCodeFile();
			if (vaultResponse != null && vaultResponse.isFailure()) {
				if (toolboxProject.handleSessionExpiration(vaultResponse)) {
					vaultResponse = null;
					return;
				}
			}
			if (vaultResponse != null && !vaultResponse.isFailure()) {
				String md5 = getMd5(fileContent);
				toolboxProject.includeFile(fileInfo[2], md5);
			}
			if (vaultResponse != null) {
				logger.debug("deployment results = " + vaultResponse.getResponseStatus());
			}
		}
		catch (Exception exception) {
			logger.error(exception.getMessage(), exception);
		}
	}

	/**
	 * Displays the deployment results in a UI message on the EDT.
	 */
	@Override
	public void onSuccess() {
		super.onSuccess();
		try {
			if (toolboxProject != null && vaultResponse != null) {
				ApplicationManager.getApplication().executeOnPooledThread(() ->
						ApplicationManager.getApplication().runReadAction(() -> {
							Message message = toolboxProject.newMessage();
							message.setTitle("Deploy: " + psiFile.getName());
							Deploy.showResults(vaultResponse, message);
						}));
			}
		}
		catch (Exception exception) {
			logger.error(exception.getMessage(), exception);
		}
	}
}
