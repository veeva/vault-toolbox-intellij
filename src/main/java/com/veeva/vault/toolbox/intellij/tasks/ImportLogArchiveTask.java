package com.veeva.vault.toolbox.intellij.tasks;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VfsUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.veeva.vault.toolbox.core.logs.LogArchiveImporter;
import com.veeva.vault.toolbox.intellij.ui.DeveloperLogsDialog;
import com.veeva.vault.toolbox.intellij.ui.Message;
import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;

/**
 * Background task to import a zip archive of developer logs into the workspace.
 */
public class ImportLogArchiveTask extends ToolboxTask {
    private static final Logger logger = LoggerFactory.getLogger(ImportLogArchiveTask.class);

    private final File archiveFile;
    private final String vaultId;
    private final DeveloperLogsDialog.LogType logType;
    private final Runnable onComplete;
    private boolean isSuccess = false;
    private File targetDirectory;

    /**
     * Creates a cancellable task that imports a developer log archive into the workspace.
     *
     * @param project     the IntelliJ project
     * @param archiveFile the zip archive of developer logs to import
     * @param vaultId     the ID of the Vault the logs belong to
     * @param logType     the kind of developer log in the archive, which picks the target folder
     * @param onComplete  callback run after a successful import, may be {@code null}
     */
    public ImportLogArchiveTask(Project project, File archiveFile, String vaultId, DeveloperLogsDialog.LogType logType, Runnable onComplete) {
        super(project, "Importing Log Archive", true);
        this.archiveFile = archiveFile;
        this.vaultId = vaultId;
        this.logType = logType;
        this.onComplete = onComplete;
    }

    /**
     * Extracts the archive into the logs folder for the log type and Vault, then refreshes that
     * folder in the virtual file system when the import succeeds.
     *
     * @param indicator the progress indicator for the background task
     */
    @Override
    public void run(@NotNull ProgressIndicator indicator) {
        try {
            indicator.setIndeterminate(true);
            indicator.setText("Extracting and organizing logs");

            String basePath = "";
            switch (logType) {
                case API_USAGE:
                    basePath = "/api/";
                    break;
                case SDK_DEBUG:
                    basePath = "/debug/";
                    break;
                case SDK_PROFILER:
                    basePath = "/profiler/";
                    break;
                case SDK_RUNTIME:
                    basePath = "/runtime/";
                    break;
            }

            targetDirectory = new File(toolboxProject.getLogsDirectory().getPath(), basePath + vaultId);

            LogArchiveImporter importer = new LogArchiveImporter();
            isSuccess = importer.importArchive(archiveFile, vaultId, logType.name(), targetDirectory);

            if (isSuccess) {
                ApplicationManager.getApplication().invokeLater(() -> {
                    VirtualFile virtualTargetDirectory = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(targetDirectory);
                    if (virtualTargetDirectory != null) {
                        virtualTargetDirectory.refresh(false, true);
                    }
                });
            }
        } catch (Exception importFailure) {
            logger.error("Failed to import log archive", importFailure);
        }
    }

    /**
     * Reports the result of the import to the user. On success, shows a confirmation, runs the
     * completion callback, and selects the imported folder in the Project view; otherwise shows
     * an error.
     */
    @Override
    public void onSuccess() {
        super.onSuccess();
        if (isSuccess) {
            try {
                if (toolboxProject != null) {
                    Message message = toolboxProject.newMessage();
                    message.setTitle("Import Logs");
                    message.append("Log archive imported successfully.");
                    message.showInformation();
                }
                if (onComplete != null) {
                    onComplete.run();
                }
                VirtualFile virtualTargetDirectory = VfsUtil.findFileByIoFile(targetDirectory, true);
                selectInProjectView(virtualTargetDirectory);
            } catch (Exception completionFailure) {
                logger.error(completionFailure.getMessage(), completionFailure);
            }
        } else {
            if (toolboxProject != null) {
                Message message = toolboxProject.newMessage();
                message.setTitle("Import Logs");
                message.append("Failed to import log archive. See logs for details.");
                message.showError();
            }
        }
    }
}
