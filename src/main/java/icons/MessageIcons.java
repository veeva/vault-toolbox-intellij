package icons;

/**
 * The Swing look-and-feel icons shown in toolbox message dialogs, each mapped to the
 * {@link javax.swing.UIManager} key that holds the icon.
 */
public enum MessageIcons {
	/** The information icon. */
	Information("OptionPane.informationIcon"),
	/** The warning icon. */
	Warning("OptionPane.warningIcon"),
	/** The error icon. */
	Error("OptionPane.errorIcon"),
	/** The question icon. */
	Question("OptionPane.questionIcon");

	String value;

	/**
	 * Creates an icon constant for the given look-and-feel key.
	 *
	 * @param value the {@link javax.swing.UIManager} key of the icon
	 */
	MessageIcons(String value) {
		this.value = value;
	}

	/**
	 * Returns the {@link javax.swing.UIManager} key of the icon, for use with
	 * {@link javax.swing.UIManager#getIcon(Object)}.
	 *
	 * @return the look-and-feel icon key
	 */
	public String getName() {
		return value;
	}
}
