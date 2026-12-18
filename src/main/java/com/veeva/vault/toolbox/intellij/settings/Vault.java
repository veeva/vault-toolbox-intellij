package com.veeva.vault.toolbox.intellij.settings;

/**
 * Represents a single Vault connection profile, including its DNS, the
 * authentication mechanism to use, and whether the profile is currently active.
 */
public class Vault {

	private AuthenticationType authenticationType;
	private boolean active;
	private boolean saveSecret;
	private String vaultDNS;
	private String apiVersion;

	/**
	 * Authentication mechanisms supported when connecting to a Vault instance.
	 */
	public enum AuthenticationType {
		BASIC("BASIC", "Basic"),
		SESSION_ID("SESSION_ID", "Session"),
		API_TOKEN("API_TOKEN", "API Token");

		private final String typeName;
		private final String displayName;

		/**
		 * Creates an authentication type.
		 *
		 * @param typeName    the canonical name stored in settings
		 * @param displayName the short name shown in tabs, radio buttons and tables
		 */
		AuthenticationType(String typeName, String displayName) {
			this.typeName = typeName;
			this.displayName = displayName;
		}

		/**
		 * @return the short name shown to the user, such as {@code Basic}, {@code Session} or {@code API Token}
		 */
		public String getDisplayName() {
			return displayName;
		}

		/**
		 * @return the canonical string representation of this authentication type
		 */
		public String getTypeName() {
			return typeName;
		}
	}

	/**
	 * Creates an empty Vault profile, used by the settings serializer before it fills in the fields.
	 */
	public Vault() {
	}

	/**
	 * Creates a fully populated Vault profile.
	 *
	 * @param authenticationType the authentication mechanism for this profile
	 * @param vaultDNS           the Vault DNS this profile connects to
	 * @param saveSecret         whether the credential secret should be persisted
	 * @param active             whether this profile is the currently active one
	 */
	public Vault(AuthenticationType authenticationType, String vaultDNS, boolean saveSecret, boolean active) {
		this.vaultDNS = vaultDNS;
		this.authenticationType = authenticationType;
		this.saveSecret = saveSecret;
		this.active = active;
	}

	/**
	 * @return {@code true} if this is the currently active Vault profile
	 */
	public boolean isActive() {
		return active;
	}

	/**
	 * Marks this profile as the active one, or clears that mark.
	 *
	 * @param active {@code true} to make this the currently active Vault profile
	 */
	public void setActive(boolean active) {
		this.active = active;
	}

	/**
	 * @return {@code true} if the credential secret should be persisted for this profile
	 */
	public boolean getSaveSecret() {
		return saveSecret;
	}

	/**
	 * Sets whether the credential secret should be persisted for this profile.
	 *
	 * @param saveSecret {@code true} to persist the credential secret
	 */
	public void setSaveSecret(boolean saveSecret) {
		this.saveSecret = saveSecret;
	}

	/**
	 * @return the authentication mechanism configured for this profile
	 */
	public AuthenticationType getAuthenticationType() {
		return authenticationType;
	}

	/**
	 * Sets the authentication mechanism for this profile.
	 *
	 * @param authenticationType the authentication mechanism to use when connecting
	 */
	public void setAuthenticationType(AuthenticationType authenticationType) {
		this.authenticationType = authenticationType;
	}

	/**
	 * @return the Vault DNS this profile connects to
	 */
	public String getVaultDNS() {
		return vaultDNS;
	}

	/**
	 * Sets the Vault DNS this profile connects to.
	 *
	 * @param vaultDNS the Vault DNS, such as {@code myvault.veevavault.com}
	 */
	public void setVaultDNS(String vaultDNS) {
		this.vaultDNS = vaultDNS;
	}

	/**
	 * @return the Vault API version chosen for this Vault in this project, such as {@code v26.3}, or {@code null}
	 *         to use VAPIL's version
	 */
	public String getApiVersion() {
		return apiVersion;
	}

	/**
	 * Sets the Vault API version requests to this Vault use in this project.
	 *
	 * @param apiVersion the version, such as {@code v26.3}, or {@code null} to use VAPIL's version
	 */
	public void setApiVersion(String apiVersion) {
		this.apiVersion = apiVersion;
	}
}
