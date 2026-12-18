package com.veeva.vault.toolbox.intellij.tasks;

import com.veeva.vault.toolbox.intellij.ui.FailureText;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VfsUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.veeva.vault.toolbox.core.logs.sdk.SdkProfilerLog;
import com.veeva.vault.toolbox.core.utils.FileIO;
import com.veeva.vault.vapil.api.model.common.SdkProfilingSession;
import com.veeva.vault.vapil.api.model.response.VaultResponse;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.veeva.vault.toolbox.intellij.ui.Message;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Downloads SDK profiler logs for one or more profiling sessions, writing each session
 * into its own subdirectory of {@code profiler/{vaultId}/}. A session that fails doesn't stop the others;
 * the failures are shown to the user together, and success is reported only when every session downloaded.
 */
public class DownloadProfilerLogTask extends ToolboxTask {
    private static final Logger logger = LoggerFactory.getLogger(DownloadProfilerLogTask.class);

    private final List<SdkProfilingSession> sessions;
    private final Runnable onComplete;
    private boolean isSuccess = false;
    private File profilerLogDirectory;

    /**
     * @param project  the IntelliJ project, may be {@code null}
     * @param sessions the profiling sessions to download
     */
    public DownloadProfilerLogTask(@Nullable Project project, List<SdkProfilingSession> sessions) {
        this(project, sessions, null);
    }

    /**
     * @param project    the IntelliJ project, may be {@code null}
     * @param sessions   the profiling sessions to download
     * @param onComplete optional callback invoked after a successful download
     */
    public DownloadProfilerLogTask(@Nullable Project project, List<SdkProfilingSession> sessions, Runnable onComplete) {
        super(project, "Downloading SDK Profiler Logs", true);
        this.sessions = sessions;
        this.onComplete = onComplete;
    }

    /**
     * Downloads SDK profiler logs for the requested sessions, refreshes the logs directory, and shows any
     * failures to the user.
     *
     * @param indicator the progress indicator for the background task
     */
    @Override
    public void run(@NotNull ProgressIndicator indicator) {
        try {
            VaultResponse authCheck = toolboxProject.verifyConnection();

            if (toolboxProject.handleSessionExpiration(authCheck)) {
                return;
            }

            File logsDirectory = toolboxProject.getLogsDirectory();
            if (logsDirectory == null) {
                logger.error("Could not resolve the logs directory for profiler log download");
                showError("The project has no logs directory to save the profiler logs to.");
                return;
            }
            File baseProfilerLogDirectory = new File(logsDirectory, "/profiler/" + toolboxProject.getVaultId());
            SdkProfilerLog sdkProfilerLog = new SdkProfilerLog();
            List<String> failures = new ArrayList<>();

            for (SdkProfilingSession session : sessions) {
                indicator.checkCanceled();
                String sessionFolderName = session.getName() + "." + session.getId();
                File sessionDirectory = new File(baseProfilerLogDirectory, sessionFolderName);
                FileIO.makeDirectories(sessionDirectory);
                try {
                    sdkProfilerLog.download(toolboxProject.getVaultClient(), session, sessionDirectory);
                    profilerLogDirectory = sessionDirectory;
                } catch (IOException sessionFailure) {
                    logger.warn(sessionFailure.getMessage(), sessionFailure);
                    failures.add(sessionFailure.getMessage());
                }
            }

            VirtualFile virtualLogsDirectory = LocalFileSystem.getInstance()
                    .refreshAndFindFileByIoFile(logsDirectory);
            if (virtualLogsDirectory != null) {
                virtualLogsDirectory.refresh(false, true);
            }
            if (failures.isEmpty()) {
                isSuccess = true;
            } else {
                showError(String.join("\n", failures));
            }
        } catch (ProcessCanceledException cancellation) {
            throw cancellation;
        } catch (Exception downloadFailure) {
            if (toolboxProject.handleSessionExpiration(downloadFailure)) {
                return;
            }
            logger.error(downloadFailure.getMessage(), downloadFailure);
            showError("The profiler log download failed: " + FailureText.of(downloadFailure));
        }
    }

    /**
     * Shows a download error to the user on the UI thread.
     *
     * @param message the error message to display
     */
    private void showError(String message) {
        ApplicationManager.getApplication().invokeLater(() -> {
            Message errorNotification = toolboxProject.newMessage();
            errorNotification.setTitle("SDK Profiler Logs");
            errorNotification.append(message);
            errorNotification.showError();
        });
    }

    /**
     * Executes the completion callback and reveals the profiler log directory, but only when the
     * download finished without error, so a failed download never reports success.
     */
    @Override
    public void onSuccess() {
        super.onSuccess();
        if (!isSuccess) {
            return;
        }
        if (onComplete != null) {
            onComplete.run();
        }
        if (profilerLogDirectory != null) {
            VirtualFile virtualProfilerLogDirectory = VfsUtil.findFileByIoFile(profilerLogDirectory, true);
            selectInProjectView(virtualProfilerLogDirectory);
        }
    }
}
