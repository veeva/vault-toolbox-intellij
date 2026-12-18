package com.veeva.vault.toolbox.intellij.ui;

/**
 * Turns an exception into text that can be shown to the user. An exception's own message can be missing or be
 * just a class name, which means nothing to the user, so those get a readable fallback instead.
 */
public final class FailureText {

    /**
     * Prevents instantiation; all methods are static.
     */
    private FailureText() {
    }

    /**
     * Describes a failure for a message shown to the user.
     *
     * @param failure the failure, or null
     * @return the failure's message, or a readable fallback that points to the IDE log when it has none
     */
    public static String of(Throwable failure) {
        String message = failure != null ? failure.getMessage() : null;
        if (message == null || message.isBlank() || message.equals(failure.getClass().getName())) {
            return "An unexpected error occurred. See the IDE log for details.";
        }
        return message;
    }
}
