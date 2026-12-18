package com.veeva.vault.toolbox.intellij.ui;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBTextField;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.util.ui.JBUI;
import com.veeva.vault.toolbox.core.config.ConfigurationReport;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.awt.*;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Dialog that collects the options for downloading a Vault configuration report: which
 * components to include, an optional modified-since date, component type filters, and the
 * Excel output format.
 */
public class ConfigurationReportDialog extends DialogWrapper {

    private JBCheckBox includeVaultSettingsCb;
    private JBCheckBox includeInactiveComponentsCb;
    private JBCheckBox includeDocBinderTemplatesCb;
    private JBCheckBox suppressEmptyResultsCb;
    private DateTimePickerControl modifiedSincePicker;
    private JBCheckBox enableModifiedSinceCb;
    private JBTextField componentTypesField;
    private ComboBox<String> outputFormatComboBox;

    /**
     * Creates and initializes the configuration report dialog.
     *
     * @param project The current IntelliJ project, or {@code null} when none is open.
     */
    public ConfigurationReportDialog(@Nullable Project project) {
        super(project);
        setTitle("Download Configuration Report");
        init();
    }

    /**
     * Builds the form with the include checkboxes, the modified-since date picker (enabled only
     * when its checkbox is selected), the component types field, and the output format selector.
     *
     * @return The options form panel.
     */
    @Override
    protected @Nullable JComponent createCenterPanel() {
        JPanel panel = new JPanel(new GridBagLayout());
        GridBagConstraints constraints = new GridBagConstraints();
        constraints.insets = JBUI.insets(5);
        constraints.fill = GridBagConstraints.HORIZONTAL;
        constraints.gridx = 0;
        constraints.gridy = 0;
        constraints.weightx = 1.0;

        includeVaultSettingsCb = new JBCheckBox("Include Vault Settings", true);
        includeVaultSettingsCb.setToolTipText("If checked, Vault Settings are included. Enabled by default.");
        panel.add(includeVaultSettingsCb, constraints);

        constraints.gridy++;
        includeInactiveComponentsCb = new JBCheckBox("Include Inactive Components", false);
        includeInactiveComponentsCb.setToolTipText("If checked, inactive components and subcomponents are included in the report.");
        panel.add(includeInactiveComponentsCb, constraints);

        constraints.gridy++;
        includeDocBinderTemplatesCb = new JBCheckBox("Include Doc Binder Templates", true);
        includeDocBinderTemplatesCb.setToolTipText("If checked, document and binder templates are included. Enabled by default.");
        panel.add(includeDocBinderTemplatesCb, constraints);

        constraints.gridy++;
        suppressEmptyResultsCb = new JBCheckBox("Suppress Empty Results", false);
        suppressEmptyResultsCb.setToolTipText("If checked, Vault excludes tabs with only header rows from the report.");
        panel.add(suppressEmptyResultsCb, constraints);

        constraints.gridy++;
        enableModifiedSinceCb = new JBCheckBox("Include Components Modified Since:");
        enableModifiedSinceCb.setToolTipText("Only include components modified since the specified date. Not available for subcomponents.");
        panel.add(enableModifiedSinceCb, constraints);

        constraints.gridy++;
        modifiedSincePicker = new DateTimePickerControl(null, null);
        modifiedSincePicker.setEnabled(false);
        modifiedSincePicker.setTimeVisible(false);
        enableModifiedSinceCb.addActionListener(event -> modifiedSincePicker.setEnabled(enableModifiedSinceCb.isSelected()));
        panel.add(modifiedSincePicker, constraints);

        constraints.gridy++;
        JBLabel componentTypesLabel = new JBLabel("Component Types (comma-separated):");
        componentTypesLabel.setToolTipText("Add a comma-separated list of component types to include (e.g., Doclifecycle,Workflow). If empty, includes all.");
        panel.add(componentTypesLabel, constraints);

        constraints.gridy++;
        componentTypesField = new JBTextField();
        componentTypesField.setToolTipText("Add a comma-separated list of component types to include (e.g., Doclifecycle,Workflow). If empty, includes all.");
        panel.add(componentTypesField, constraints);

        constraints.gridy++;
        JBLabel outputFormatLabel = new JBLabel("Output Format:");
        outputFormatLabel.setToolTipText("Output report as Excel (XSLX) or Excel Macro-Enabled (XLSM). Defaults to Excel Macro-Enabled.");
        panel.add(outputFormatLabel, constraints);

        constraints.gridy++;
        outputFormatComboBox = new ComboBox<>(new String[]{"Excel Macro-Enabled (XLSM)", "Excel (XLSX)"});
        outputFormatComboBox.setToolTipText("Output report as Excel (XSLX) or Excel Macro-Enabled (XLSM). Defaults to Excel Macro-Enabled.");
        panel.add(outputFormatComboBox, constraints);

        return panel;
    }

    /**
     * Builds report options from the current form values. The modified-since date is set only
     * when its checkbox is selected, and component types only when at least one non-blank type
     * is entered.
     *
     * @return The configuration report options selected in the dialog.
     */
    public ConfigurationReport.Options getOptions() {
        ConfigurationReport.Options options = new ConfigurationReport.Options();
        
        options.includeVaultSettings = includeVaultSettingsCb.isSelected();
        options.includeInactiveComponents = includeInactiveComponentsCb.isSelected();
        options.includeDocBinderTemplates = includeDocBinderTemplatesCb.isSelected();
        options.suppressEmptyResults = suppressEmptyResultsCb.isSelected();
        
        if (enableModifiedSinceCb.isSelected()) {
            LocalDateTime modifiedSince = modifiedSincePicker.getSelectedDateTime();
            if (modifiedSince != null) {
                options.includeComponentsModifiedSince = modifiedSince.atZone(ZoneId.systemDefault());
            }
        }
        
        String types = componentTypesField.getText().trim();
        if (!types.isEmpty()) {
            List<String> typeList = Arrays.stream(types.split(","))
                                          .map(String::trim)
                                          .filter(componentType -> !componentType.isEmpty())
                                          .collect(Collectors.toList());
            if (!typeList.isEmpty()) {
                options.componentTypes = typeList;
            }
        }
        
        String format = (String) outputFormatComboBox.getSelectedItem();
        if ("Excel (XLSX)".equals(format)) {
            options.outputFormat = com.veeva.vault.vapil.api.request.ConfigurationMigrationRequest.OutputFormat.EXCEL;
        } else if ("Excel Macro-Enabled (XLSM)".equals(format)) {
            options.outputFormat = com.veeva.vault.vapil.api.request.ConfigurationMigrationRequest.OutputFormat.EXCEL_MACRO_ENABLED;
        }
        
        return options;
    }
}
