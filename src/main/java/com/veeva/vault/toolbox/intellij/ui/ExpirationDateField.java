package com.veeva.vault.toolbox.intellij.ui;

import com.intellij.openapi.keymap.KeymapUtil;
import com.intellij.openapi.ui.popup.JBPopup;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.ui.components.fields.ExtendableTextComponent;
import com.intellij.ui.components.fields.ExtendableTextField;
import com.veeva.vault.toolbox.core.auth.ApiAccessTokens;
import icons.ToolboxIcons;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.awt.event.InputEvent;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.time.DateTimeException;
import java.time.LocalDate;

/**
 * Text field for an API access token expiration date with a calendar button. The user can type the date as
 * {@code YYYY-MM-DD}, or click the calendar icon or press Alt+Down to pick a day from a {@link MonthCalendar}.
 * Picking a day writes it into the field in {@code YYYY-MM-DD} form, so the dialogs that read the field keep
 * parsing and validating the text as before.
 */
final class ExpirationDateField extends ExtendableTextField {

    private @Nullable Integer firstSelectableDaysFromToday;
    private @Nullable JBPopup calendarPopup;

    /**
     * Creates the field.
     *
     * @param columns the width of the field in characters
     */
    ExpirationDateField(int columns) {
        super(columns);
        String shortcutText = KeymapUtil.getKeystrokeText(KeyStroke.getKeyStroke(KeyEvent.VK_DOWN, InputEvent.ALT_DOWN_MASK));
        addExtension(ExtendableTextComponent.Extension.create(ToolboxIcons.Calendar,
                "Pick a date (" + shortcutText + ")", this::showCalendar));
        addKeyListener(new CalendarKeyHandler());
    }

    /**
     * Sets the first day the calendar lets the user pick, counted from the day the calendar opens, so a dialog or
     * panel left open overnight still dims the right days. Earlier days are dimmed. Typed dates are not limited;
     * the dialog that owns the field validates them.
     *
     * @param daysFromToday 0 to allow today and later, 1 to allow tomorrow and later, or {@code null} to allow any day
     */
    void setFirstSelectableDaysFromToday(@Nullable Integer daysFromToday) {
        this.firstSelectableDaysFromToday = daysFromToday;
    }

    /**
     * Opens the calendar below the field, on the month of the date in the field when it holds a valid date.
     */
    void showCalendar() {
        if (calendarPopup != null && calendarPopup.isVisible()) {
            return;
        }
        LocalDate today = LocalDate.now();
        LocalDate earliestSelectableDate = firstSelectableDaysFromToday != null
                ? today.plusDays(firstSelectableDaysFromToday)
                : null;
        MonthCalendar calendar = new MonthCalendar(enteredDate(), today, earliestSelectableDate,
                this::acceptPickedDate, this::clearDate);
        calendarPopup = JBPopupFactory.getInstance()
                .createComponentPopupBuilder(calendar, calendar.getPreferredFocusComponent())
                .setRequestFocus(true)
                .setFocusable(true)
                .setCancelOnClickOutside(true)
                .setCancelKeyEnabled(true)
                .setMovable(false)
                .setResizable(false)
                .createPopup();
        calendarPopup.showUnderneathOf(this);
    }

    /**
     * Reads the date typed in the field.
     *
     * @return the date, or {@code null} when the field is blank or does not hold a valid date
     */
    private @Nullable LocalDate enteredDate() {
        try {
            return ApiAccessTokens.parseExpirationDate(getText()).orElse(null);
        } catch (DateTimeException invalidDate) {
            return null;
        }
    }

    /**
     * Writes the picked day into the field and closes the calendar.
     *
     * @param date the picked day
     */
    private void acceptPickedDate(LocalDate date) {
        setText(date.toString());
        closeCalendar();
    }

    /**
     * Empties the field and closes the calendar.
     */
    private void clearDate() {
        setText("");
        closeCalendar();
    }

    /**
     * Closes the calendar and returns keyboard focus to the field.
     */
    private void closeCalendar() {
        if (calendarPopup != null) {
            calendarPopup.closeOk(null);
            calendarPopup = null;
        }
        requestFocusInWindow();
    }

    /**
     * Opens the calendar when the user presses Alt+Down in the field.
     */
    private final class CalendarKeyHandler extends KeyAdapter {

        /**
         * Handles a key press in the field.
         *
         * @param event the key event
         */
        @Override
        public void keyPressed(KeyEvent event) {
            if (event.getKeyCode() == KeyEvent.VK_DOWN && event.isAltDown()) {
                event.consume();
                showCalendar();
            }
        }
    }
}
