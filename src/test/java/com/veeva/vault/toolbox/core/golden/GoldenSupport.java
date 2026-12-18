package com.veeva.vault.toolbox.core.golden;

import org.apache.commons.io.FileUtils;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

/**
 * Shared support for characterization ("golden") tests that lock in the
 * exact output of {@code VaultPackage} building/packing against today's
 * (pre-Unordered-VPK) code.
 *
 * <h2>Recording goldens</h2>
 * Run {@code ../gradlew -p . test -Dgolden.update=true --console=plain} from
 * the {@code zoanthid} worktree. This re-runs every golden test and
 * overwrites {@code src/test/resources/golden/<case>/} with whatever the
 * current code produces, instead of asserting against it. Only do this
 * deliberately — it is how the golden is defined.
 *
 * <h2>Why entry bytes, not raw zip bytes</h2>
 * {@link com.veeva.vault.toolbox.core.utils.FileIO#zipFiles} writes its
 * archive through the JDK's {@code jar:} {@code FileSystem} without
 * {@code COPY_ATTRIBUTES}, so each zip entry gets a last-modified timestamp
 * of "now" at pack time. Comparing raw {@code .vpk} bytes would therefore
 * fail on every run even when nothing changed. Instead this class extracts
 * every entry and compares (a) the sorted set of entry names and (b) the
 * decompressed bytes of each entry, which are fully deterministic for a
 * fixed fixture.
 *
 * <h2>Why sorted names, not archive order</h2>
 * The archive order observed today falls out of {@code FileIO.getFiles}
 * sorting absolute file paths before {@code zipFiles} writes them — an
 * implementation detail of directory traversal, not a documented contract.
 * Sorting entry names before comparing keeps the golden focused on "did the
 * same files end up in the archive, byte-for-byte" rather than on an
 * incidental write order that could shift for reasons unrelated to the
 * Unordered-VPK change (for example a JDK zip provider upgrade).
 */
public final class GoldenSupport {

    /** When {@code true} (via {@code -Dgolden.update=true}), (re)record goldens instead of asserting them. */
    public static final boolean UPDATE = Boolean.getBoolean("golden.update");

    /** Directory holding the checked-in fixture projects, relative to the project root. */
    private static final String FIXTURES_ROOT = "src/test/resources/fixtures/";

    /** Directory holding the recorded goldens, one subdirectory per case, relative to the project root. */
    private static final String GOLDEN_ROOT = "src/test/resources/golden/";

    /** Not instantiable: this class only has static helpers. */
    private GoldenSupport() {
    }

    /**
     * Copies the fixture directory {@code src/test/resources/fixtures/<fixtureName>}
     * into {@code destination} (a fresh JUnit {@code TemporaryFolder} subfolder),
     * so tests never write into the checked-in fixture tree.
     *
     * @param fixtureName name of the fixture directory under {@code src/test/resources/fixtures/}
     * @param destination directory to copy the fixture into
     * @throws IOException if the copy fails
     * @throws IllegalStateException if the fixture directory does not exist
     */
    public static void copyFixture(String fixtureName, File destination) throws IOException {
        File source = new File(FIXTURES_ROOT + fixtureName);
        if (!source.isDirectory()) {
            throw new IllegalStateException("Fixture directory not found: " + source.getAbsolutePath());
        }
        FileUtils.copyDirectory(source, destination);
    }

    /**
     * Extracts every non-directory entry of {@code zipFile} into a map keyed
     * by entry name (using {@code /} separators, as stored in the zip), sorted
     * by name.
     *
     * @param zipFile archive to read
     * @return decompressed bytes of each file entry, keyed and sorted by entry name
     * @throws IOException if the archive cannot be read
     */
    public static SortedMap<String, byte[]> readZipEntries(File zipFile) throws IOException {
        SortedMap<String, byte[]> entries = new TreeMap<>();
        try (ZipFile zip = new ZipFile(zipFile)) {
            Enumeration<? extends ZipEntry> zipEntries = zip.entries();
            while (zipEntries.hasMoreElements()) {
                ZipEntry entry = zipEntries.nextElement();
                if (entry.isDirectory()) {
                    continue;
                }
                try (InputStream entryStream = zip.getInputStream(entry)) {
                    entries.put(entry.getName(), entryStream.readAllBytes());
                }
            }
        }
        return entries;
    }

    /**
     * Either records {@code actual} as the golden for {@code caseName} (when
     * {@code -Dgolden.update=true}), or asserts that {@code actual} matches
     * the previously recorded golden exactly: the same sorted entry names,
     * and byte-identical content for every entry.
     *
     * @param caseName name of the golden directory under {@code src/test/resources/golden/}
     * @param actual entries produced by the code under test, as returned by {@link #readZipEntries}
     * @throws IOException if the golden cannot be read or written
     */
    public static void assertMatchesGolden(String caseName, SortedMap<String, byte[]> actual) throws IOException {
        File goldenDirectory = new File(GOLDEN_ROOT + caseName);
        if (UPDATE) {
            record(goldenDirectory, actual);
            return;
        }

        if (!goldenDirectory.isDirectory()) {
            fail("No golden recorded for '" + caseName + "'. Record it first with: "
                    + "../gradlew -p . test -Dgolden.update=true --console=plain "
                    + "(expected directory: " + goldenDirectory.getAbsolutePath() + ")");
        }

        List<String> expectedNames = Files.readAllLines(new File(goldenDirectory, "entries.txt").toPath(), StandardCharsets.UTF_8);
        List<String> actualNames = new ArrayList<>(actual.keySet());
        assertEquals("Zip entry names differ for golden case '" + caseName + "'. "
                        + "If this is an intentional change, re-record with -Dgolden.update=true.",
                expectedNames, actualNames);

        File rawDirectory = new File(goldenDirectory, "raw");
        for (String name : expectedNames) {
            File rawFile = new File(rawDirectory, name);
            byte[] expectedBytes = FileUtils.readFileToByteArray(rawFile);
            byte[] actualBytes = actual.get(name);
            assertArrayEquals("Entry bytes differ for '" + name + "' in golden case '" + caseName + "'. "
                            + "If this is an intentional change, re-record with -Dgolden.update=true.",
                    expectedBytes, actualBytes);
        }
    }

    /**
     * Replaces the golden in {@code goldenDirectory} with {@code actual}: the sorted entry names go to
     * {@code entries.txt}, one per line, and each entry's bytes go under {@code raw/}.
     *
     * @param goldenDirectory golden directory for one case; deleted and recreated
     * @param actual entries to record, keyed and sorted by entry name
     * @throws IOException if the golden cannot be written
     */
    private static void record(File goldenDirectory, SortedMap<String, byte[]> actual) throws IOException {
        FileUtils.deleteQuietly(goldenDirectory);
        File rawDirectory = new File(goldenDirectory, "raw");
        FileUtils.forceMkdir(rawDirectory);

        List<String> names = new ArrayList<>(actual.keySet());
        String entriesContent = String.join("\n", names) + (names.isEmpty() ? "" : "\n");
        Files.write(new File(goldenDirectory, "entries.txt").toPath(), entriesContent.getBytes(StandardCharsets.UTF_8));

        for (Map.Entry<String, byte[]> entry : actual.entrySet()) {
            File target = new File(rawDirectory, entry.getKey());
            FileUtils.writeByteArrayToFile(target, entry.getValue());
        }
    }
}
