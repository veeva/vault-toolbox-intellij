package com.veeva.vault.toolbox.core.logs;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.veeva.vault.toolbox.core.utils.FileIO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Core utility for importing and structuring developer log archives.
 */
public class LogArchiveImporter {
    private static final Logger logger = LoggerFactory.getLogger(LogArchiveImporter.class);
    private static final Pattern DATE_PATTERN = Pattern.compile("(\\d{4}-\\d{2}-\\d{2})");
    private static final Pattern SESSION_PATTERN = Pattern.compile("([^.]+)\\.([^.]+)");

    private static final Set<String> SUPPORTED_EXTENSIONS = Set.of(".csv", ".log", ".txt", ".json");

    /**
     * Peeks into the zip central directory (no extraction) to validate the archive contains
     * supported log files and no unsupported file types.
     *
     * @param archiveFile The zip archive to check.
     * @return null if the archive is valid, or a human-readable error message if not.
     */
    public static String validateLogArchive(File archiveFile) {
        try (java.util.zip.ZipFile zipFile = new java.util.zip.ZipFile(archiveFile)) {
            java.util.Enumeration<? extends java.util.zip.ZipEntry> entries = zipFile.entries();
            boolean hasValidFile = false;
            List<String> unsupportedExtensions = new ArrayList<>();

            while (entries.hasMoreElements()) {
                java.util.zip.ZipEntry entry = entries.nextElement();
                if (entry.isDirectory()) continue;

                String name = entry.getName().toLowerCase();
                int dotIndex = name.lastIndexOf('.');
                String extension = dotIndex >= 0 ? name.substring(dotIndex) : "";

                if (SUPPORTED_EXTENSIONS.contains(extension)) {
                    hasValidFile = true;
                } else if (!extension.isEmpty() && !unsupportedExtensions.contains(extension)) {
                    unsupportedExtensions.add(extension);
                }
            }

            if (!unsupportedExtensions.isEmpty() || !hasValidFile) {
                return "The selected file is not a valid Vault log archive.";
            }
            return null;
        } catch (Exception exception) {
            logger.error("Failed to validate log archive: " + archiveFile.getName(), exception);
            return "The selected file is not a valid Vault log archive.";
        }
    }

    /**
     * Imports the specified zip archive.
     *
     * @param archiveFile     The zip archive to import.
     * @param vaultId         The confirmed Vault ID.
     * @param logType         The type of log being imported ("API_USAGE", "SDK_DEBUG", "SDK_PROFILER", "SDK_RUNTIME").
     * @param targetDirectory The base target directory for this log type (e.g., toolbox/logs/api/{vaultId}).
     * @return true if successful, false otherwise.
     */
    public boolean importArchive(File archiveFile, String vaultId, String logType, File targetDirectory) {
        try {
            FileIO.makeDirectories(targetDirectory);
            ObjectMapper mapper = new ObjectMapper();
            String archiveName = archiveFile.getName().toLowerCase();
            if (archiveName.endsWith(".zip")) {
                return importZip(archiveFile, logType, targetDirectory, mapper);
            } else {
                return processFile(archiveFile, archiveFile, logType, targetDirectory, mapper);
            }
        } catch (Exception exception) {
            logger.error("Error importing log archive", exception);
            return false;
        }
    }

    /**
     * Extracts the zip archive into a temporary directory, imports every extracted file (including files in
     * nested folders) with {@link #processFile}, and deletes the temporary directory afterwards.
     *
     * @param archiveFile     The zip archive to extract.
     * @param logType         The type of log being imported.
     * @param targetDirectory The base target directory for this log type.
     * @param mapper          The JSON mapper used to write the metadata files.
     * @return true if at least one extracted file was imported, false otherwise.
     */
    private boolean importZip(File archiveFile, String logType, File targetDirectory, ObjectMapper mapper) {
        File tempDir = null;
        try {
            tempDir = Files.createTempDirectory("vault-toolbox-import-").toFile();
            FileIO.unzipFiles(archiveFile, tempDir);

            File[] extracted = tempDir.listFiles();
            if (extracted == null || extracted.length == 0) {
                logger.warn("No files found in archive: " + archiveFile.getName());
                return false;
            }

            boolean anyProcessed = false;
            for (File file : extracted) {
                if (file.isDirectory()) {
                    List<File> nestedFiles = FileIO.getFiles(file, "");
                    if (nestedFiles != null) {
                        for (File nested : nestedFiles) {
                            if (!nested.isDirectory() && processFile(nested, archiveFile, logType, targetDirectory, mapper)) {
                                anyProcessed = true;
                            }
                        }
                    }
                } else if (processFile(file, archiveFile, logType, targetDirectory, mapper)) {
                    anyProcessed = true;
                }
            }
            return anyProcessed;
        } catch (Exception exception) {
            logger.error("Error extracting zip archive", exception);
            return false;
        } finally {
            if (tempDir != null) {
                try {
                    org.apache.commons.io.FileUtils.deleteDirectory(tempDir);
                } catch (Exception deleteFailure) {
                    logger.error("Failed to delete temp dir", deleteFailure);
                }
            }
        }
    }

    /**
     * Copies one log file into the target directory structure and writes its JSON metadata file. API usage and
     * SDK runtime logs go into a folder named after the date found in the file name, with a metadata file holding
     * the date, MD5 checksum and file name. SDK debug and profiler logs go into a session folder derived from the
     * archive name ({@code name.id}), with a metadata file holding the session ID and name.
     *
     * @param file            The log file to import.
     * @param archiveFile     The archive the file came from, used to derive the session folder for SDK debug and profiler logs.
     * @param logType         The type of log being imported.
     * @param targetDirectory The base target directory for this log type.
     * @param mapper          The JSON mapper used to write the metadata file.
     * @return true if the file was imported, false if the log type is unknown or the file name has no date.
     * @throws Exception if the file cannot be copied or the metadata file cannot be written.
     */
    private boolean processFile(File file, File archiveFile, String logType, File targetDirectory, ObjectMapper mapper) throws Exception {
        String fileName = file.getName();

        if ("API_USAGE".equals(logType) || "SDK_RUNTIME".equals(logType)) {
            Matcher dateMatcher = DATE_PATTERN.matcher(fileName);
            if (dateMatcher.find()) {
                String dateStr = dateMatcher.group(1);
                File dateDir = new File(targetDirectory, dateStr);
                FileIO.makeDirectories(dateDir);

                File destFile = new File(dateDir, fileName);
                Files.copy(file.toPath(), destFile.toPath(), StandardCopyOption.REPLACE_EXISTING);

                String md5 = calculateMd5(destFile);
                ObjectNode jsonNode = mapper.createObjectNode();
                jsonNode.put("log_date", dateStr);
                jsonNode.put("md5checksum", md5);
                jsonNode.put("fileName", fileName);

                File jsonFile = new File(dateDir, fileName.substring(0, fileName.lastIndexOf('.')) + ".json");
                FileIO.writeFileContent(jsonFile, jsonNode.toPrettyString().getBytes());
                return true;
            }
        } else if ("SDK_DEBUG".equals(logType) || "SDK_PROFILER".equals(logType)) {
            String baseName = archiveFile.getName();
            int dotIndex = baseName.lastIndexOf('.');
            if (dotIndex > 0) {
                baseName = baseName.substring(0, dotIndex);
            }

            String sessionName = baseName;
            String sessionId = "imported";

            Matcher sessionMatcher = SESSION_PATTERN.matcher(baseName);
            if (sessionMatcher.find()) {
                sessionName = sessionMatcher.group(1);
                sessionId = sessionMatcher.group(2);
            }

            File sessionDir = new File(targetDirectory, sessionName + "." + sessionId);
            FileIO.makeDirectories(sessionDir);

            File destFile = new File(sessionDir, fileName);
            Files.copy(file.toPath(), destFile.toPath(), StandardCopyOption.REPLACE_EXISTING);

            File jsonFile = new File(sessionDir, sessionName + "." + sessionId + ".json");
            if (!jsonFile.exists()) {
                ObjectNode jsonNode = mapper.createObjectNode();
                jsonNode.put("id", sessionId);
                jsonNode.put("name", sessionName);
                FileIO.writeFileContent(jsonFile, jsonNode.toPrettyString().getBytes());
            }
            return true;
        }
        return false;
    }

    /**
     * Calculates the MD5 checksum of a file's contents.
     *
     * @param file The file to hash.
     * @return the checksum as a lowercase hexadecimal string, or an empty string if the file cannot be read.
     */
    private String calculateMd5(File file) {
        try {
            MessageDigest messageDigest = MessageDigest.getInstance("MD5");
            messageDigest.update(Files.readAllBytes(file.toPath()));
            byte[] digest = messageDigest.digest();
            StringBuilder hexBuilder = new StringBuilder();
            for (byte digestByte : digest) {
                hexBuilder.append(String.format("%02x", digestByte));
            }
            return hexBuilder.toString();
        } catch (Exception exception) {
            logger.error("Failed to calculate MD5", exception);
            return "";
        }
    }
}
