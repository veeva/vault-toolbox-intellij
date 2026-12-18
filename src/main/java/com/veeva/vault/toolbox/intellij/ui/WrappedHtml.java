package com.veeva.vault.toolbox.intellij.ui;

import com.intellij.util.ui.JBUI;

/**
 * Builds label text that wraps at a fixed width. A plain {@code <html>} label reports the size of its text on a
 * single line, so dialogs and form layouts that give it less room cut off the wrapped lines. Fixing the body width
 * makes the label report the height of every wrapped line instead.
 */
final class WrappedHtml {

    /**
     * Prevents instantiation of this utility class.
     */
    private WrappedHtml() {
    }

    /**
     * Wraps HTML body content so it breaks into lines at the given width.
     *
     * @param bodyHtml the content, without {@code <html>} or {@code <body>} tags
     * @param width    the line width in unscaled pixels; scaled for the current display
     * @return the label text
     */
    static String of(String bodyHtml, int width) {
        return "<html><body style='width:" + JBUI.scale(width) + "px'>" + bodyHtml + "</body></html>";
    }
}
