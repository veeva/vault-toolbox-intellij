package com.veeva.vault.toolbox.intellij.ui;

import com.intellij.notification.NotificationGroupManager;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.Nullable;

/**
 * Shows short, non-blocking IDE notifications in the "Vault Toolbox" notification group. Used to confirm that
 * an action finished, so the user isn't stopped by a dialog they have to dismiss. Errors that need attention
 * and confirmations still use dialogs.
 */
public final class ToolboxNotifications {
    private static final String NOTIFICATION_GROUP_ID = "Vault Toolbox";

    /**
     * Prevents instantiation; all methods are static.
     */
    private ToolboxNotifications() {
    }

    /**
     * Shows an information notification that fades away on its own. Safe to call from any thread.
     *
     * @param project the project whose window shows the notification, or null for the active window
     * @param title   the notification title, naming the feature, such as "SDK Profiler"
     * @param content the message, such as "2 sessions ended"
     */
    public static void info(@Nullable Project project, String title, String content) {
        NotificationGroupManager.getInstance()
                .getNotificationGroup(NOTIFICATION_GROUP_ID)
                .createNotification(title, content, NotificationType.INFORMATION)
                .notify(project);
    }
}
