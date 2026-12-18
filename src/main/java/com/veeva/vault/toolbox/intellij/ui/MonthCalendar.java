package com.veeva.vault.toolbox.intellij.ui;

import com.intellij.icons.AllIcons;
import com.intellij.ide.ui.UISettings;
import com.intellij.ui.InplaceButton;
import com.intellij.ui.components.ActionLink;
import com.intellij.ui.components.JBLabel;
import com.intellij.util.ui.JBFont;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.NamedColorUtil;
import com.intellij.util.ui.UIUtil;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.awt.*;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.time.temporal.WeekFields;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * Month calendar shown in the popup of an {@link ExpirationDateField}. A header names the month and steps to the
 * previous or next month, a grid shows the days, and a footer link clears the date. The user picks a day with the
 * mouse or with the arrow keys and Enter; Page Up and Page Down change the month. Days before the earliest
 * selectable date are dimmed and cannot be picked. Today is drawn in bold with an outline.
 */
final class MonthCalendar extends JPanel {

    /**
     * Formats the month shown in the header, such as "December 2026".
     */
    private static final DateTimeFormatter MONTH_TITLE_FORMAT = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault());

    private final DayGrid dayGrid;
    private final JBLabel monthTitle = new JBLabel("", SwingConstants.CENTER);
    private final InplaceButton previousMonthButton;
    private final LocalDate earliestSelectableDate;

    /**
     * Creates a calendar that opens on the month of the selected date, or on the month of the earliest selectable
     * date, or on the current month.
     *
     * @param selectedDate           the date currently in the field, or {@code null}
     * @param today                  the current date
     * @param earliestSelectableDate the first day the user may pick, or {@code null} to allow any day
     * @param onPick                 receives the picked day
     * @param onClear                runs when the user clears the date
     */
    MonthCalendar(@Nullable LocalDate selectedDate, LocalDate today, @Nullable LocalDate earliestSelectableDate,
                  Consumer<LocalDate> onPick, Runnable onClear) {
        super(new BorderLayout(0, JBUI.scale(4)));
        this.earliestSelectableDate = earliestSelectableDate;
        setBorder(JBUI.Borders.empty(8));

        LocalDate initialDate = selectedDate != null
                ? selectedDate
                : earliestSelectableDate != null && earliestSelectableDate.isAfter(today) ? earliestSelectableDate : today;
        dayGrid = new DayGrid(YearMonth.from(initialDate), selectedDate, today, onPick);

        previousMonthButton = new InplaceButton("Previous month", AllIcons.General.ChevronLeft,
                event -> dayGrid.showMonth(dayGrid.shownMonth.minusMonths(1)));
        InplaceButton nextMonthButton = new InplaceButton("Next month", AllIcons.General.ChevronRight,
                event -> dayGrid.showMonth(dayGrid.shownMonth.plusMonths(1)));
        monthTitle.setFont(JBUI.Fonts.label().asBold());

        JPanel header = new JPanel(new BorderLayout());
        header.setOpaque(false);
        header.add(previousMonthButton, BorderLayout.WEST);
        header.add(monthTitle, BorderLayout.CENTER);
        header.add(nextMonthButton, BorderLayout.EAST);

        ActionLink clearLink = new ActionLink("Clear", (java.awt.event.ActionListener) event -> onClear.run());
        clearLink.setFont(JBUI.Fonts.smallFont());
        JPanel footer = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        footer.setOpaque(false);
        footer.add(clearLink);

        add(header, BorderLayout.NORTH);
        add(dayGrid, BorderLayout.CENTER);
        add(footer, BorderLayout.SOUTH);
        refreshHeader();
    }

    /**
     * Returns the day grid, which takes keyboard focus when the popup opens.
     *
     * @return the day grid
     */
    JComponent getPreferredFocusComponent() {
        return dayGrid;
    }

    /**
     * Shows the name of the displayed month and disables the previous-month button when that month would only
     * hold days the user cannot pick.
     */
    private void refreshHeader() {
        monthTitle.setText(dayGrid.shownMonth.format(MONTH_TITLE_FORMAT));
        boolean previousMonthHasSelectableDays = earliestSelectableDate == null
                || !dayGrid.shownMonth.minusMonths(1).isBefore(YearMonth.from(earliestSelectableDate));
        previousMonthButton.setEnabled(previousMonthHasSelectableDays);
    }

    /**
     * Tells whether a day may be picked.
     *
     * @param date the day
     * @return {@code true} when the day is on or after the earliest selectable date
     */
    private boolean isSelectable(LocalDate date) {
        return earliestSelectableDate == null || !date.isBefore(earliestSelectableDate);
    }

    /**
     * Counts the empty cells before the first day of a month in a week that starts on the given day.
     *
     * @param month          the month
     * @param firstDayOfWeek the day shown in the first column
     * @return the number of empty cells, from 0 to 6
     */
    static int leadingEmptyCells(YearMonth month, DayOfWeek firstDayOfWeek) {
        return (month.atDay(1).getDayOfWeek().getValue() - firstDayOfWeek.getValue() + 7) % 7;
    }

    /**
     * Grid of weekday names and the days of one month. Paints the days itself so that the selected, highlighted,
     * current, and unavailable days each get their own look, and handles the mouse and keyboard.
     */
    private final class DayGrid extends JComponent {

        /**
         * Rows of days below the weekday names; six rows fit every month.
         */
        private static final int WEEK_ROWS = 6;

        private final LocalDate selectedDate;
        private final LocalDate today;
        private final Consumer<LocalDate> onPick;
        private final DayOfWeek firstDayOfWeek = WeekFields.of(Locale.getDefault()).getFirstDayOfWeek();
        private YearMonth shownMonth;
        private LocalDate highlightedDate;

        /**
         * Creates the grid.
         *
         * @param shownMonth   the month to show first
         * @param selectedDate the date currently in the field, or {@code null}
         * @param today        the current date
         * @param onPick       receives the picked day
         */
        DayGrid(YearMonth shownMonth, @Nullable LocalDate selectedDate, LocalDate today, Consumer<LocalDate> onPick) {
            this.shownMonth = shownMonth;
            this.selectedDate = selectedDate;
            this.today = today;
            this.onPick = onPick;
            this.highlightedDate = selectedDate != null && YearMonth.from(selectedDate).equals(shownMonth)
                    ? selectedDate
                    : null;
            setFocusable(true);
            setFont(JBUI.Fonts.label());
            DayMouseHandler mouseHandler = new DayMouseHandler();
            addMouseListener(mouseHandler);
            addMouseMotionListener(mouseHandler);
            addKeyListener(new DayKeyHandler());
        }

        /**
         * Shows another month and keeps the keyboard highlight on the same day number when that month has it.
         *
         * @param month the month to show
         */
        void showMonth(YearMonth month) {
            if (highlightedDate != null) {
                highlightedDate = month.atDay(Math.min(highlightedDate.getDayOfMonth(), month.lengthOfMonth()));
            }
            shownMonth = month;
            refreshHeader();
            repaint();
        }

        /**
         * Moves the keyboard highlight by a number of days, changing the month when the new day falls outside it.
         *
         * @param days how many days to move; negative moves back
         */
        private void moveHighlight(int days) {
            LocalDate start = highlightedDate != null ? highlightedDate : firstSelectableDayOfShownMonth();
            LocalDate target = highlightedDate != null ? start.plusDays(days) : start;
            if (!isSelectable(target)) {
                return;
            }
            highlightedDate = target;
            if (!YearMonth.from(target).equals(shownMonth)) {
                shownMonth = YearMonth.from(target);
                refreshHeader();
            }
            repaint();
        }

        /**
         * Finds the first day of the shown month that the user may pick.
         *
         * @return that day, or the first day of the month when none can be picked
         */
        private LocalDate firstSelectableDayOfShownMonth() {
            for (int day = 1; day <= shownMonth.lengthOfMonth(); day++) {
                if (isSelectable(shownMonth.atDay(day))) {
                    return shownMonth.atDay(day);
                }
            }
            return shownMonth.atDay(1);
        }

        /**
         * Returns the width of one day cell.
         *
         * @return the width in scaled pixels
         */
        private int cellWidth() {
            return JBUI.scale(32);
        }

        /**
         * Returns the height of one day cell.
         *
         * @return the height in scaled pixels
         */
        private int cellHeight() {
            return JBUI.scale(26);
        }

        /**
         * Finds the day under a point of the grid.
         *
         * @param point a point in grid coordinates
         * @return the day, or {@code null} when the point is on a weekday name or an empty cell
         */
        private @Nullable LocalDate dateAt(Point point) {
            int column = point.x / cellWidth();
            int row = point.y / cellHeight() - 1;
            if (row < 0 || row >= WEEK_ROWS || column < 0 || column >= 7) {
                return null;
            }
            int dayOfMonth = row * 7 + column - leadingEmptyCells(shownMonth, firstDayOfWeek) + 1;
            return dayOfMonth >= 1 && dayOfMonth <= shownMonth.lengthOfMonth() ? shownMonth.atDay(dayOfMonth) : null;
        }

        /**
         * Sizes the grid to seven columns and a row of weekday names above six rows of days.
         *
         * @return the preferred size
         */
        @Override
        public Dimension getPreferredSize() {
            return new Dimension(cellWidth() * 7, cellHeight() * (WEEK_ROWS + 1));
        }

        /**
         * Paints the weekday names and the days of the shown month.
         *
         * @param graphics the graphics to paint with
         */
        @Override
        protected void paintComponent(Graphics graphics) {
            Graphics2D graphics2d = (Graphics2D) graphics.create();
            try {
                UISettings.setupAntialiasing(graphics2d);
                graphics2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                paintWeekdayNames(graphics2d);
                int leadingCells = leadingEmptyCells(shownMonth, firstDayOfWeek);
                for (int day = 1; day <= shownMonth.lengthOfMonth(); day++) {
                    int cellIndex = leadingCells + day - 1;
                    Rectangle cell = new Rectangle((cellIndex % 7) * cellWidth(), (cellIndex / 7 + 1) * cellHeight(),
                            cellWidth(), cellHeight());
                    paintDay(graphics2d, shownMonth.atDay(day), cell);
                }
            } finally {
                graphics2d.dispose();
            }
        }

        /**
         * Paints the short weekday names in the first row, starting with the locale's first day of the week.
         *
         * @param graphics2d the graphics to paint with
         */
        private void paintWeekdayNames(Graphics2D graphics2d) {
            graphics2d.setFont(JBUI.Fonts.smallFont());
            graphics2d.setColor(NamedColorUtil.getInactiveTextColor());
            for (int column = 0; column < 7; column++) {
                String name = firstDayOfWeek.plus(column).getDisplayName(TextStyle.SHORT, Locale.getDefault());
                paintCentered(graphics2d, name, new Rectangle(column * cellWidth(), 0, cellWidth(), cellHeight()));
            }
        }

        /**
         * Paints one day: a filled background when selected, a light background when highlighted, an outline and
         * bold text for today, and dimmed text when the day cannot be picked.
         *
         * @param graphics2d the graphics to paint with
         * @param date       the day
         * @param cell       the cell to paint in
         */
        private void paintDay(Graphics2D graphics2d, LocalDate date, Rectangle cell) {
            int inset = JBUI.scale(2);
            int arc = JBUI.scale(8);
            int left = cell.x + inset;
            int top = cell.y + inset;
            int width = cell.width - inset * 2;
            int height = cell.height - inset * 2;
            boolean selectable = isSelectable(date);
            boolean selected = date.equals(selectedDate);
            boolean highlighted = selectable && date.equals(highlightedDate);

            if (selected) {
                graphics2d.setColor(JBUI.CurrentTheme.List.Selection.background(true));
                graphics2d.fillRoundRect(left, top, width, height, arc, arc);
            } else if (highlighted) {
                graphics2d.setColor(JBUI.CurrentTheme.ActionButton.hoverBackground());
                graphics2d.fillRoundRect(left, top, width, height, arc, arc);
            }
            if (date.equals(today) && !selected) {
                graphics2d.setColor(JBUI.CurrentTheme.Focus.focusColor());
                graphics2d.drawRoundRect(left, top, width - 1, height - 1, arc, arc);
            }

            JBFont dayFont = JBUI.Fonts.label();
            graphics2d.setFont(date.equals(today) ? dayFont.asBold() : dayFont);
            if (selected) {
                graphics2d.setColor(JBUI.CurrentTheme.List.Selection.foreground(true));
            } else if (selectable) {
                graphics2d.setColor(UIUtil.getLabelForeground());
            } else {
                graphics2d.setColor(NamedColorUtil.getInactiveTextColor());
            }
            paintCentered(graphics2d, String.valueOf(date.getDayOfMonth()), cell);
        }

        /**
         * Paints text centered in a cell.
         *
         * @param graphics2d the graphics to paint with, with font and color already set
         * @param text       the text
         * @param cell       the cell
         */
        private void paintCentered(Graphics2D graphics2d, String text, Rectangle cell) {
            FontMetrics metrics = graphics2d.getFontMetrics();
            int textX = cell.x + (cell.width - metrics.stringWidth(text)) / 2;
            int textY = cell.y + (cell.height - metrics.getHeight()) / 2 + metrics.getAscent();
            graphics2d.drawString(text, textX, textY);
        }

        /**
         * Highlights the day under the mouse and picks it on click.
         */
        private final class DayMouseHandler extends MouseAdapter {

            /**
             * Highlights the day under the mouse when it can be picked.
             *
             * @param event the mouse event
             */
            @Override
            public void mouseMoved(MouseEvent event) {
                LocalDate date = dateAt(event.getPoint());
                LocalDate newHighlight = date != null && isSelectable(date) ? date : null;
                if (newHighlight != null && !newHighlight.equals(highlightedDate)) {
                    highlightedDate = newHighlight;
                    repaint();
                }
                setCursor(newHighlight != null ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) : Cursor.getDefaultCursor());
            }

            /**
             * Picks the clicked day when it can be picked.
             *
             * @param event the mouse event
             */
            @Override
            public void mouseClicked(MouseEvent event) {
                LocalDate date = dateAt(event.getPoint());
                if (date != null && isSelectable(date)) {
                    onPick.accept(date);
                }
            }
        }

        /**
         * Moves the highlight with the arrow keys, changes the month with Page Up and Page Down, and picks the
         * highlighted day with Enter.
         */
        private final class DayKeyHandler extends KeyAdapter {

            /**
             * Handles a key press.
             *
             * @param event the key event
             */
            @Override
            public void keyPressed(KeyEvent event) {
                switch (event.getKeyCode()) {
                    case KeyEvent.VK_LEFT -> moveHighlight(-1);
                    case KeyEvent.VK_RIGHT -> moveHighlight(1);
                    case KeyEvent.VK_UP -> moveHighlight(-7);
                    case KeyEvent.VK_DOWN -> moveHighlight(7);
                    case KeyEvent.VK_PAGE_UP -> {
                        if (previousMonthButton.isEnabled()) {
                            showMonth(shownMonth.minusMonths(1));
                        }
                    }
                    case KeyEvent.VK_PAGE_DOWN -> showMonth(shownMonth.plusMonths(1));
                    case KeyEvent.VK_ENTER -> {
                        if (highlightedDate != null && isSelectable(highlightedDate)) {
                            onPick.accept(highlightedDate);
                        }
                    }
                    default -> {
                        return;
                    }
                }
                event.consume();
            }
        }
    }
}
