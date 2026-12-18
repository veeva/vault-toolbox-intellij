package com.veeva.vault.toolbox.intellij.ui;

import com.intellij.ide.BrowserUtil;
import com.intellij.ui.ContextHelpLabel;
import com.intellij.ui.components.JBLabel;

import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import java.awt.FlowLayout;

/**
 * Builds the field label for package format dropdowns (Design Package dialog and Toolbox Settings):
 * the label text followed by a "?" help icon that briefly explains both formats on hover and links
 * to the Vault Developer Portal for full details.
 */
public final class PackageFormatHelp {

    /**
     * Vault Developer Portal 26R3 release note section that introduces unordered packages.
     */
    public static final String DOCUMENTATION_URL = "https://general.veevavault.dev/rn/26r3#OOU0000000QF040";

    /**
     * Prevents instantiation; this class only has static helpers.
     */
    private PackageFormatHelp() {
    }

    /**
     * Builds the short help text that compares the unordered and ordered formats.
     *
     * @param extraLine an optional HTML line added at the end, or {@code null}
     * @return HTML shown in the help icon's popup
     */
    public static String helpHtml(String extraLine) {
        return "<html>"
                + "<b>Unordered</b> (Vault 26R3+): Vault sets the deployment order at import.<br>"
                + "<b>Ordered</b>: steps deploy in the order shown."
                + (extraLine != null ? "<br>" + extraLine : "")
                + "</html>";
    }

    /**
     * Creates the "?" help icon with a "Learn more" link to the Vault Developer Portal.
     *
     * @param extraLine an optional HTML line added at the end of the help, or {@code null}
     * @return a help icon that shows {@link #helpHtml(String)} on hover
     */
    public static JLabel createHelpIcon(String extraLine) {
        return ContextHelpLabel.createWithLink(null, helpHtml(extraLine), "Learn more",
                () -> BrowserUtil.browse(DOCUMENTATION_URL));
    }

    /**
     * Creates a field label made of the given text followed by the help icon.
     *
     * @param labelText the field label, for example "Package Format:"
     * @param extraLine an optional HTML line added at the end of the help, or {@code null}
     * @return a panel holding the label text and the help icon
     */
    public static JComponent createLabelWithHelp(String labelText, String extraLine) {
        JPanel labelPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        labelPanel.setOpaque(false);
        labelPanel.add(new JBLabel(labelText));
        labelPanel.add(createHelpIcon(extraLine));
        return labelPanel;
    }
}
