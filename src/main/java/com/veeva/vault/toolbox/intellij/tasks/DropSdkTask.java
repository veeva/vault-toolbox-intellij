package com.veeva.vault.toolbox.intellij.tasks;

import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiJavaFile;
import com.veeva.vault.toolbox.intellij.services.Deploy;
import com.veeva.vault.toolbox.intellij.ui.Message;
import com.veeva.vault.vapil.api.model.response.VaultResponse;
import com.veeva.vault.vapil.api.request.SDKRequest;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;

/**
 * Removes a single SDK source file from the connected vault. The corresponding
 * checksum is removed from the project's tracked files on success.
 */
public class DropSdkTask extends ToolboxTask {
	private static final Logger logger = LoggerFactory.getLogger(DropSdkTask.class);

	private final PsiFile psiFile;
	private VaultResponse vaultResponse;

	/**
	 * @param project the IntelliJ project, may be {@code null}
	 * @param psiFile the SDK source file to drop
	 */
	public DropSdkTask(@Nullable Project project, @NotNull PsiFile psiFile) {
		super(project, "Dropping SDK");
		this.psiFile = psiFile;
	}

	/**
	 * Reads the class name, file name, content and path of the SDK source file in a non-blocking read
	 * action that restarts if a write action starts, then removes the file from Vault outside it, so the
	 * network call does not hold the read lock. Updates the project's tracked files on success.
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
			DropTarget dropTarget = ReadAction.nonBlocking(this::readDropTarget).executeSynchronously();
			if (dropTarget == null) {
				return;
			}
			vaultResponse = toolboxProject.getVaultClient().newRequest(SDKRequest.class)
					.setBinaryFile(dropTarget.fileName(), dropTarget.content())
					.deleteSingleSourceCodeFile(dropTarget.className());
			if (vaultResponse != null && vaultResponse.isFailure()) {
				if (toolboxProject.handleSessionExpiration(vaultResponse)) {
					vaultResponse = null;
					return;
				}
			}
			if (vaultResponse != null && !vaultResponse.isFailure()) {
				toolboxProject.removeFile(dropTarget.path());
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
	 * Reads what the drop request needs from the PSI file. Must run inside a read action.
	 *
	 * @return the drop target, or {@code null} if the file is not a Java source file
	 */
	@Nullable
	private DropTarget readDropTarget() {
		if (!(psiFile instanceof PsiJavaFile psiJavaFile)) {
			return null;
		}
		String className = psiJavaFile.getPackageName() + "." + psiJavaFile.getName().replace(".java", "");
		return new DropTarget(className, psiFile.getName(),
				psiFile.getText().getBytes(StandardCharsets.UTF_8), psiFile.getVirtualFile().getPath());
	}

	/**
	 * The parts of the SDK source file that the drop request needs, captured inside a read action.
	 *
	 * @param className the fully qualified class name of the source file in Vault
	 * @param fileName  the name of the source file
	 * @param content   the source file content, encoded as UTF-8
	 * @param path      the local path of the source file, used to stop tracking it
	 */
	private record DropTarget(String className, String fileName, byte[] content, String path) {
	}

	/**
	 * Displays the results of the drop operation in a UI message on the EDT.
	 */
	@Override
	public void onSuccess() {
		super.onSuccess();
		try {
			if (toolboxProject != null && vaultResponse != null) {
				Message message = toolboxProject.newMessage();
				message.setTitle("Drop: " + psiFile.getName());
				Deploy.showResults(vaultResponse, message);
			}
		}
		catch (Exception exception) {
			logger.error(exception.getMessage(), exception);
		}
	}
}
