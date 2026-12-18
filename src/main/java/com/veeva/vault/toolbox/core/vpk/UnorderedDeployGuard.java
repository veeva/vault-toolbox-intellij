package com.veeva.vault.toolbox.core.vpk;

import com.veeva.vault.toolbox.core.api.VaultApiVersion;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.Document;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.File;
import java.io.InputStream;
import java.util.Collection;
import java.util.Comparator;
import java.util.Objects;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * IDE-free helpers for the pre-26R3 deploy guard: decides whether a VPK is unordered and whether
 * the target Vault's supported API versions (from Retrieve API Versions) reach v26.3, the first
 * release that imports unordered packages.
 *
 * <p>Every lookup returns {@link Optional#empty()} when it cannot decide, so the caller can fail
 * open and never block a deploy because of the guard's own error.
 */
public final class UnorderedDeployGuard {

    /** Logs lookups that fail and fall back to the fail-open result. */
    private static final Logger logger = LoggerFactory.getLogger(UnorderedDeployGuard.class);

    /** The first API version, v26.3, whose Vaults import unordered packages. */
    public static final VaultApiVersion FIRST_UNORDERED_VERSION = new VaultApiVersion(26, 3);

    /** Path of the package manifest inside a VPK archive. */
    private static final String MANIFEST_ENTRY = "vaultpackage.xml";

    /**
     * Prevents instantiation; this class only has static helpers.
     */
    private UnorderedDeployGuard() {
    }

    /**
     * Reads {@code vaultpackage.xml} from a VPK and reports whether it is unordered
     * ({@code step_ordered="false"} on the root element).
     *
     * @param vpkFile the VPK archive
     * @return {@code true} only for an explicitly unordered package; {@code false} for ordered,
     *         unreadable or malformed packages (no guard needed)
     */
    public static boolean isUnorderedPackage(File vpkFile) {
        if (vpkFile == null || !vpkFile.isFile()) {
            return false;
        }
        try (ZipFile zip = new ZipFile(vpkFile)) {
            ZipEntry entry = zip.getEntry(MANIFEST_ENTRY);
            if (entry == null) {
                return false;
            }
            try (InputStream manifestStream = zip.getInputStream(entry)) {
                DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
                factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
                factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
                DocumentBuilder builder = factory.newDocumentBuilder();
                Document document = builder.parse(manifestStream);
                String stepOrdered = document.getDocumentElement().getAttribute("step_ordered");
                return "false".equalsIgnoreCase(stepOrdered.trim());
            }
        } catch (Exception readFailure) {
            logger.warn("Could not read " + MANIFEST_ENTRY + " from " + vpkFile, readFailure);
            return false;
        }
    }

    /**
     * Decides whether a Vault is older than 26R3 from the API versions it supports.
     *
     * @param supportedVersions the versions from Retrieve API Versions, in any order
     * @return {@code true} if the highest version is below v26.3, {@code false} if it is v26.3 or later, empty when
     *         no versions are known (caller must fail open)
     */
    public static Optional<Boolean> isBelowUnorderedSupport(Collection<VaultApiVersion> supportedVersions) {
        if (supportedVersions == null) {
            return Optional.empty();
        }
        return supportedVersions.stream()
                .filter(Objects::nonNull)
                .max(Comparator.naturalOrder())
                .map(highest -> highest.isOlderThan(FIRST_UNORDERED_VERSION));
    }
}
