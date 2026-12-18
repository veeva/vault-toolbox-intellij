package com.veeva.vault.toolbox.core.config;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.*;

/** Tests the {@code vaultpackage.xml} manifest written for the Ordered and Unordered package formats. */
public class VaultPackageManifestXmlTest {

    /** Scratch directory that receives the generated manifest files. */
    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();

    /**
     * Creates a package with a name, source Vault, author, summary and description set.
     *
     * @return a package ready to write its manifest; it has no Vault client
     */
    private VaultPackage newPackage() {
        VaultPackage vaultPackage = new VaultPackage(null);
        vaultPackage.setName("PKG");
        vaultPackage.setSource(new VaultPackage.Source());
        vaultPackage.getSource().setVault(1);
        vaultPackage.getSource().setAuthor("author");
        vaultPackage.setSummary("summary");
        vaultPackage.setDescription("description");
        return vaultPackage;
    }

    /**
     * An Ordered manifest uses the {@code VaultPackage} root element and has no {@code step_ordered} attribute.
     *
     * @throws Exception if the manifest cannot be written or read
     */
    @Test
    public void orderedManifestHasNoStepOrderedAttribute() throws Exception {
        File xml = newPackage().createXmlFile(temporaryFolder.newFolder("ordered"));
        String content = Files.readString(xml.toPath(), StandardCharsets.UTF_8);

        assertFalse(content.contains("step_ordered"));
        assertTrue(content.startsWith("<VaultPackage xmlns=\"https://veevavault.com/\">"));
    }

    /**
     * An Unordered manifest uses the lowercase {@code vaultpackage} root with {@code step_ordered="false"}
     * and still carries the package name and author.
     *
     * @throws Exception if the manifest cannot be written or read
     */
    @Test
    public void unorderedManifestUsesLowercaseRootAndStepOrderedFalse() throws Exception {
        File xml = newPackage().createUnorderedXmlFile(temporaryFolder.newFolder("unordered"));
        String content = Files.readString(xml.toPath(), StandardCharsets.UTF_8);

        assertTrue(content, content.startsWith(
                "<vaultpackage xmlns=\"https://veevavault.com/\" step_ordered=\"false\">"));
        assertTrue(content.trim().endsWith("</vaultpackage>"));
        assertTrue(content.contains("<name>PKG</name>"));
        assertTrue(content.contains("<author>author</author>"));
    }
}
