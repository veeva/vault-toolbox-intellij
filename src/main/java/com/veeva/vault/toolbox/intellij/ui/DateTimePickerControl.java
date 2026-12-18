package com.veeva.vault.toolbox.intellij.ui;

import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.popup.JBPopup;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.ui.DocumentAdapter;
import com.intellij.ui.JBColor;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBPanel;
import com.intellij.util.ui.JBUI;
import org.jetbrains.annotations.NotNull;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import java.awt.*;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.function.Consumer;

/**
 * A composite UI control providing a date picker (via popup calendar) and a time selection dropdown.
 * Enforces minimum and maximum date/time boundaries.
 */
public class DateTimePickerControl extends JBPanel<DateTimePickerControl> {

	private final JTextField dateField;
	private final JBLabel timeLabel;
	private final ComboBox<String> timeComboBox;
	private JBPopup currentPopup;
	private LocalDate selectedDate;

	private final LocalDateTime minDateTime;
	private final LocalDateTime maxDateTime;

	/**
	 * Initializes the date time picker with optional constraints.
	 *
	 * @param minDateTime Minimum allowed date and time.
	 * @param maxDateTime Maximum allowed date and time.
	 */
	public DateTimePickerControl(LocalDateTime minDateTime, LocalDateTime maxDateTime) {
		super(new GridBagLayout());
		this.minDateTime = minDateTime;
		this.maxDateTime = maxDateTime;

		LocalDate today = LocalDate.now();
		if (minDateTime != null && today.isBefore(minDateTime.toLocalDate())) {
			this.selectedDate = minDateTime.toLocalDate();
		} else if (maxDateTime != null && today.isAfter(maxDateTime.toLocalDate())) {
			this.selectedDate = maxDateTime.toLocalDate();
		} else {
			this.selectedDate = today;
		}

		GridBagConstraints constraints = new GridBagConstraints();
		constraints.fill = GridBagConstraints.NONE;
		constraints.anchor = GridBagConstraints.WEST;
		constraints.insets = JBUI.insets(0, 0, 0, 2);

		dateField = new JTextField(10);
		dateField.setEditable(false);
		updateDateField();

		JButton calendarButton = new JButton("📅");
		calendarButton.setToolTipText("Select Date");
		calendarButton.addActionListener(event -> showCalendarPopup(calendarButton));

		timeLabel = new JBLabel("Time: ");
		timeComboBox = new ComboBox<>();
		updateTimeDropdown();

		constraints.gridx = 0;
		add(dateField, constraints);
		constraints.gridx = 1;
		add(calendarButton, constraints);
		constraints.gridx = 2;
		constraints.insets = JBUI.insets(0, 5, 0, 2);
		add(timeLabel, constraints);
		constraints.gridx = 3;
		constraints.insets = JBUI.insets(0, 0, 0, 0);
		add(timeComboBox, constraints);
	}

	/**
	 * Updates the text field with the current selected date formatted as ISO 8601.
	 */
	private void updateDateField() {
		dateField.setText(selectedDate.format(DateTimeFormatter.ISO_LOCAL_DATE));
	}

	/**
	 * Regenerates the time selection items based on the currently selected date and boundary constraints.
	 */
	private void updateTimeDropdown() {
		String previouslySelected = (String) timeComboBox.getSelectedItem();
		timeComboBox.removeAllItems();

		for (int hour = 0; hour < 24; hour++) {
			for (int minute : new int[]{0, 30}) {
				LocalTime time = LocalTime.of(hour, minute);
				LocalDateTime currentDateTime = LocalDateTime.of(selectedDate, time);

				boolean isTooEarly = minDateTime != null && currentDateTime.isBefore(minDateTime);
				boolean isTooLate = maxDateTime != null && currentDateTime.isAfter(maxDateTime);

				if (!isTooEarly && !isTooLate) {
					timeComboBox.addItem(String.format("%02d:%02d", hour, minute));
				}
			}
		}

		if (previouslySelected != null) {
			for (int i = 0; i < timeComboBox.getItemCount(); i++) {
				if (timeComboBox.getItemAt(i).equals(previouslySelected)) {
					timeComboBox.setSelectedIndex(i);
					break;
				}
			}
		}
	}

	/**
	 * Forcibly sets the UI to a specific date and time, rounding to the nearest 30-minute block.
	 *
	 * @param dateTime The date time to set.
	 */
	public void setDateTime(LocalDateTime dateTime) {
		if (dateTime == null) return;
		this.selectedDate = dateTime.toLocalDate();
		updateDateField();
		updateTimeDropdown();

		int minute = dateTime.getMinute() >= 30 ? 30 : 0;
		timeComboBox.setSelectedItem(String.format("%02d:%02d", dateTime.getHour(), minute));
	}

	/**
	 * Toggles the visibility of the time-related components.
	 *
	 * @param visible true to show, false to hide.
	 */
	public void setTimeVisible(boolean visible) {
		timeLabel.setVisible(visible);
		timeComboBox.setVisible(visible);
	}

	/**
	 * Registers a listener that triggers when either the date or time selection changes.
	 *
	 * @param listener The callback to execute.
	 */
	public void addChangeListener(Runnable listener) {
		dateField.getDocument().addDocumentListener(new DocumentAdapter() {
			/** Notifies the listener whenever the date text changes. */
			@Override
			protected void textChanged(@NotNull DocumentEvent event) { listener.run(); }
		});
		timeComboBox.addActionListener(event -> listener.run());
	}

	/**
	 * @return The formatted date string (YYYY-MM-DD).
	 */
	public String getSelectedDateString() {
		return dateField.getText();
	}

	/**
	 * @return The formatted time string (HH:MM).
	 */
	public String getSelectedTimeString() {
		return (String) timeComboBox.getSelectedItem();
	}

	/**
	 * @return The currently selected LocalDate.
	 */
	public LocalDate getSelectedDate() {
		return this.selectedDate;
	}

	/**
	 * @return The currently selected LocalDateTime combining both date and time selections.
	 */
	public LocalDateTime getSelectedDateTime() {
		if (timeComboBox.getSelectedItem() == null) {
			return LocalDateTime.of(selectedDate, LocalTime.MIDNIGHT);
		}
		LocalTime time = LocalTime.parse((String) timeComboBox.getSelectedItem());
		return LocalDateTime.of(selectedDate, time);
	}

	/**
	 * Displays the calendar selection popup underneath the specified component.
	 *
	 * @param owner The anchor component.
	 */
	private void showCalendarPopup(Component owner) {
		if (currentPopup != null && !currentPopup.isDisposed()) currentPopup.cancel();

		CalendarView calendarView = new CalendarView(selectedDate, minDateTime, maxDateTime, newDate -> {
			this.selectedDate = newDate;
			updateDateField();
			updateTimeDropdown();
			if (currentPopup != null) currentPopup.cancel();
		});

		currentPopup = JBPopupFactory.getInstance()
				.createComponentPopupBuilder(calendarView, null)
				.setRequestFocus(true)
				.setCancelOnClickOutside(true)
				.createPopup();

		currentPopup.showUnderneathOf(owner);
	}

	/**
	 * Inner component providing a interactive grid-based month calendar view.
	 */
	private static class CalendarView extends JBPanel<CalendarView> {
		private YearMonth currentDisplayedMonth;
		private final JPanel gridPanel;
		private final JLabel monthLabel;

		/**
		 * Constructs a new CalendarView with the specified initial date and constraints.
		 *
		 * @param initialDate     the date to display initially
		 * @param minDateTime     the minimum allowed date/time
		 * @param maxDateTime     the maximum allowed date/time
		 * @param onDateSelected  callback invoked when a date is selected
		 */
		public CalendarView(LocalDate initialDate, LocalDateTime minDateTime, LocalDateTime maxDateTime, Consumer<LocalDate> onDateSelected) {
			super(new BorderLayout());
			this.currentDisplayedMonth = YearMonth.from(initialDate);
			this.setBorder(JBUI.Borders.empty(10));

			JPanel headerPanel = new JPanel(new BorderLayout());
			
			JPanel leftPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
			JButton prevYearButton = new JButton("<<");
			JButton prevMonthButton = new JButton("<");
			prevYearButton.setMargin(JBUI.insets(2, 5));
			prevMonthButton.setMargin(JBUI.insets(2, 5));
			leftPanel.add(prevYearButton);
			leftPanel.add(prevMonthButton);

			JPanel rightPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
			JButton nextMonthButton = new JButton(">");
			JButton nextYearButton = new JButton(">>");
			nextMonthButton.setMargin(JBUI.insets(2, 5));
			nextYearButton.setMargin(JBUI.insets(2, 5));
			rightPanel.add(nextMonthButton);
			rightPanel.add(nextYearButton);

			monthLabel = new JBLabel("", SwingConstants.CENTER);
			monthLabel.setFont(monthLabel.getFont().deriveFont(Font.BOLD));

			prevYearButton.addActionListener(event -> {
				currentDisplayedMonth = currentDisplayedMonth.minusYears(1);
				updateCalendar(minDateTime, maxDateTime, onDateSelected);
			});
			prevMonthButton.addActionListener(event -> {
				currentDisplayedMonth = currentDisplayedMonth.minusMonths(1);
				updateCalendar(minDateTime, maxDateTime, onDateSelected);
			});
			nextMonthButton.addActionListener(event -> {
				currentDisplayedMonth = currentDisplayedMonth.plusMonths(1);
				updateCalendar(minDateTime, maxDateTime, onDateSelected);
			});
			nextYearButton.addActionListener(event -> {
				currentDisplayedMonth = currentDisplayedMonth.plusYears(1);
				updateCalendar(minDateTime, maxDateTime, onDateSelected);
			});

			headerPanel.add(leftPanel, BorderLayout.WEST);
			headerPanel.add(monthLabel, BorderLayout.CENTER);
			headerPanel.add(rightPanel, BorderLayout.EAST);

			gridPanel = new JPanel(new GridLayout(0, 7, JBUI.scale(2), JBUI.scale(2)));

			add(headerPanel, BorderLayout.NORTH);
			add(gridPanel, BorderLayout.CENTER);

			updateCalendar(minDateTime, maxDateTime, onDateSelected);
		}

		/**
		 * Refreshes the calendar grid for the current month view, handling button states and events.
		 */
		private void updateCalendar(LocalDateTime minDateTime, LocalDateTime maxDateTime, Consumer<LocalDate> onDateSelected) {
			gridPanel.removeAll();
			monthLabel.setText(currentDisplayedMonth.getMonth().name() + " " + currentDisplayedMonth.getYear());

			String[] days = {"Su", "Mo", "Tu", "We", "Th", "Fr", "Sa"};
			for (String day : days) {
				JBLabel label = new JBLabel(day, SwingConstants.CENTER);
				label.setForeground(JBColor.GRAY);
				gridPanel.add(label);
			}

			LocalDate firstOfMonth = currentDisplayedMonth.atDay(1);
			int dayOfWeek = firstOfMonth.getDayOfWeek().getValue() % 7;
			for (int i = 0; i < dayOfWeek; i++) gridPanel.add(new JLabel(""));

			int daysInMonth = currentDisplayedMonth.lengthOfMonth();
			for (int day = 1; day <= daysInMonth; day++) {
				LocalDate dateForButton = currentDisplayedMonth.atDay(day);
				JButton dayButton = new JButton(String.valueOf(day));
				dayButton.setMargin(JBUI.insets(2));

				if (dateForButton.equals(LocalDate.now())) dayButton.setForeground(JBColor.BLUE);

				boolean isTooEarly = minDateTime != null && dateForButton.isBefore(minDateTime.toLocalDate());
				boolean isTooLate = maxDateTime != null && dateForButton.isAfter(maxDateTime.toLocalDate());

				if (isTooEarly || isTooLate) {
					dayButton.setEnabled(false);
				} else {
					dayButton.addActionListener(event -> onDateSelected.accept(dateForButton));
				}
				gridPanel.add(dayButton);
			}
			revalidate();
			repaint();
		}
	}
}
