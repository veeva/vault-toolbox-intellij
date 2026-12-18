package com.veeva.vault.toolbox.core.logs.api;

import com.veeva.vault.toolbox.core.sql.Sqlite;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.ResultSet;
import java.util.List;

import static org.junit.Assert.assertEquals;

/**
 * Tests for {@link ApiUsageLog#importLogFiles(File, List)}, which loads daily API usage logs into the
 * shared {@code api} table that the analysis reads.
 */
public class ApiUsageLogImportTest {

    /** Holds the log files and the database for each test. */
    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();

    /**
     * Writes a daily API usage log with the given number of rows, named the way Vault names them.
     *
     * @param fileName the file name, starting with the Vault ID
     * @param rowCount the number of rows after the header
     * @return the log file
     * @throws Exception if the file cannot be written
     */
    private File writeLog(String fileName, int rowCount) throws Exception {
        StringBuilder content = new StringBuilder("timestamp,endpoint\n");
        for (int row = 0; row < rowCount; row++) {
            content.append("2024-01-01T00:00:0").append(row).append(".000Z,/api/v24.1/objects\n");
        }
        File logFile = temporaryFolder.newFile(fileName);
        Files.write(logFile.toPath(), content.toString().getBytes(StandardCharsets.UTF_8));
        return logFile;
    }

    /**
     * Counts the rows in the shared {@code api} table for one Vault ID.
     *
     * @param databaseFile the database to read
     * @param vaultId      the Vault ID to count
     * @return the number of rows for that Vault
     * @throws Exception if the query fails
     */
    private static int countApiRows(File databaseFile, String vaultId) throws Exception {
        try (Sqlite database = new Sqlite(databaseFile)) {
            ResultSet resultSet = database.query("SELECT COUNT(*) AS total FROM api WHERE vault_id = '" + vaultId + "'");
            resultSet.next();
            return resultSet.getInt("total");
        }
    }

    /**
     * Analyzing the same log twice counts its rows once, because the database persists between runs.
     *
     * @throws Exception if the import cannot run
     */
    @Test
    public void reimportDoesNotDoubleCount() throws Exception {
        File logFile = writeLog("1000-2024-01-01.csv", 3);
        File databaseFile = new File(temporaryFolder.getRoot(), "toolbox.db");
        ApiUsageLog apiUsageLog = new ApiUsageLog();

        apiUsageLog.importLogFiles(databaseFile, List.of(logFile));
        apiUsageLog.importLogFiles(databaseFile, List.of(logFile));

        assertEquals(3, countApiRows(databaseFile, "1000"));
    }

    /**
     * Each file is tagged with the Vault ID from its own name, not the first file's.
     *
     * @throws Exception if the import cannot run
     */
    @Test
    public void eachFileKeepsItsOwnVaultId() throws Exception {
        File firstVaultLog = writeLog("1000-2024-01-01.csv", 2);
        File secondVaultLog = writeLog("2000-2024-01-01.csv", 1);
        File databaseFile = new File(temporaryFolder.getRoot(), "toolbox.db");

        new ApiUsageLog().importLogFiles(databaseFile, List.of(firstVaultLog, secondVaultLog));

        assertEquals(2, countApiRows(databaseFile, "1000"));
        assertEquals(1, countApiRows(databaseFile, "2000"));
    }
}
