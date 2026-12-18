package com.veeva.vault.toolbox.core.models;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.veeva.vault.toolbox.core.config.VaultPackage;
import org.apache.commons.io.FileUtils;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Represents the build manifest for a Vault package, defining its components,
 * metadata, and SDK configurations used to assemble the package.
 */
public class VpkBuildManifest {

	private String name;
	private String author;
	private String description;
	private String summary;
	/** ID of the Vault the package was designed against. */
	private Integer vault;
	private List<Component> components;
	private JavaSdk javaSdk;
	private WebSdk webSdk;
	private VaultPackage.PackageType packageType;
	/** Stored package format; {@code null} in manifests saved before the format option existed. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Format format;
	/** Project-relative paths of Vault settings JSON files; only packaged in unordered packages. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private List<String> settings;

	/**
	 * Returns the name of this Vault package.
	 *
	 * @return the package name
	 */
	public String getName() {
		return name;
	}

	/**
	 * Sets the name of this Vault package.
	 *
	 * @param name the package name
	 */
	public void setName(String name) {
		this.name = name;
	}

	/**
	 * Returns the author of this Vault package.
	 *
	 * @return the author
	 */
	public String getAuthor() {
		return author;
	}

	/**
	 * Sets the author of this Vault package.
	 *
	 * @param author the author
	 */
	public void setAuthor(String author) {
		this.author = author;
	}

	/**
	 * Returns the summary of this Vault package.
	 *
	 * @return the summary
	 */
	public String getSummary() {
		return summary;
	}

	/**
	 * Sets the summary of this Vault package.
	 *
	 * @param summary the summary
	 */
	public void setSummary(String summary) {
		this.summary = summary;
	}

	/**
	 * Returns the description of this Vault package.
	 *
	 * @return the description
	 */
	public String getDescription() {
		return description;
	}

	/**
	 * Sets the description of this Vault package.
	 *
	 * @param description the description
	 */
	public void setDescription(String description) {
		this.description = description;
	}

	/**
	 * Returns the package type.
	 *
	 * @return the package type
	 */
	public VaultPackage.PackageType getPackageType() {
		return packageType;
	}

	/**
	 * Sets the package type.
	 *
	 * @param packageType the package type
	 */
	public void setPackageType(VaultPackage.PackageType packageType) {
		this.packageType = packageType;
	}

	/**
	 * Returns the Vault ID associated with this package.
	 *
	 * @return the Vault ID
	 */
	public Integer getVault() {
		return vault;
	}

	/**
	 * Sets the Vault ID associated with this package.
	 *
	 * @param vault the Vault ID
	 */
	public void setVault(Integer vault) {
		this.vault = vault;
	}

	/**
	 * Returns the list of components included in this package.
	 *
	 * @return the component list
	 */
	public List<Component> getComponents() {
		return components;
	}

	/**
	 * Sets the list of components included in this package.
	 *
	 * @param components the component list
	 */
	public void setComponents(List<Component> components) {
		this.components = components;
	}

	/**
	 * Adds a component to this package. Initializes the component list if necessary.
	 *
	 * @param component the component to add
	 */
	public void addComponent(Component component) {
		if (components == null) {
			components = new ArrayList<>();
		}
		components.add(component);
	}

	/**
	 * Removes a component from this package.
	 *
	 * @param component the component to remove
	 */
	public void removeComponent(Component component) {
		if (components != null) {
			components.remove(component);
		}
	}

	/**
	 * Swaps two components in the component list by their indices.
	 *
	 * @param fromIndex the index of the first component
	 * @param toIndex   the index of the second component
	 */
	public void moveComponent(int fromIndex, int toIndex) {
		if (components != null
				&& fromIndex >= 0 && fromIndex < components.size()
				&& toIndex >= 0 && toIndex < components.size()) {
			Collections.swap(components, fromIndex, toIndex);
		}
	}

	/**
	 * Returns the Java SDK configuration for this package.
	 *
	 * @return the Java SDK configuration
	 */
	public JavaSdk getJavaSdk() {
		return javaSdk;
	}

	/**
	 * Sets the Java SDK configuration for this package.
	 *
	 * @param javaSdk the Java SDK configuration
	 */
	public void setJavaSdk(JavaSdk javaSdk) {
		this.javaSdk = javaSdk;
	}

	/**
	 * Returns the Web SDK configuration for this package.
	 *
	 * @return the Web SDK configuration
	 */
	public WebSdk getWebSdk() {
		return webSdk;
	}

	/**
	 * Sets the Web SDK configuration for this package.
	 *
	 * @param webSdk the Web SDK configuration
	 */
	public void setWebSdk(WebSdk webSdk) {
		this.webSdk = webSdk;
	}

	/**
	 * Returns the stored package format. May be {@code null} for manifests saved before the format
	 * option existed; use {@link #resolvedFormat()} to get the effective format.
	 *
	 * @return the stored format, or {@code null}
	 */
	public Format getFormat() {
		return format;
	}

	/**
	 * Sets the package format.
	 *
	 * @param format the package format
	 */
	public void setFormat(Format format) {
		this.format = format;
	}

	/**
	 * Returns the effective package format. Manifests without a stored format are
	 * {@link Format#ORDERED}, so packages saved before this option existed build exactly as before.
	 *
	 * @return the effective format, never {@code null}
	 */
	@JsonIgnore
	public Format resolvedFormat() {
		return format != null ? format : Format.ORDERED;
	}

	/**
	 * Returns the project-relative paths of Vault settings JSON files included in this package.
	 * Settings are only packaged in {@link Format#UNORDERED} packages.
	 *
	 * @return the settings file paths, or {@code null}
	 */
	public List<String> getSettings() {
		return settings;
	}

	/**
	 * Sets the project-relative paths of Vault settings JSON files.
	 *
	 * @param settings the settings file paths
	 */
	public void setSettings(List<String> settings) {
		this.settings = settings;
	}

	/**
	 * Adds a settings file path to this package.
	 *
	 * @param path the project-relative settings file path
	 */
	public void addSetting(String path) {
		if (settings == null) {
			settings = new ArrayList<>();
		}
		settings.add(path);
	}

	/**
	 * Removes a settings file path from this package.
	 *
	 * @param path the project-relative settings file path
	 */
	public void removeSetting(String path) {
		if (settings != null) {
			settings.remove(path);
		}
	}

	/**
	 * VPK layout formats. {@code ORDERED} uses numbered step folders; {@code UNORDERED} (Vault 26R3+)
	 * organises components by type and lets Vault determine the deployment order at import.
	 */
	public enum Format {
		UNORDERED("Unordered"),
		ORDERED("Ordered");

		private final String label;

		/**
		 * Creates a format with its display label.
		 *
		 * @param label the label shown in the UI
		 */
		Format(String label) {
			this.label = label;
		}

		/**
		 * Returns the label shown for this format in the UI.
		 *
		 * @return the display label
		 */
		public String getLabel() {
			return label;
		}

		/**
		 * Returns the display label, so combo boxes without a custom renderer show it.
		 *
		 * @return the display label
		 */
		@Override
		public String toString() {
			return label;
		}
	}

	/**
	 * Represents a single component (step) entry within a Vault package build manifest.
	 */
	public static class Component {

		private String path;
		private String step;

		/** Creates an empty component. */
		public Component() {}

		/**
		 * Creates a component with the given step identifier and file path.
		 *
		 * @param step the step identifier
		 * @param path the file path of the component
		 */
		public Component(String step, String path) {
			this.step = step;
			this.path = path;
		}

		/**
		 * Returns the file path of this component.
		 *
		 * @return the file path
		 */
		public String getPath() {
			return path;
		}

		/**
		 * Sets the file path of this component.
		 *
		 * @param path the file path
		 */
		public void setPath(String path) {
			this.path = path;
		}

		/**
		 * Returns the step identifier of this component.
		 *
		 * @return the step identifier
		 */
		public String getStep() {
			return step;
		}

		/**
		 * Sets the step identifier of this component.
		 *
		 * @param step the step identifier
		 */
		public void setStep(String step) {
			this.step = step;
		}

		/**
		 * Compares components by path and step.
		 *
		 * @param other the object to compare with
		 * @return {@code true} if {@code other} is a component with the same path and step
		 */
		@Override
		public boolean equals(Object other) {
			if (this == other) return true;
			if (other == null || getClass() != other.getClass()) return false;
			Component component = (Component) other;
			return Objects.equals(path, component.path) && Objects.equals(step, component.step);
		}

		/**
		 * Returns a hash code consistent with {@link #equals(Object)}.
		 *
		 * @return the hash of path and step
		 */
		@Override
		public int hashCode() {
			return Objects.hash(path, step);
		}
	}

	/**
	 * Represents the Java SDK configuration section of a Vault package build manifest.
	 */
	public static class JavaSdk {

		private String path;
		private VaultPackage.JavaSdk.DeploymentOption deploymentOption;

		/**
		 * Returns the path to the Java SDK build artifact.
		 *
		 * @return the path
		 */
		public String getPath() {
			return path;
		}

		/**
		 * Sets the path to the Java SDK build artifact.
		 *
		 * @param path the path
		 */
		public void setPath(String path) {
			this.path = path;
		}

		/**
		 * Returns the deployment option for this Java SDK configuration.
		 *
		 * @return the deployment option
		 */
		public VaultPackage.JavaSdk.DeploymentOption getDeploymentOption() {
			return deploymentOption;
		}

		/**
		 * Sets the deployment option for this Java SDK configuration.
		 *
		 * @param deploymentOption the deployment option
		 */
		public void setDeploymentOption(VaultPackage.JavaSdk.DeploymentOption deploymentOption) {
			this.deploymentOption = deploymentOption;
		}
	}

	/**
	 * Represents the Web SDK configuration section of a Vault package build manifest.
	 */
	public static class WebSdk {

		private List<Distribution> distributions;

		/**
		 * Returns the list of Web SDK distributions in this configuration.
		 *
		 * @return the distribution list
		 */
		public List<Distribution> getDistributions() {
			return distributions;
		}

		/**
		 * Sets the list of Web SDK distributions in this configuration.
		 *
		 * @param distributions the distribution list
		 */
		public void setDistributions(List<Distribution> distributions) {
			this.distributions = distributions;
		}

		/**
		 * Adds a distribution to this Web SDK configuration. Initializes the list if necessary.
		 *
		 * @param distribution the distribution to add
		 */
		public void addDistribution(Distribution distribution) {
			if (distributions == null) {
				distributions = new ArrayList<>();
			}
			distributions.add(distribution);
		}

		/**
		 * Removes a distribution from this Web SDK configuration.
		 *
		 * @param distribution the distribution to remove
		 */
		public void removeDistribution(Distribution distribution) {
			if (distributions != null) {
				distributions.remove(distribution);
			}
		}

		/**
		 * Represents a single Web SDK distribution within a Vault package build manifest.
		 */
		public static class Distribution {

			private String name;
			private String manifest;
			private String path;
			private String shell;

			/**
			 * Returns the shell entry point for this distribution.
			 *
			 * @return the shell entry point
			 */
			public String getShell() {
				return shell;
			}

			/**
			 * Sets the shell entry point for this distribution.
			 *
			 * @param shell the shell entry point
			 */
			public void setShell(String shell) {
				this.shell = shell;
			}

			/**
			 * Returns the name of this distribution.
			 *
			 * @return the distribution name
			 */
			public String getName() {
				return name;
			}

			/**
			 * Sets the name of this distribution.
			 *
			 * @param name the distribution name
			 */
			public void setName(String name) {
				this.name = name;
			}

			/**
			 * Returns the manifest file path for this distribution.
			 *
			 * @return the manifest file path
			 */
			public String getManifest() {
				return manifest;
			}

			/**
			 * Sets the manifest file path for this distribution.
			 *
			 * @param manifest the manifest file path
			 */
			public void setManifest(String manifest) {
				this.manifest = manifest;
			}

			/**
			 * Returns the output path for this distribution.
			 *
			 * @return the output path
			 */
			public String getPath() {
				return path;
			}

			/**
			 * Sets the output path for this distribution.
			 *
			 * @param path the output path
			 */
			public void setPath(String path) {
				this.path = path;
			}

			/**
			 * Compares distributions by name, manifest, path and shell.
			 *
			 * @param other the object to compare with
			 * @return {@code true} if {@code other} is a distribution with the same values
			 */
			@Override
			public boolean equals(Object other) {
				if (this == other) return true;
				if (other == null || getClass() != other.getClass()) return false;
				Distribution distribution = (Distribution) other;
				return Objects.equals(name, distribution.name)
						&& Objects.equals(manifest, distribution.manifest)
						&& Objects.equals(path, distribution.path)
						&& Objects.equals(shell, distribution.shell);
			}

			/**
			 * Returns a hash code consistent with {@link #equals(Object)}.
			 *
			 * @return the hash of name, manifest, path and shell
			 */
			@Override
			public int hashCode() {
				return Objects.hash(name, manifest, path, shell);
			}
		}
	}

	/**
	 * Serializes this build manifest to the given file as UTF-8 indented JSON with sorted map keys.
	 * Failures are logged, not thrown.
	 *
	 * @param manifestFile the target file
	 * @return {@code true} if the file was written, {@code false} if writing failed
	 */
	@JsonIgnore
	public boolean save(File manifestFile) {
		try {
			ObjectMapper mapper = new ObjectMapper();
			mapper.configure(SerializationFeature.INDENT_OUTPUT, true);
			mapper.configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);
			String json = mapper.writeValueAsString(this);
			FileUtils.writeStringToFile(manifestFile, json, "UTF-8");
			return true;
		} catch (Exception writeFailure) {
			org.slf4j.LoggerFactory.getLogger(VpkBuildManifest.class).error(writeFailure.getMessage(), writeFailure);
			return false;
		}
	}

	/**
	 * Deserializes a {@link VpkBuildManifest} from the given JSON file.
	 *
	 * @param manifestFile the source file
	 * @return the loaded manifest, or {@code null} if the file does not exist or cannot be parsed
	 */
	@JsonIgnore
	public static VpkBuildManifest load(File manifestFile) {
		try {
			if (!manifestFile.exists()) {
				return null;
			}
			ObjectMapper mapper = new ObjectMapper();
			mapper.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
			return mapper.readValue(Files.readString(Paths.get(manifestFile.getPath()), StandardCharsets.UTF_8),
					VpkBuildManifest.class);
		} catch (Exception readFailure) {
			return null;
		}
	}
}
