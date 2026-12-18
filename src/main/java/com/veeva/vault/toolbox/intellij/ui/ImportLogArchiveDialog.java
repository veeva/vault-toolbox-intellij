package com.veeva.vault.toolbox.intellij.ui;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.ValidationInfo;
import com.intellij.ui.JBColor;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextField;
import com.intellij.ui.table.JBTable;
import com.intellij.util.ui.JBUI;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.io.File;
import java.util.Enumeration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * A dialog that shows a preview of files to be imported and lets the user confirm
 * or modify the Vault ID before importing a log archive.
 */
public class ImportLogArchiveDialog extends DialogWrapper {
    private static final Pattern DATE_PATTERN = Pattern.compile("(\\d{4}-\\d{2}-\\d{2})");
    private static final Pattern SESSION_PATTERN = Pattern.compile("([^.]+)\\.([^.]+)");

    private final File archiveFile;
    private final DeveloperLogsDialog.LogType logType;
    private final File logsDirectory;

    private JBTextField vaultIdField;
    private DefaultTableModel previewModel;
    private JBLabel summaryLabel;

    /**
     * Initializes the import dialog for an archive or single log file.
     *
     * @param project       the project that owns the dialog
     * @param archiveFile   the ZIP archive or single log file to import
     * @param logType       the type of developer log being imported, which decides the destination layout
     * @param logsDirectory the root logs directory used to detect files that would be overwritten
     */
    public ImportLogArchiveDialog(@Nullable Project project, File archiveFile,
                                   DeveloperLogsDialog.LogType logType, File logsDirectory) {
        super(project);
        this.archiveFile = archiveFile;
        this.logType = logType;
        this.logsDirectory = logsDirectory;
        setTitle("Import Log Archive");
        init();
    }

    /**
     * Builds the form with the archive name, a Vault ID field pre-filled from the leading digits
     * of the archive name, a summary line, and a preview table that refreshes as the Vault ID changes.
     *
     * @return the dialog body
     */
    @Nullable
    @Override
    protected JComponent createCenterPanel() {
        JPanel panel = new JPanel(new GridBagLayout());
        GridBagConstraints constraints = new GridBagConstraints();
        constraints.insets = JBUI.insets(5);
        constraints.anchor = GridBagConstraints.WEST;

        constraints.gridx = 0;
        constraints.gridy = 0;
        panel.add(new JBLabel("Archive File:"), constraints);

        constraints.gridx = 1;
        constraints.fill = GridBagConstraints.HORIZONTAL;
        constraints.weightx = 1.0;
        panel.add(new JBLabel(archiveFile.getName()), constraints);

        constraints.gridx = 0;
        constraints.gridy = 1;
        constraints.fill = GridBagConstraints.NONE;
        constraints.weightx = 0.0;
        panel.add(new JBLabel("Vault ID:"), constraints);

        constraints.gridx = 1;
        constraints.fill = GridBagConstraints.HORIZONTAL;
        constraints.weightx = 1.0;
        vaultIdField = new JBTextField();
        Matcher matcher = Pattern.compile("^(\\d+)").matcher(archiveFile.getName());
        if (matcher.find()) {
            vaultIdField.setText(matcher.group(1));
        }
        panel.add(vaultIdField, constraints);

        constraints.gridx = 0;
        constraints.gridy = 2;
        constraints.gridwidth = 2;
        constraints.fill = GridBagConstraints.NONE;
        constraints.weightx = 0.0;
        summaryLabel = new JBLabel(" ");
        panel.add(summaryLabel, constraints);

        previewModel = new DefaultTableModel(new Object[]{"File", "Destination", "Status"}, 0) {
            /** Makes every preview cell read-only. */
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };

        JBTable previewTable = new JBTable(previewModel);
        previewTable.getColumnModel().getColumn(0).setPreferredWidth(220);
        previewTable.getColumnModel().getColumn(1).setPreferredWidth(220);
        previewTable.getColumnModel().getColumn(2).setPreferredWidth(80);
        previewTable.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            /** Colors unselected rows orange when their file would overwrite an existing one. */
            @Override
            public Component getTableCellRendererComponent(JTable table, Object value,
                    boolean isSelected, boolean hasFocus, int row, int column) {
                Component component = super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
                if (!isSelected && "Overwrite".equals(previewModel.getValueAt(row, 2))) {
                    component.setForeground(JBColor.ORANGE);
                } else if (!isSelected) {
                    component.setForeground(table.getForeground());
                }
                return component;
            }
        });

        constraints.gridy = 3;
        constraints.fill = GridBagConstraints.BOTH;
        constraints.weighty = 1.0;
        JBScrollPane scrollPane = new JBScrollPane(previewTable);
        scrollPane.setPreferredSize(new Dimension(520, 220));
        panel.add(scrollPane, constraints);

        vaultIdField.getDocument().addDocumentListener(new DocumentListener() {
            /** Refreshes the preview when text is typed into the Vault ID field. */
            public void insertUpdate(DocumentEvent event) { refreshPreview(); }
            /** Refreshes the preview when text is removed from the Vault ID field. */
            public void removeUpdate(DocumentEvent event) { refreshPreview(); }
            /** Refreshes the preview when the Vault ID field's attributes change. */
            public void changedUpdate(DocumentEvent event) { refreshPreview(); }
        });

        refreshPreview();

        return panel;
    }

    /**
     * Clears and rebuilds the preview table for the current Vault ID, or blanks the summary when
     * no Vault ID is entered.
     */
    private void refreshPreview() {
        previewModel.setRowCount(0);
        String vaultId = vaultIdField != null ? vaultIdField.getText().trim() : "";
        if (vaultId.isEmpty()) {
            summaryLabel.setText(" ");
            return;
        }

        if (archiveFile.getName().toLowerCase().endsWith(".zip")) {
            refreshZipPreview(vaultId);
        } else {
            refreshSingleFilePreview(vaultId);
        }
    }

    /**
     * Lists every file in the ZIP archive with its destination and whether it would overwrite an
     * existing file, then updates the summary.
     *
     * @param vaultId the Vault ID folder the files are imported under
     */
    private void refreshZipPreview(String vaultId) {
        int total = 0, overwrites = 0;
        try (ZipFile zip = new ZipFile(archiveFile)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory()) continue;
                String fileName = new File(entry.getName()).getName();
                String destination = computeRelativeDestination(fileName);
                boolean overwrite = destinationExists(vaultId, destination);
                previewModel.addRow(new Object[]{fileName, destination, overwrite ? "Overwrite" : "New"});
                total++;
                if (overwrite) overwrites++;
            }
        } catch (Exception exception) {
            summaryLabel.setText("Unable to preview archive contents.");
            return;
        }
        setSummaryText(total, overwrites);
    }

    /**
     * Shows the single non-archive log file with its destination and overwrite status.
     *
     * @param vaultId the Vault ID folder the file is imported under
     */
    private void refreshSingleFilePreview(String vaultId) {
        String fileName = archiveFile.getName();
        String destination = computeRelativeDestination(fileName);
        boolean overwrite = destinationExists(vaultId, destination);
        previewModel.addRow(new Object[]{fileName, destination, overwrite ? "Overwrite" : "New"});
        setSummaryText(1, overwrite ? 1 : 0);
    }

    /**
     * Shows how many files will be imported and, when any, how many will be overwritten.
     *
     * @param total      the number of files to import
     * @param overwrites the number of files that already exist at their destination
     */
    private void setSummaryText(int total, int overwrites) {
        if (overwrites > 0) {
            summaryLabel.setText(total + " file(s) to import, " + overwrites + " will be overwritten.");
        } else {
            summaryLabel.setText(total + " file(s) to import.");
        }
    }

    /**
     * Checks whether a file already exists at the destination under the logs directory.
     *
     * @param vaultId     the Vault ID folder the file is imported under
     * @param destination the path relative to the Vault ID folder
     * @return {@code true} if the file exists; {@code false} if it does not or no logs directory is set
     */
    private boolean destinationExists(String vaultId, String destination) {
        if (logsDirectory == null) return false;
        return new File(logsDirectory, getBasePath() + vaultId + "/" + destination).exists();
    }

    /**
     * Returns the logs subfolder for the dialog's log type.
     *
     * @return the subfolder path with a trailing slash, or an empty string for an unknown type
     */
    private String getBasePath() {
        switch (logType) {
            case API_USAGE:  return "api/";
            case SDK_DEBUG:  return "debug/";
            case SDK_PROFILER: return "profiler/";
            case SDK_RUNTIME: return "runtime/";
            default: return "";
        }
    }

    /**
     * Computes where a file lands relative to the Vault ID folder. API usage and runtime logs go
     * into a folder named for the date in the file name; debug and profiler logs go into a
     * {@code sessionName.sessionId} folder parsed from the archive name, with {@code imported} as the
     * session ID when the name has no second part.
     *
     * @param fileName the name of the file being imported
     * @return the destination path relative to the Vault ID folder, or the bare file name when
     *         a dated log has no date in its name
     */
    private String computeRelativeDestination(String fileName) {
        if (logType == DeveloperLogsDialog.LogType.API_USAGE
                || logType == DeveloperLogsDialog.LogType.SDK_RUNTIME) {
            Matcher dateMatcher = DATE_PATTERN.matcher(fileName);
            if (dateMatcher.find()) {
                return dateMatcher.group(1) + "/" + fileName;
            }
        } else {
            String baseName = archiveFile.getName();
            int dot = baseName.lastIndexOf('.');
            if (dot > 0) baseName = baseName.substring(0, dot);
            String sessionName = baseName;
            String sessionId = "imported";
            Matcher sessionMatcher = SESSION_PATTERN.matcher(baseName);
            if (sessionMatcher.find()) {
                sessionName = sessionMatcher.group(1);
                sessionId = sessionMatcher.group(2);
            }
            return sessionName + "." + sessionId + "/" + fileName;
        }
        return fileName;
    }

    /**
     * Requires a Vault ID before the import can start. Vault IDs are numeric, as in the
     * archive names the field is pre-filled from, and the ID becomes a folder name under
     * the logs directory.
     *
     * @return the problem to show, or {@code null} when the Vault ID is valid
     */
    @Override
    protected @Nullable ValidationInfo doValidate() {
        String vaultId = vaultIdField.getText().trim();
        if (vaultId.isEmpty()) {
            return new ValidationInfo("Enter the Vault ID", vaultIdField);
        }
        if (!vaultId.matches("\\d+")) {
            return new ValidationInfo("The Vault ID must be a number", vaultIdField);
        }
        return null;
    }

    /**
     * Returns the Vault ID entered by the user, trimmed of surrounding whitespace.
     *
     * @return the Vault ID
     */
    public String getVaultId() {
        return vaultIdField.getText().trim();
    }
}
