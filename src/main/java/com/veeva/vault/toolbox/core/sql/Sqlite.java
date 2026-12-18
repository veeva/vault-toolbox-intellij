package com.veeva.vault.toolbox.core.sql;

import com.veeva.vault.vapil.api.model.VaultModel;

import java.io.File;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Provides an interface to interact with a SQLite database. Close it when done, so the connection's
 * lock on the database file is released.
 */
public class Sqlite implements AutoCloseable {

    private static final Logger logger = LoggerFactory.getLogger(Sqlite.class);

    private final Integer BATCH_SIZE = 10000;

    private File dbFile = null;
    private Connection conn = null;
    private DatabaseMetaData dbMetadata = null;

    private int numStatements = 0;
    private StringBuilder sqlCachedStatements = new StringBuilder();
    private Map<String, StringBuilder> tableToStatementBuilder = new HashMap<>();
    private Map<String, AtomicInteger> tableToStatementCount = new HashMap<>();

    /**
     * Constructs a new Sqlite instance for the specified database file.
     *
     * @param dbFile the SQLite database file
     */
    public Sqlite(File dbFile) {
        this.dbFile = dbFile;
        try {
            Class.forName("org.sqlite.JDBC");
            conn = DriverManager.getConnection("jdbc:sqlite:" + dbFile.getAbsolutePath());
            dbMetadata = conn.getMetaData();
        } catch (Exception exception) {
            logger.error(exception.getMessage(), exception);
        }
    }

    /**
     * Creates a table with the specified name and fields.
     *
     * @param tableName  the name of the table
     * @param fieldNames the list of field names
     * @param drop       whether to drop the table if it already exists
     */
    public void createTable(String tableName, List<String> fieldNames, boolean drop) {
        StringBuilder sqlBuilder = new StringBuilder("");
        if (drop) {
            sqlBuilder.append("DROP TABLE IF EXISTS ").append(tableName).append(";\n");
            sqlBuilder.append("CREATE TABLE ").append(tableName).append(" (\n");
        } else {
            sqlBuilder.append("CREATE TABLE IF NOT EXISTS ").append(tableName).append(" (\n");
        }

        int fieldCount = 0;
        for (String fieldName : fieldNames) {
            fieldCount++;
            sqlBuilder.append("\t").append(fieldName).append(" TEXT");
            if (fieldCount < fieldNames.size()) {
                sqlBuilder.append(",");
            }
            sqlBuilder.append("\n");
        }
        sqlBuilder.append(");");

        execute(sqlBuilder.toString());
    }

    /**
     * Initializes the statement builder and count for a table.
     *
     * @param table the name of the table
     */
    private void initializeTableMaps(String table) {
        if (!tableToStatementBuilder.containsKey(table)) {
            tableToStatementBuilder.put(table, new StringBuilder());
            tableToStatementCount.put(table, new AtomicInteger(-1));
        }
    }

    /**
     * Starts an insert statement for the given table.
     *
     * @param tableName the name of the table
     * @param data      the VaultModel containing the field names
     * @return the SQL string representing the start of the insert statement
     */
    public String startInsertStatement(String tableName, VaultModel data) {
        initializeTableMaps(tableName);
        StringBuilder sqlBuilder = new StringBuilder("INSERT INTO ").append(tableName).append(" (");
        sqlBuilder.append(String.join(",", data.getFieldNames()));
        sqlBuilder.append(")\nVALUES ");
        addBuildingStatement(tableName, sqlBuilder.toString());
        tableToStatementCount.get(tableName).set(0);
        return sqlBuilder.toString();
    }

    /**
     * Adds values to an insert statement for the given table.
     *
     * @param table the name of the table
     * @param data  the VaultModel containing the values
     * @return the SQL string representing the added values
     */
    public String addInsertValues(String table, VaultModel data) {
        StringBuilder sqlBuilder = new StringBuilder("(");
        int fieldCount = 0;
        for (String fieldName : data.getFieldNames()) {
            fieldCount++;
            sqlBuilder.append(toSqlLiteral(data.get(fieldName)));
            if (fieldCount < data.getFieldNames().size()) {
                sqlBuilder.append(",");
            }
        }
        sqlBuilder.append(")\n");

        addBuildingStatement(table, sqlBuilder.toString());
        return sqlBuilder.toString();
    }

    /**
     * Creates an insert statement using a select query.
     *
     * @param tableName the name of the table
     * @param data      the VaultModel containing the field names and values
     * @return the SQL string representing the insert statement
     */
    public String createInsertStatement(String tableName, VaultModel data) {
        StringBuilder sqlBuilder = new StringBuilder("INSERT INTO ").append(tableName).append(" (");
        sqlBuilder.append(String.join(",", data.getFieldNames()));
        sqlBuilder.append(")\nSELECT ");
        int fieldCount = 0;
        for (String fieldName : data.getFieldNames()) {
            fieldCount++;
            sqlBuilder.append(toSqlLiteral(data.get(fieldName)));
            if (fieldCount < data.getFieldNames().size()) {
                sqlBuilder.append(",");
            }
        }
        sqlBuilder.append(";\n");

        addStatement(sqlBuilder.toString());
        return sqlBuilder.toString();
    }

    /**
     * Adds an SQL string to the building statement for the given table.
     *
     * @param table the name of the table
     * @param sql   the SQL string to add
     */
    public void addBuildingStatement(String table, String sql) {
        AtomicInteger localNumStatements = tableToStatementCount.get(table);
        StringBuilder localBuilder = tableToStatementBuilder.get(table);
        if (localNumStatements.get() > 0) {
            localBuilder.append(",");
        }
        localBuilder.append(sql);
        localNumStatements.incrementAndGet();
    }

    /**
     * Adds an SQL statement to the batch. Executes the batch if the limit is reached.
     *
     * @param sql the SQL statement to add
     */
    public void addStatement(String sql) {
        sqlCachedStatements.append(sql);
        numStatements++;

        if (numStatements == BATCH_SIZE) {
            execute(sqlCachedStatements.toString());
            sqlCachedStatements.setLength(0);
            numStatements = 0;
        }
    }

    /**
     * Flushes and executes the building statements within a transaction.
     */
    public void flushBuilders() {
        try {
            StringBuilder transactionScript = new StringBuilder();
            transactionScript.append("BEGIN TRANSACTION;\n");
            tableToStatementBuilder.values()
                    .stream()
                    .map(builder -> builder.append(";\n").toString())
                    .forEach(statement -> transactionScript.append(statement));
            transactionScript.append("COMMIT;\n");

            if (!runScript(transactionScript.toString())) {
                runScript("ROLLBACK;");
            }

            tableToStatementBuilder
                    .values()
                    .forEach(builder -> builder.setLength(0));
            tableToStatementCount
                    .values()
                    .forEach(counter -> counter.set(0));
        } catch (Exception exception) {
            logger.error(exception.getMessage(), exception);
        }
    }

    /**
     * Flushes and executes the cached statements.
     */
    public void flush() {
        try {
            if (sqlCachedStatements != null && sqlCachedStatements.length() > 0) {
                execute(sqlCachedStatements.toString());
                sqlCachedStatements.setLength(0);
                numStatements = 0;
            }
        } catch (Exception exception) {
            logger.error(exception.getMessage(), exception);
        }
    }

    /**
     * Executes the given SQL query and returns the ResultSet.
     *
     * @param sql the SQL query to execute
     * @return the ResultSet of the query
     */
    public ResultSet query(String sql) {
        try {
            Statement stmt = conn.createStatement();
            return stmt.executeQuery(sql);
        } catch (SQLException exception) {
            logger.error(exception.getMessage(), exception);
            return null;
        }
    }

    /**
     * Executes the given SQL statement.
     *
     * @param sql the SQL statement to execute
     */
    public void execute(String sql) {
        runScript(sql);
    }

    /**
     * Runs the given SQL script and reports whether it ran to the end. SQLite stops a script at its first
     * failing statement, so a {@code false} result can leave an opened transaction behind.
     *
     * @param sql the SQL script to run
     * @return {@code true} if the script ran without error, or there was nothing to run
     */
    private boolean runScript(String sql) {
        if (sql == null || sql.isEmpty()) {
            return true;
        }
        try (Statement statement = conn.createStatement()) {
            statement.executeUpdate(sql);
            return true;
        } catch (SQLException exception) {
            logger.error("Error executing SQL: {}", sql, exception);
            return false;
        }
    }

    /**
     * Writes a value as a single-quoted SQL string literal, doubling any single quotes inside it. A
     * double-quoted value is not a string literal in SQLite: it is read as a column name when one matches,
     * and a double quote inside the value ends it early.
     *
     * @param value the value to write; {@code null} is written as the text {@code null}, as before
     * @return the SQL string literal
     */
    static String toSqlLiteral(Object value) {
        return "'" + String.valueOf(value).replace("'", "''") + "'";
    }

    /**
     * Closes the database connection, releasing the lock SQLite holds on the database file.
     */
    @Override
    public void close() {
        if (conn == null) {
            return;
        }
        try {
            conn.close();
        } catch (SQLException exception) {
            logger.error(exception.getMessage(), exception);
        }
    }

    /**
     * Returns a list of all table names in the database.
     *
     * @return the list of table names
     */
    public List<String> getTableNames() {
        return getTableNames(null);
    }

    /**
     * Returns a list of table names matching the given search string.
     *
     * @param search the string to search for in table names
     * @return the list of matching table names
     */
    public List<String> getTableNames(String search) {
        try {
            StringBuilder sql = new StringBuilder();
            sql.append("SELECT name FROM sqlite_master s where s.type='table'");
            if (search != null && !search.isEmpty()) {
                sql.append(" AND name LIKE '%").append(search).append("%'");
            }

            List<String> tableNames = new ArrayList<>();
            Statement stmt = conn.createStatement();
            ResultSet resultSet = stmt.executeQuery(sql.toString());
            if (resultSet != null) {
                while (resultSet.next()) {
                    String tableName = resultSet.getString("name");
                    tableNames.add(tableName);
                }
            }
            return tableNames;
        } catch (SQLException exception) {
            logger.error(exception.getMessage(), exception);
            return null;
        }
    }

    /**
     * Converts a ResultSet row to a VaultModel.
     *
     * @param resultSet the ResultSet
     * @return the VaultModel representation
     */
    public VaultModel convertToModel(ResultSet resultSet) {
        try {
            VaultModel model = new VaultModel();
            ResultSetMetaData metaData = resultSet.getMetaData();
            for (int i = 1; i <= metaData.getColumnCount(); i++) {
                String fieldName = metaData.getColumnName(i);
                model.set(fieldName, resultSet.getString(fieldName));
            }
            return model;
        } catch (SQLException exception) {
            logger.error(exception.getMessage(), exception);
            return null;
        }
    }

    /**
     * Merges multiple tables into a single target table using UNION.
     *
     * @param sourceTableNames the list of source table names
     * @param targetTable      the name of the target table
     */
    public void mergeTables(List<String> sourceTableNames, String targetTable) {
        try {
            StringBuilder sqlBuilder = new StringBuilder();
            sqlBuilder.append("DROP TABLE IF EXISTS ").append(targetTable).append(";\n");
            sqlBuilder.append("CREATE TABLE ").append(targetTable).append(" AS\n");
            int tableCount = 0;
            for (String sourceTableName : sourceTableNames) {
                tableCount++;
                if (tableCount > 1) {
                    sqlBuilder.append("UNION\n");
                }
                sqlBuilder.append("SELECT * FROM ").append(sourceTableName).append("\n");
            }

            execute(sqlBuilder.toString());
        } catch (Exception exception) {
            logger.error("Error merging tables", exception);
        }
    }
}