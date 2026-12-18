package com.veeva.vault.toolbox.core.sql;

import com.veeva.vault.vapil.api.model.VaultModel;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;

/**
 * Tests for {@link Sqlite}, which imports Vault log rows into a local SQLite database for analysis.
 */
public class SqliteTest {

    /** Holds the database file for each test. */
    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();

    /**
     * Builds a log row with a {@code name} and a {@code message} field.
     *
     * @param name    the value of the name field
     * @param message the value of the message field
     * @return the row
     */
    private static VaultModel row(String name, String message) {
        VaultModel model = new VaultModel();
        model.set("name", name);
        model.set("message", message);
        return model;
    }

    /**
     * Inserts the rows through the batched insert builders, the way the log importers do.
     *
     * @param database the database to insert into
     * @param rows     the rows to insert
     */
    private static void insertRows(Sqlite database, List<VaultModel> rows) {
        database.createTable("logs", rows.get(0).getFieldNames(), true);
        database.startInsertStatement("logs", rows.get(0));
        for (VaultModel model : rows) {
            database.addInsertValues("logs", model);
        }
        database.flushBuilders();
    }

    /**
     * Reads every message in the table, in insertion order.
     *
     * @param database the database to read
     * @return the messages
     * @throws Exception if the query fails
     */
    private static List<String> readMessages(Sqlite database) throws Exception {
        List<String> messages = new ArrayList<>();
        ResultSet resultSet = database.query("SELECT message FROM logs ORDER BY rowid");
        while (resultSet.next()) {
            messages.add(resultSet.getString("message"));
        }
        return messages;
    }

    /**
     * Values containing quotes, or equal to a column name, are stored exactly as given. A double-quoted
     * value used to end early at an inner double quote, failing the whole batch, and a value matching a
     * column name was read as that column.
     *
     * @throws Exception if the database cannot be used
     */
    @Test
    public void storesQuotedValuesVerbatim() throws Exception {
        File databaseFile = temporaryFolder.newFile("toolbox.db");
        List<VaultModel> rows = List.of(
                row("first", "Field \"name__v\" is required"),
                row("second", "It's done"),
                row("third", "name"));

        try (Sqlite database = new Sqlite(databaseFile)) {
            insertRows(database, rows);

            assertEquals(List.of("Field \"name__v\" is required", "It's done", "name"), readMessages(database));
        }
    }

    /**
     * A failed batch is rolled back, so the next batch still commits instead of failing because a
     * transaction is already open.
     *
     * @throws Exception if the database cannot be used
     */
    @Test
    public void batchAfterAFailedBatchStillCommits() throws Exception {
        File databaseFile = temporaryFolder.newFile("toolbox.db");

        try (Sqlite database = new Sqlite(databaseFile)) {
            database.createTable("logs", List.of("name", "message"), true);
            database.startInsertStatement("logs", row("first", "lost with its batch"));
            database.addInsertValues("logs", row("first", "lost with its batch"));
            database.startInsertStatement("missing_table", row("first", "fails"));
            database.addInsertValues("missing_table", row("first", "fails"));
            database.flushBuilders();

            database.startInsertStatement("logs", row("second", "kept"));
            database.addInsertValues("logs", row("second", "kept"));
            database.flushBuilders();
        }

        try (Sqlite reopened = new Sqlite(databaseFile)) {
            assertEquals(List.of("kept"), readMessages(reopened));
        }
    }
}
