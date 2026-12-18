package com.veeva.vault.toolbox.intellij.ui;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.dataformat.xml.XmlMapper;
import com.intellij.icons.AllIcons;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.veeva.vault.toolbox.core.models.CsvDataStep;
import com.veeva.vault.toolbox.core.models.CsvManifest;
import com.veeva.vault.toolbox.core.utils.Checksum;
import com.veeva.vault.toolbox.core.utils.FileIO;
import com.veeva.vault.toolbox.intellij.project.ToolboxProject;
import org.apache.commons.io.FileUtils;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.*;
import java.awt.*;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Dialog for editing the data manifest (XML) associated with a CSV component.
 * Allows configuration of data type, action, target object, and other deployment parameters.
 */
public class CsvDataEditorDialog extends DialogWrapper {
    private static final Logger logger = LoggerFactory.getLogger(CsvDataEditorDialog.class);

    private final ToolboxProject toolboxProject;
    private final File csvFile;
    private final File xmlFile;
    private CsvManifest csvManifest;

    private JTextField labelField;
    private JCheckBox stepRequiredCheckbox;
    private JTextField checksumField;
    private JTextField objectField;
    private JTextField idParamField;
    private JComboBox<String> dataTypeField;
    private JComboBox<String> actionField;
    private JCheckBox recordMigrationModeCheckbox;
    private JTextField recordCountField;
    private JButton objectSearchButton;
    private JButton idParamSearchButton;

    /**
     * Initializes the CSV data editor dialog.
     *
     * @param toolboxProject The toolbox project context.
     * @param csvFile        The source CSV file.
     */
    public CsvDataEditorDialog(ToolboxProject toolboxProject, File csvFile) {
        super(toolboxProject.getProject());
        this.toolboxProject = toolboxProject;
        this.csvFile = csvFile;
        String xmlPath = csvFile.getAbsolutePath().substring(0, csvFile.getAbsolutePath().lastIndexOf(".")) + ".xml";
        this.xmlFile = new File(xmlPath);
        
        loadManifest();
        validateDataMatch();
        init();
        setTitle("CSV Data Editor: " + csvFile.getName());
    }

    /**
     * Validates that the manifest metadata matches the current physical state of the CSV file.
     * Prompts the user to update if a mismatch is detected.
     */
    private void validateDataMatch() {
        if (xmlFile.exists() && csvFile.exists()) {
            String calculatedMd5 = Checksum.getMd5(csvFile);
            int calculatedRowCount = FileIO.getCsvRowCount(csvFile) - 1;

            String manifestMd5 = csvManifest.getChecksum();
            Integer manifestRowCount = csvManifest.getCsvDataStep().getRecordCount();

            if (!calculatedMd5.equals(manifestMd5) || (manifestRowCount != null && !manifestRowCount.equals(calculatedRowCount))) {
                int exitCode = Messages.showYesNoDialog(
                        toolboxProject.getProject(),
                        "The data manifest does not match the CSV data. Do you want to update the manifest with the current data values?",
                        "Data Mismatch",
                        Messages.getQuestionIcon()
                );

                if (exitCode == Messages.YES) {
                    csvManifest.setChecksum(calculatedMd5);
                    csvManifest.getCsvDataStep().setRecordCount(calculatedRowCount);
                }
            }
        }
    }

    /**
     * Loads the manifest from the XML file or creates a default one if it does not exist.
     * Adds an empty data step when the XML has none, so the data match check and the form
     * can read and update it. When the XML exists but can't be read, the form starts from the
     * defaults and the user is warned that saving will replace the file.
     */
    private void loadManifest() {
        if (xmlFile.exists()) {
            try {
                String xmlContent = new String(Files.readAllBytes(xmlFile.toPath()), StandardCharsets.UTF_8);
                ObjectMapper objectMapper = new XmlMapper();
                csvManifest = objectMapper.readValue(xmlContent, CsvManifest.class);
            } catch (Exception readFailure) {
                logger.warn("Could not read the data manifest " + xmlFile.getAbsolutePath(), readFailure);
                Messages.showWarningDialog(toolboxProject.getProject(),
                        "Couldn't read " + xmlFile.getName() + ": " + readFailure.getMessage()
                                + "\nThe editor starts from default values. Saving replaces the file.",
                        "Data Manifest Unreadable");
            }
        }
        
        if (csvManifest == null) {
            csvManifest = new CsvManifest();
            csvManifest.setLabel(csvFile.getName());
            csvManifest.setCsvDataStep(new CsvDataStep());
            
            if (csvFile.exists()) {
                csvManifest.setChecksum(Checksum.getMd5(csvFile));
                csvManifest.getCsvDataStep().setRecordCount(FileIO.getCsvRowCount(csvFile) - 1);
            }
        }

        if (csvManifest.getCsvDataStep() == null) {
            csvManifest.setCsvDataStep(new CsvDataStep());
        }
    }

    /**
     * Builds the manifest form: label and step-required settings, the data step's type, action,
     * object, ID parameter and record migration mode, and the read-only checksum and record count.
     * Choosing the Groups data type fills in the Groups object and {@code name__v} ID parameter.
     *
     * @return the form panel
     */
    @Override
    protected @Nullable JComponent createCenterPanel() {
        JPanel panel = new JPanel(new GridBagLayout());
        GridBagConstraints constraints = new GridBagConstraints();
        constraints.fill = GridBagConstraints.HORIZONTAL;
        constraints.insets = new Insets(5, 5, 5, 5);

        int row = 0;

        constraints.gridx = 0; constraints.gridy = row;
        panel.add(new JLabel("Label:"), constraints);
        constraints.gridx = 1;
        labelField = new JTextField(csvManifest.getLabel());
        panel.add(labelField, constraints);
        row++;

        constraints.gridx = 0; constraints.gridy = row;
        panel.add(new JLabel("Step Required:"), constraints);
        constraints.gridx = 1;
        stepRequiredCheckbox = new JCheckBox("", csvManifest.getStepRequired() != null && csvManifest.getStepRequired());
        panel.add(stepRequiredCheckbox, constraints);
        row++;

        constraints.gridx = 0; constraints.gridy = row; constraints.gridwidth = 2;
        panel.add(new JSeparator(JSeparator.HORIZONTAL), constraints);
        row++;
        constraints.gridwidth = 1;

        CsvDataStep dataStep = csvManifest.getCsvDataStep();
        if (dataStep == null) {
            dataStep = new CsvDataStep();
            csvManifest.setCsvDataStep(dataStep);
        }

        constraints.gridx = 0; constraints.gridy = row;
        panel.add(new JLabel("Data Type:"), constraints);
        constraints.gridx = 1;
        dataTypeField = new JComboBox<>(new String[]{"", "Object", "Groups"});
        dataTypeField.setSelectedItem(csvManifest.getCsvDataStep().getDataType() != null ? csvManifest.getCsvDataStep().getDataType() : "");
        dataTypeField.addActionListener(event -> {
            String selectedType = (String) dataTypeField.getSelectedItem();
            if ("Groups".equals(selectedType)) {
                objectField.setText("Groups");
                idParamField.setText("name__v");
            } else {
                objectField.setText("");
                idParamField.setText("");
            }
            updateFieldState();
        });
        panel.add(dataTypeField, constraints);
        row++;

        constraints.gridx = 0; constraints.gridy = row;
        panel.add(new JLabel("Action:"), constraints);
        constraints.gridx = 1;
        actionField = new JComboBox<>(new String[]{"Create", "Delete", "Update", "Upsert"});
        actionField.setSelectedItem(csvManifest.getCsvDataStep().getAction());
        panel.add(actionField, constraints);
        row++;

        constraints.gridx = 0; constraints.gridy = row;
        panel.add(new JLabel("Object:"), constraints);
        constraints.gridx = 1;
        JPanel objectPanel = new JPanel(new BorderLayout(5, 0));
        objectField = new JTextField(csvManifest.getCsvDataStep().getObject());
        objectPanel.add(objectField, BorderLayout.CENTER);
        objectSearchButton = new JButton(AllIcons.Actions.Search);
        objectSearchButton.setPreferredSize(new Dimension(30, 25));
        objectSearchButton.addActionListener(event -> findObject());
        objectPanel.add(objectSearchButton, BorderLayout.EAST);
        panel.add(objectPanel, constraints);
        row++;

        constraints.gridx = 0; constraints.gridy = row;
        panel.add(new JLabel("ID Param:"), constraints);
        constraints.gridx = 1;
        JPanel idParamPanel = new JPanel(new BorderLayout(5, 0));
        idParamField = new JTextField(csvManifest.getCsvDataStep().getIdParam());
        idParamPanel.add(idParamField, BorderLayout.CENTER);
        idParamSearchButton = new JButton(AllIcons.Actions.Search);
        idParamSearchButton.setPreferredSize(new Dimension(30, 25));
        idParamSearchButton.addActionListener(event -> findField());
        idParamPanel.add(idParamSearchButton, BorderLayout.EAST);
        panel.add(idParamPanel, constraints);
        row++;

        updateFieldState();

        constraints.gridx = 0; constraints.gridy = row;
        panel.add(new JLabel("Record Migration Mode:"), constraints);
        constraints.gridx = 1;
        recordMigrationModeCheckbox = new JCheckBox("", csvManifest.getCsvDataStep().getRecordMigrationMode() != null && csvManifest.getCsvDataStep().getRecordMigrationMode());
        panel.add(recordMigrationModeCheckbox, constraints);
        row++;

        constraints.gridx = 0; constraints.gridy = row; constraints.gridwidth = 2;
        panel.add(new JSeparator(JSeparator.HORIZONTAL), constraints);
        row++;
        constraints.gridwidth = 1;

        constraints.gridx = 0; constraints.gridy = row;
        panel.add(new JLabel("Checksum:"), constraints);
        constraints.gridx = 1;
        checksumField = new JTextField(csvManifest.getChecksum());
        checksumField.setEditable(false);
        panel.add(checksumField, constraints);
        row++;

        constraints.gridx = 0; constraints.gridy = row;
        panel.add(new JLabel("Record Count:"), constraints);
        constraints.gridx = 1;
        recordCountField = new JTextField(dataStep.getRecordCount() != null ? dataStep.getRecordCount().toString() : "");
        recordCountField.setEditable(false);
        panel.add(recordCountField, constraints);

        return panel;
    }

    /**
     * Recalculates the checksum and record count, writes the manifest to the XML file, and closes
     * the dialog.
     */
    @Override
    protected void doOKAction() {
        calculateMetadata();
        saveManifest();
        super.doOKAction();
    }

    /**
     * Opens the object selection dialog to populate the object field.
     */
    private void findObject() {
        FindComponentDialog dialog = new FindComponentDialog(toolboxProject, "Object", null, objectField.getText());
        if (dialog.showAndGet()) {
            objectField.setText(dialog.getSelectedValue());
        }
    }

    /**
     * Opens the field selection dialog for the current object to populate the ID parameter field.
     */
    private void findField() {
        String objectName = objectField.getText();
        if (objectName == null || objectName.isEmpty()) {
            Messages.showErrorDialog(toolboxProject.getProject(), "Select an object first.", "Find Field");
            return;
        }
        FindComponentDialog dialog = new FindComponentDialog(toolboxProject, "Field", objectName, idParamField.getText());
        if (dialog.showAndGet()) {
            idParamField.setText(dialog.getSelectedValue());
        }
    }

    /**
     * Updates the interactive state and defaults of the object and ID parameter fields based on the selected data type.
     */
    private void updateFieldState() {
        String selectedType = (String) dataTypeField.getSelectedItem();
        boolean isObject = "Object".equals(selectedType);
        boolean isGroups = "Groups".equals(selectedType);
        
        if (isObject) {
            objectField.setEditable(true);
            idParamField.setEditable(true);
            if (objectSearchButton != null) objectSearchButton.setVisible(true);
            if (idParamSearchButton != null) idParamSearchButton.setVisible(true);
        } else {
            objectField.setEditable(false);
            idParamField.setEditable(false);
            if (objectSearchButton != null) objectSearchButton.setVisible(false);
            if (idParamSearchButton != null) idParamSearchButton.setVisible(false);
            
            if (isGroups) {
                objectField.setText("Groups");
                idParamField.setText("name__v");
            }
        }
    }

    /**
     * Recalculates the checksum and record count for the CSV file and updates the manifest.
     */
    private void calculateMetadata() {
        if (csvFile.exists()) {
            String md5 = Checksum.getMd5(csvFile);
            csvManifest.setChecksum(md5);
            checksumField.setText(md5);

            int rowCount = FileIO.getCsvRowCount(csvFile) - 1;
            csvManifest.getCsvDataStep().setRecordCount(rowCount);
            recordCountField.setText(String.valueOf(rowCount));
        }
    }

    /**
     * Saves the current manifest configuration to the XML file.
     */
    private void saveManifest() {
        csvManifest.setLabel(labelField.getText());
        csvManifest.setStepRequired(stepRequiredCheckbox.isSelected());

        CsvDataStep dataStep = csvManifest.getCsvDataStep();
        dataStep.setObject(objectField.getText());
        dataStep.setIdParam(idParamField.getText());
        dataStep.setDataType((String) dataTypeField.getSelectedItem());
        dataStep.setAction((String) actionField.getSelectedItem());
        dataStep.setRecordMigrationMode(recordMigrationModeCheckbox.isSelected());
        
        try {
			XmlMapper xmlMapper = new XmlMapper();
			xmlMapper.enable(SerializationFeature.INDENT_OUTPUT);
			String xml = xmlMapper.writeValueAsString(csvManifest);
			FileUtils.writeStringToFile(new File(xmlFile.getAbsolutePath()), xml,"UTF-8");
            
            LocalFileSystem.getInstance().refreshAndFindFileByIoFile(xmlFile);
        } catch (Exception saveFailure) {
            logger.warn("Could not save the data manifest " + xmlFile.getAbsolutePath(), saveFailure);
            Messages.showErrorDialog(toolboxProject.getProject(), "Couldn't save the data manifest: " + FailureText.of(saveFailure), "CSV Data Editor");
        }
    }

    /**
     * Shows the OK and Cancel buttons.
     *
     * @return the dialog actions
     */
    @NotNull
    @Override
    protected Action[] createActions() {
        super.createDefaultActions();
        return new Action[] { getOKAction(), getCancelAction() };
    }
}
