package com.veeva.vault.toolbox.intellij.ui;

import com.intellij.icons.AllIcons;
import com.intellij.notification.Notification;
import com.intellij.notification.NotificationAction;
import com.intellij.notification.NotificationGroupManager;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.ui.popup.JBPopup;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.openapi.wm.StatusBar;
import com.intellij.ui.CollectionListModel;
import com.intellij.ui.ColoredListCellRenderer;
import com.intellij.ui.DocumentAdapter;
import com.intellij.ui.GroupHeaderSeparator;
import com.intellij.ui.JBColor;
import com.intellij.ui.ScrollingUtil;
import com.intellij.ui.SearchTextField;
import com.intellij.ui.SimpleTextAttributes;
import com.intellij.ui.awt.RelativePoint;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBList;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.render.RenderingUtil;
import com.intellij.util.ui.EmptyIcon;
import com.intellij.util.ui.JBUI;
import com.veeva.vault.toolbox.core.api.VaultApiVersion;
import com.veeva.vault.toolbox.core.api.VersionedVaultClient;
import com.veeva.vault.toolbox.intellij.project.ToolboxProject;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import java.awt.*;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Lets the user choose the Vault API version the connection sends requests to, like the API settings of the Vault
 * Toolbox Chrome extension. The popup, titled "API Version", has a search box with a text cursor and one list of the versions the
 * Vault supports, newest first, under a caption for each major version ({@code v26}, {@code v25}, and so on). The
 * newest version has a "latest" pill and VAPIL's version a "default" pill; picking the default is how the user
 * resets. The version in use has a check mark. Kept narrow so nothing is cut off in the tool window. The choice is
 * remembered for the Vault in the project. Opened from the API version at the right end of the tool window's bottom
 * row, the tool window's options menu, and the notification shown when a saved version is not available.
 */
public final class ApiVersionPicker {

    /** Color of an API version chosen in place of the default, in the tool window's bottom row. */
    static final JBColor CHOSEN_VERSION_COLOR = new JBColor(new Color(0x2A6FD6), new Color(0x6FA8F5));

    /** Text of the pill on the newest version. */
    static final String LATEST_TAG = "latest";

    /** Text of the pill on VAPIL's version. */
    static final String DEFAULT_TAG = "default";

    /** Color of the "latest" pill. */
    private static final JBColor LATEST_TAG_COLOR = new JBColor(new Color(0x3F8F4F), new Color(0x7FCF85));

    /** Color of the "default" pill. */
    private static final JBColor DEFAULT_TAG_COLOR = new JBColor(new Color(0x6C707E), new Color(0xB0B3B8));

    /** The notification group registered in {@code plugin.xml}. */
    private static final String NOTIFICATION_GROUP_ID = "Vault Toolbox";

    /** How many rows the list shows before it scrolls. */
    private static final int VISIBLE_ROWS = 12;

    /**
     * Prevents instantiation of this utility class.
     */
    private ApiVersionPicker() {
    }

    /**
     * Shows the picker below a component, or centered in the IDE window when there is none.
     *
     * @param toolboxProject the connected project
     * @param invoker        the component the popup opens under, or {@code null}
     */
    public static void show(ToolboxProject toolboxProject, @Nullable Component invoker) {
        show(toolboxProject, popup -> {
            if (invoker != null && invoker.isShowing()) {
                popup.showUnderneathOf(invoker);
            } else {
                popup.showCenteredInCurrentWindow(toolboxProject.getProject());
            }
        });
    }

    /**
     * Shows the picker above a component at the bottom of the tool window.
     *
     * @param toolboxProject the connected project
     * @param invoker        the component the popup opens above
     */
    static void showAbove(ToolboxProject toolboxProject, Component invoker) {
        show(toolboxProject, popup -> {
            if (!invoker.isShowing()) {
                popup.showCenteredInCurrentWindow(toolboxProject.getProject());
                return;
            }
            int popupHeight = popup.getContent().getPreferredSize().height;
            popup.show(new RelativePoint(invoker, new Point(0, -popupHeight)));
        });
    }

    /**
     * Reads the Vault's API versions, under a progress dialog the first time, then creates the picker and hands it
     * to {@code placement} to show. Explains the failure when the versions cannot be read. Call on the event
     * dispatch thread.
     *
     * @param toolboxProject the connected project
     * @param placement      shows the created popup
     */
    private static void show(ToolboxProject toolboxProject, Consumer<JBPopup> placement) {
        if (toolboxProject == null || !toolboxProject.isConnected()) {
            return;
        }
        Project project = toolboxProject.getProject();
        AtomicReference<List<VaultApiVersion>> versions = new AtomicReference<>(List.of());
        boolean finished = ProgressManager.getInstance().runProcessWithProgressSynchronously(
                () -> versions.set(toolboxProject.getSupportedApiVersions()),
                "Loading Vault API versions", true, project);
        if (!finished || !toolboxProject.isConnected()) {
            return;
        }
        if (versions.get().isEmpty()) {
            String reason = toolboxProject.getSupportedApiVersionsFailure();
            Messages.showErrorDialog(project,
                    "Could not load the API versions of " + toolboxProject.getVaultDNS() + "."
                            + (reason != null ? "\n\n" + reason : ""),
                    "Vault API Version");
            return;
        }
        placement.accept(createPopup(toolboxProject, versions.get()));
    }

    /**
     * Lists the pills shown on a version.
     *
     * @param version the version
     * @param latest  the newest version the Vault supports
     * @return {@link #LATEST_TAG} for the newest version and {@link #DEFAULT_TAG} for VAPIL's version, in that
     *         order; empty for other versions
     */
    static List<String> tags(VaultApiVersion version, VaultApiVersion latest) {
        List<String> tags = new ArrayList<>(2);
        if (version.equals(latest)) {
            tags.add(LATEST_TAG);
        }
        if (version.equals(VersionedVaultClient.DEFAULT_VERSION)) {
            tags.add(DEFAULT_TAG);
        }
        return tags;
    }

    /**
     * Names the section a version is listed under: its major version, such as {@code v26}.
     *
     * @param version the version
     * @return the caption
     */
    static String sectionOf(VaultApiVersion version) {
        return "v" + version.major();
    }

    /**
     * Creates the popup: title, search box, and the grouped list with the version in use selected.
     *
     * @param toolboxProject the connected project
     * @param versions       the versions the Vault supports, newest first
     * @return the popup
     */
    private static JBPopup createPopup(ToolboxProject toolboxProject, List<VaultApiVersion> versions) {
        return new VersionChooser(toolboxProject, versions).popup;
    }

    /**
     * Tells whether a version matches what the user typed in the search box. Every word typed must appear in the
     * version or its pills, ignoring case, so {@code 26.3}, {@code v26} and {@code latest} all find versions.
     *
     * @param version the version
     * @param latest  the newest version the Vault supports
     * @param query   the search text, which may be blank
     * @return {@code true} when the version should be listed
     */
    static boolean matches(VaultApiVersion version, VaultApiVersion latest, String query) {
        String searchable = (version + " " + String.join(" ", tags(version, latest))).toLowerCase(Locale.ROOT);
        for (String word : query.trim().toLowerCase(Locale.ROOT).split("\\s+")) {
            if (!word.isEmpty() && !searchable.contains(word)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Switches the connection to the chosen version and confirms it in the status bar.
     *
     * @param toolboxProject the connected project
     * @param chosen         the version the user picked
     */
    private static void choose(ToolboxProject toolboxProject, VaultApiVersion chosen) {
        if (chosen.equals(toolboxProject.getApiVersion()) && toolboxProject.getUnsupportedSavedApiVersion() == null) {
            return;
        }
        if (toolboxProject.changeApiVersion(chosen)) {
            StatusBar.Info.set("Vault API requests now use " + chosen
                    + (chosen.equals(VersionedVaultClient.DEFAULT_VERSION) ? " (default)" : ""), toolboxProject.getProject());
        }
    }

    /**
     * Tells the user that the API version saved for a Vault is not available on it, so the default is used, and
     * offers to choose another version.
     *
     * @param project           the project
     * @param vaultDns          the Vault
     * @param unsupported       the saved version the Vault does not support
     * @param supportedVersions the versions the Vault supports, newest first, or {@code null} when unknown
     */
    public static void notifyUnsupportedSavedVersion(Project project, String vaultDns, VaultApiVersion unsupported,
                                                     @Nullable List<VaultApiVersion> supportedVersions) {
        String newest = supportedVersions != null && !supportedVersions.isEmpty()
                ? " Its newest version is " + supportedVersions.get(0) + "." : "";
        String content = "<b>" + StringUtil.escapeXmlEntities(vaultDns) + "</b> does not support API " + unsupported
                + ", the version chosen for it in this project." + newest
                + " Requests use " + VersionedVaultClient.DEFAULT_VERSION + ", the default.";
        ApplicationManager.getApplication().invokeLater(() -> {
            if (project.isDisposed()) {
                return;
            }
            Notification notification = NotificationGroupManager.getInstance()
                    .getNotificationGroup(NOTIFICATION_GROUP_ID)
                    .createNotification("Vault API version not available", content, NotificationType.WARNING);
            notification.addAction(NotificationAction.createSimpleExpiring("Choose Version",
                    () -> show(ToolboxProject.getInstance(project), (Component) null)));
            notification.notify(project);
        }, ModalityState.nonModal());
    }

    /**
     * The popup's content: a search box that has keyboard focus and a text cursor from the moment the popup opens,
     * above the list of versions it filters. Up, Down, Page Up and Page Down in the search box move the selection in
     * the list, Enter picks the selected version, and Escape closes the popup. A click picks the version under the
     * mouse, and hovering selects it.
     */
    private static final class VersionChooser {

        /** The connected project. */
        private final ToolboxProject toolboxProject;
        /** The versions the Vault supports, newest first. */
        private final List<VaultApiVersion> versions;
        /** The version the connection uses. */
        private final VaultApiVersion current;
        /** The newest version the Vault supports. */
        private final VaultApiVersion latest;
        /** The search box at the top of the popup. */
        private final SearchTextField searchField = new SearchTextField(false);
        /** The versions that match the search, in list order. */
        private final CollectionListModel<VaultApiVersion> shownVersions = new CollectionListModel<>();
        /** The list of matching versions. */
        private final JBList<VaultApiVersion> list = new JBList<>(shownVersions);
        /** The popup holding the search box and the list. */
        private final JBPopup popup;

        /**
         * Builds the search box, the list and the popup.
         *
         * @param toolboxProject the connected project
         * @param versions       the versions the Vault supports, newest first
         */
        VersionChooser(ToolboxProject toolboxProject, List<VaultApiVersion> versions) {
            this.toolboxProject = toolboxProject;
            this.versions = versions;
            this.current = toolboxProject.getApiVersion();
            this.latest = versions.get(0);

            list.setCellRenderer(new VersionRenderer(current, latest));
            list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            list.setVisibleRowCount(VISIBLE_ROWS);
            list.setFocusable(false);
            list.getEmptyText().setText("No matching versions");
            list.addMouseListener(new ClickToChoose());
            list.addMouseMotionListener(new HoverToSelect());
            showMatches("");

            JBScrollPane scrollPane = new JBScrollPane(list);
            scrollPane.setBorder(JBUI.Borders.empty());

            searchField.setBorder(JBUI.Borders.compound(
                    JBUI.Borders.customLineBottom(JBUI.CurrentTheme.Popup.separatorColor()),
                    JBUI.Borders.empty(JBUI.CurrentTheme.Popup.searchFieldBorderInsets())));
            searchField.getTextEditor().setColumns(10);
            searchField.getTextEditor().getEmptyText().setText("Search versions");
            searchField.getTextEditor().addKeyListener(new ListNavigationKeys());
            searchField.addDocumentListener(new DocumentAdapter() {
                /**
                 * Filters the list each time the search text changes.
                 *
                 * @param event the change
                 */
                @Override
                protected void textChanged(@NotNull DocumentEvent event) {
                    showMatches(searchField.getText());
                }
            });

            JPanel content = new JPanel(new BorderLayout());
            content.add(searchField, BorderLayout.NORTH);
            content.add(scrollPane, BorderLayout.CENTER);

            popup = JBPopupFactory.getInstance()
                    .createComponentPopupBuilder(content, searchField.getTextEditor())
                    .setTitle("API Version")
                    .setRequestFocus(true)
                    .setFocusable(true)
                    .setMovable(false)
                    .setResizable(false)
                    .setCancelOnClickOutside(true)
                    .setCancelKeyEnabled(true)
                    .createPopup();
        }

        /**
         * Lists the versions that match the search text. With no search text the version in use is selected;
         * otherwise the first match is.
         *
         * @param query the search text
         */
        private void showMatches(String query) {
            List<VaultApiVersion> matching = versions.stream()
                    .filter(version -> matches(version, latest, query))
                    .toList();
            shownVersions.replaceAll(matching);
            if (matching.isEmpty()) {
                return;
            }
            VaultApiVersion toSelect = query.isBlank() && matching.contains(current) ? current : matching.get(0);
            ScrollingUtil.selectItem(list, toSelect);
        }

        /**
         * Closes the popup and switches to the selected version, if any.
         */
        private void chooseSelected() {
            VaultApiVersion selected = list.getSelectedValue();
            if (selected == null) {
                return;
            }
            popup.closeOk(null);
            choose(toolboxProject, selected);
        }

        /**
         * Finds the row under the mouse.
         *
         * @param event the mouse event
         * @return the row, or -1 when the mouse is not over a row
         */
        private int rowAt(MouseEvent event) {
            int index = list.locationToIndex(event.getPoint());
            Rectangle bounds = index >= 0 ? list.getCellBounds(index, index) : null;
            return bounds != null && bounds.contains(event.getPoint()) ? index : -1;
        }

        /**
         * Moves the list selection with the arrow and page keys, and picks the selected version with Enter, while
         * the search box keeps focus.
         */
        private final class ListNavigationKeys extends KeyAdapter {

            /**
             * Handles a key pressed in the search box.
             *
             * @param event the key event
             */
            @Override
            public void keyPressed(KeyEvent event) {
                switch (event.getKeyCode()) {
                    case KeyEvent.VK_UP -> ScrollingUtil.moveUp(list, event.getModifiersEx());
                    case KeyEvent.VK_DOWN -> ScrollingUtil.moveDown(list, event.getModifiersEx());
                    case KeyEvent.VK_PAGE_UP -> ScrollingUtil.movePageUp(list);
                    case KeyEvent.VK_PAGE_DOWN -> ScrollingUtil.movePageDown(list);
                    case KeyEvent.VK_ENTER -> chooseSelected();
                    default -> {
                        return;
                    }
                }
                event.consume();
            }
        }

        /**
         * Picks the version the user clicks.
         */
        private final class ClickToChoose extends MouseAdapter {

            /**
             * Picks the clicked version on a left click.
             *
             * @param event the mouse event
             */
            @Override
            public void mouseClicked(MouseEvent event) {
                int row = rowAt(event);
                if (row >= 0 && SwingUtilities.isLeftMouseButton(event)) {
                    list.setSelectedIndex(row);
                    chooseSelected();
                }
            }
        }

        /**
         * Selects the version under the mouse, as IntelliJ list popups do.
         */
        private final class HoverToSelect extends MouseAdapter {

            /**
             * Selects the row the mouse moved over.
             *
             * @param event the mouse event
             */
            @Override
            public void mouseMoved(MouseEvent event) {
                int row = rowAt(event);
                if (row >= 0 && row != list.getSelectedIndex()) {
                    list.setSelectedIndex(row);
                }
            }
        }
    }

    /**
     * Draws one row: a major-version caption above the first row of each section, then a check mark on the version
     * in use, the version, and its pills at the right end. The caption is decided from the row above in the list as
     * filtered, so sections stay labelled while the user searches.
     */
    private static final class VersionRenderer implements ListCellRenderer<VaultApiVersion> {

        /** The version the connection uses. */
        private final VaultApiVersion current;
        /** The newest version the Vault supports. */
        private final VaultApiVersion latest;
        /** Holds the caption above the row. */
        private final JPanel cell = new JPanel(new BorderLayout());
        /** Holds the version on the left and the pills on the right. */
        private final JPanel rowPanel = new JPanel(new BorderLayout());
        /** The section caption, shown above the first row of a section. */
        private final GroupHeaderSeparator caption = new GroupHeaderSeparator(JBUI.CurrentTheme.Popup.separatorLabelInsets());
        /** Shows the pills. */
        private final JBLabel pills = new JBLabel();
        /** Draws the check mark and the version. */
        private final ColoredListCellRenderer<VaultApiVersion> versionText = new ColoredListCellRenderer<>() {
            /**
             * Fills in the check mark and the version, bold when it is in use.
             *
             * @param list     the list
             * @param version  the version
             * @param index    the row
             * @param selected whether the row is selected
             * @param hasFocus whether the row has focus
             */
            @Override
            protected void customizeCellRenderer(@NotNull JList<? extends VaultApiVersion> list, VaultApiVersion version,
                                                 int index, boolean selected, boolean hasFocus) {
                boolean inUse = version.equals(current);
                setIcon(inUse ? AllIcons.Actions.Checked : EmptyIcon.ICON_16);
                append(version.toString(), inUse
                        ? SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES : SimpleTextAttributes.REGULAR_ATTRIBUTES);
            }
        };

        /**
         * Creates the renderer.
         *
         * @param current the version the connection uses
         * @param latest  the newest version the Vault supports
         */
        VersionRenderer(VaultApiVersion current, VaultApiVersion latest) {
            this.current = current;
            this.latest = latest;
            pills.setBorder(JBUI.Borders.emptyRight(8));
            rowPanel.add(pills, BorderLayout.EAST);
            cell.add(caption, BorderLayout.NORTH);
            cell.add(rowPanel, BorderLayout.CENTER);
        }

        /**
         * Builds the cell for one row.
         *
         * @param list     the list, as filtered by the search box
         * @param version  the version
         * @param index    the row
         * @param selected whether the row is selected
         * @param hasFocus whether the row has focus
         * @return the cell
         */
        @Override
        public Component getListCellRendererComponent(JList<? extends VaultApiVersion> list, VaultApiVersion version,
                                                      int index, boolean selected, boolean hasFocus) {
            Component text = versionText.getListCellRendererComponent(list, version, index, selected, hasFocus);
            BorderLayout rowLayout = (BorderLayout) rowPanel.getLayout();
            if (rowLayout.getLayoutComponent(BorderLayout.CENTER) != text) {
                rowPanel.add(text, BorderLayout.CENTER);
            }
            versionText.setOpaque(false);
            rowPanel.setBackground(RenderingUtil.getBackground(list, selected));
            List<String> versionTags = tags(version, latest);
            pills.setIcon(versionTags.isEmpty() ? null : new TagPillsIcon(versionTags, pills));

            boolean firstOfSection = index <= 0
                    || !sectionOf(list.getModel().getElementAt(index - 1)).equals(sectionOf(version));
            caption.setCaption(sectionOf(version));
            caption.setHideLine(index <= 0);
            caption.setVisible(firstOfSection);
            cell.setBackground(list.getBackground());
            return cell;
        }
    }

    /**
     * Paints a row of small rounded pills, such as "latest" and "default", each in its own color on a translucent
     * background of that color.
     */
    private static final class TagPillsIcon implements Icon {

        /** The pill texts, in display order. */
        private final List<String> tags;
        /** The component whose font metrics size the pills. */
        private final JComponent owner;

        /**
         * Creates the icon.
         *
         * @param tags  the pill texts
         * @param owner the component whose font metrics size the pills
         */
        TagPillsIcon(List<String> tags, JComponent owner) {
            this.tags = tags;
            this.owner = owner;
        }

        /**
         * Paints the pills from left to right.
         *
         * @param component the component painted on
         * @param graphics  the graphics context
         * @param left      the left edge
         * @param top       the top edge
         */
        @Override
        public void paintIcon(Component component, Graphics graphics, int left, int top) {
            Graphics2D pillGraphics = (Graphics2D) graphics.create();
            try {
                pillGraphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                pillGraphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                pillGraphics.setFont(JBUI.Fonts.smallFont());
                FontMetrics metrics = pillGraphics.getFontMetrics();
                int height = getIconHeight();
                int pillLeft = left;
                for (String tag : tags) {
                    Color color = DEFAULT_TAG.equals(tag) ? DEFAULT_TAG_COLOR : LATEST_TAG_COLOR;
                    int width = pillWidth(tag);
                    pillGraphics.setColor(new Color(color.getRed(), color.getGreen(), color.getBlue(), 45));
                    pillGraphics.fillRoundRect(pillLeft, top, width, height, height, height);
                    pillGraphics.setColor(color);
                    pillGraphics.drawString(tag, pillLeft + JBUI.scale(6),
                            top + (height - metrics.getHeight()) / 2 + metrics.getAscent());
                    pillLeft += width + JBUI.scale(4);
                }
            } finally {
                pillGraphics.dispose();
            }
        }

        /**
         * Measures one pill: its text plus padding on both sides.
         *
         * @param tag the pill text
         * @return the width in pixels
         */
        private int pillWidth(String tag) {
            return owner.getFontMetrics(JBUI.Fonts.smallFont()).stringWidth(tag) + JBUI.scale(12);
        }

        /**
         * Measures all pills and the gaps between them.
         *
         * @return the width in pixels
         */
        @Override
        public int getIconWidth() {
            int width = 0;
            for (String tag : tags) {
                width += pillWidth(tag);
            }
            return width + JBUI.scale(4) * Math.max(0, tags.size() - 1);
        }

        /**
         * Measures the pill height: the small font's line height plus a little padding.
         *
         * @return the height in pixels
         */
        @Override
        public int getIconHeight() {
            return owner.getFontMetrics(JBUI.Fonts.smallFont()).getHeight() + JBUI.scale(1);
        }
    }
}
