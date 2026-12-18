package com.veeva.vault.toolbox.core.utils;

import com.veeva.vault.toolbox.core.api.VaultApiVersion;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Turns values that Vault returns in API form into the text shown to people, such as the release of an API version
 * or the label of a component name. IDE-free so it can be unit tested.
 */
public final class VaultDisplayNames {

    /**
     * Matches the namespace suffix of a Vault component name, such as {@code __v}, {@code __c}, or {@code __sys}.
     */
    private static final Pattern NAMESPACE_SUFFIX = Pattern.compile("__[a-z]+$");

    /**
     * Prevents instantiation of this utility class.
     */
    private VaultDisplayNames() {
    }

    /**
     * Describes a Vault release together with its API version, such as {@code 26R3 (API v26.3)}.
     *
     * @param highestApiVersion the highest API version the Vault supports, or empty
     * @return the description, or empty when the version is unknown
     */
    public static Optional<String> describeRelease(Optional<VaultApiVersion> highestApiVersion) {
        return highestApiVersion.map(version -> version.releaseName() + " (API " + version + ")");
    }

    /**
     * Turns a Vault component name into a readable label by dropping the namespace suffix, replacing underscores
     * with spaces, and capitalizing each word. For example {@code vault_owner__v} becomes {@code Vault Owner}.
     * Used where Vault returns only the name, such as the security profile and license type of a user.
     *
     * @param componentName the name, such as {@code system_admin__v}
     * @return the label, or an empty string when the name is blank
     */
    public static String readableLabel(String componentName) {
        if (componentName == null || componentName.isBlank()) {
            return "";
        }
        String[] words = NAMESPACE_SUFFIX.matcher(componentName.trim()).replaceFirst("").split("_+");
        StringBuilder label = new StringBuilder();
        for (String word : words) {
            if (word.isEmpty()) {
                continue;
            }
            if (!label.isEmpty()) {
                label.append(' ');
            }
            label.append(word.substring(0, 1).toUpperCase(Locale.ROOT)).append(word.substring(1).toLowerCase(Locale.ROOT));
        }
        return label.toString();
    }
}
