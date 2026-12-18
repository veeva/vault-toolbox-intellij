package com.veeva.vault.toolbox.core.api;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A Vault REST API version such as {@code v26.3}. Versions compare by major, then minor number, so {@code v26.10}
 * is newer than {@code v26.9}. Vault numbers each release after its API version, so API {@code v26.3} belongs to
 * release {@code 26R3}. IDE-free so it can be unit tested.
 *
 * @param major the major number, such as {@code 26} in {@code v26.3}
 * @param minor the minor number, such as {@code 3} in {@code v26.3}
 */
public record VaultApiVersion(int major, int minor) implements Comparable<VaultApiVersion> {

    /** Matches a version name such as {@code v26.3}, capturing the major and minor numbers. */
    private static final Pattern VERSION_NAME = Pattern.compile("^v(\\d{1,4})\\.(\\d{1,4})$");

    /**
     * Checks that both numbers are zero or more.
     *
     * @param major the major number
     * @param minor the minor number
     */
    public VaultApiVersion {
        if (major < 0 || minor < 0) {
            throw new IllegalArgumentException("API version numbers cannot be negative: " + major + "." + minor);
        }
    }

    /**
     * Reads a version name as Vault writes it in the Retrieve API Versions response and in API URLs.
     *
     * @param versionName the name, such as {@code v26.3}; surrounding spaces and an upper-case {@code V} are accepted
     * @return the version, or empty when the text is not a version name
     */
    public static Optional<VaultApiVersion> parse(String versionName) {
        if (versionName == null) {
            return Optional.empty();
        }
        Matcher matcher = VERSION_NAME.matcher(versionName.trim().toLowerCase(Locale.ROOT));
        if (!matcher.matches()) {
            return Optional.empty();
        }
        return Optional.of(new VaultApiVersion(Integer.parseInt(matcher.group(1)), Integer.parseInt(matcher.group(2))));
    }

    /**
     * Reads every version name in a collection, skipping text that is not a version name and duplicates, and sorts
     * the versions newest first, the order the version picker shows them in.
     *
     * @param versionNames the names, such as the keys of the Retrieve API Versions response
     * @return the versions, newest first; empty when there are none
     */
    public static List<VaultApiVersion> newestFirst(Collection<String> versionNames) {
        List<VaultApiVersion> versions = new ArrayList<>();
        if (versionNames == null) {
            return versions;
        }
        for (String versionName : versionNames) {
            parse(versionName).filter(version -> !versions.contains(version)).ifPresent(versions::add);
        }
        versions.sort(Comparator.reverseOrder());
        return versions;
    }

    /**
     * Compares by major number, then minor number.
     *
     * @param other the version to compare with
     * @return a negative number, zero, or a positive number as this version is older than, equal to, or newer than
     *         the other
     */
    @Override
    public int compareTo(VaultApiVersion other) {
        return major != other.major ? Integer.compare(major, other.major) : Integer.compare(minor, other.minor);
    }

    /**
     * Tells whether this version is older than another.
     *
     * @param other the version to compare with
     * @return {@code true} when this version comes before the other
     */
    public boolean isOlderThan(VaultApiVersion other) {
        return compareTo(other) < 0;
    }

    /**
     * Names the Vault release that introduced this API version.
     *
     * @return the release, such as {@code 26R3}
     */
    public String releaseName() {
        return major + "R" + minor;
    }

    /**
     * Writes the version the way Vault does in API URLs.
     *
     * @return the version name, such as {@code v26.3}
     */
    @Override
    public String toString() {
        return "v" + major + "." + minor;
    }
}
