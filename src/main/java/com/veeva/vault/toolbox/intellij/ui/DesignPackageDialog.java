package com.veeva.vault.toolbox.intellij.ui;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.fileChooser.FileChooserDescriptor;
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.ui.TextFieldWithBrowseButton;
import com.intellij.openapi.ui.ValidationInfo;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VfsUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.components.JBPanel;
import com.intellij.ui.components.JBTabbedPane;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.FormBuilder;
import com.veeva.vault.toolbox.core.config.VaultPackage;
import com.veeva.vault.toolbox.core.models.VpkBuildManifest;
import com.veeva.vault.toolbox.intellij.project.ToolboxProject;
import com.veeva.vault.toolbox.intellij.services.Sdk;
import com.veeva.vault.toolbox.intellij.settings.AppSettings;
import com.intellij.openapi.ui.ComboBox;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.io.File;
import java.util.List;

/**
 * Dialog for designing and configuring a Vault VPK package.
 * Allows managing package details, Java SDK inclusion, MDL components, and Web SDK distributions.
 */
public class DesignPackageDialog extends DialogWrapper {
    private static final Logger logger = LoggerFactory.getLogger(DesignPackageDialog.class);
    private static final String DEFAULT_JAVA_PATH = "/src/main/java/com/veeva/vault/custom";

    /** The associated toolbox project. */
    private final ToolboxProject toolboxProject;
    
    /** The manifest file for the package. */
    private File manifestFile;
    
    /** The build manifest model. */
    private VpkBuildManifest buildManifest = null;

    /** {@code true} when the manifest file exists but could not be parsed; saving is then turned off. */
    private boolean manifestUnreadable;

    /** The main panel of the dialog. */
    private final JBPanel<?> mainPanel = new JBPanel<>(new BorderLayout());
    
    /** The panel for the details tab. */
    private JPanel detailsTab;
    
    /** The panel for the Java SDK tab. */
    private JPanel javaSdkTab;
    
    /** The panel for the components tab. */
    private final JBPanel<?> componentsTab = new JBPanel<>(new BorderLayout());
    
    /** The panel for the Web SDK tab. */
    private final JBPanel<?> webSdkTab = new JBPanel<>(new BorderLayout());

    /** Text field for the package name. */
    private final JBTextField nameField = new JBTextField();
    
    /** Text field for the package author. */
    private final JBTextField authorField = new JBTextField();
    
    /** Text field for the package summary. */
    private final JBTextField summaryField = new JBTextField();
    
    /** Text field for the package description. */
    private final JBTextField descriptionField = new JBTextField();

    /** Checkbox indicating if the Java SDK should be included. */
    private final JCheckBox includeSdkCheckBox = new JCheckBox();
    
    /** Field for selecting the Java SDK path. */
    private final TextFieldWithBrowseButton sdkPathField = new TextFieldWithBrowseButton();
    
    /** Dropdown for selecting deployment options. */
    private final ComboBox<VaultPackage.JavaSdk.DeploymentOption> deploymentOptionCombo = new ComboBox<>();

    /** Dropdown for selecting the package layout format (Unordered/Ordered). */
    private final ComboBox<VpkBuildManifest.Format> packageFormatCombo = new ComboBox<>();

    /** The panel managing the package's components, data, and settings tree. */
    private ComponentTreePanel componentTreePanel;
    
    /** The tabbed pane containing configuration options. */
    private final JBTabbedPane optionsTabbedPane = new JBTabbedPane();

    /**
     * Creates a new dialog for designing a new package.
     *
     * @param toolboxProject The toolbox project context.
     */
    public DesignPackageDialog(ToolboxProject toolboxProject) {
        this(toolboxProject, null);
    }

    /**
     * Creates a new dialog for editing an existing package manifest.
     *
     * @param toolboxProject The toolbox project context.
     * @param manifestFile   The existing manifest file.
     */
    public DesignPackageDialog(ToolboxProject toolboxProject, File manifestFile) {
        super(toolboxProject.getProject(), false);
        this.toolboxProject = toolboxProject;
        this.manifestFile = manifestFile;
        this.setModal(true);
        this.setUndecorated(true);
        this.setResizable(false);
        init();
        if (manifestUnreadable) {
            setOKActionEnabled(false);
            setErrorText("Could not read " + manifestFile.getName() + ". Fix the JSON in the editor and open "
                    + "the package again. Saving is turned off so the file is not overwritten.");
        }
    }

    /**
     * Gets the Java SDK deployment option chosen in the Java SDK tab.
     *
     * @return The selected Java SDK deployment option.
     */
    public VaultPackage.JavaSdk.DeploymentOption getJavaSdkDeploymentOption() {
        return (VaultPackage.JavaSdk.DeploymentOption) deploymentOptionCombo.getSelectedItem();
    }

    /**
     * Requires a package name, since a blank name builds a VPK with no name. For a new package,
     * also refuses a name whose manifest file already exists, so saving never overwrites
     * another package.
     *
     * @return ValidationInfo if validation fails, null otherwise.
     */
    @Override
    protected @Nullable ValidationInfo doValidate() {
        String packageName = nameField.getText() != null ? nameField.getText().trim().toUpperCase() : "";
        if (packageName.isEmpty()) {
            return new ValidationInfo("Enter a package name", nameField);
        }
        if (manifestFile == null && newPackageManifestFile(packageName).exists()) {
            return new ValidationInfo("A package named " + packageName + " already exists", nameField);
        }
        return super.doValidate();
    }

    /**
     * Gets the manifest file a new package with the given name is saved to:
     * {@code <vpk directory>/<name>/packages/<name>.json}.
     *
     * @param packageName the upper-case package name
     * @return the manifest file for the new package, which may not exist yet
     */
    private File newPackageManifestFile(String packageName) {
        File projectDirectory = new File(toolboxProject.getVpkDirectory(), packageName);
        File packagesDirectory = new File(projectDirectory, "packages");
        return new File(packagesDirectory, packageName + ".json");
    }

    /**
     * Handles the OK action: saves the package and closes the dialog, or keeps it open with an error
     * if the file could not be written. Does nothing for a manifest that could not be read.
     */
    @Override
    protected void doOKAction() {
        if (toolboxProject == null || manifestUnreadable) {
            return;
        }
        if (save()) {
            super.doOKAction();
        } else {
            Messages.showErrorDialog(getContentPanel(), "Could not save the package to "
                    + (manifestFile != null ? manifestFile.getPath() : "disk")
                    + ". Check that the folder is writable, then try again. Your changes are still in this dialog.",
                    "Package Not Saved");
        }
    }

    /**
     * Creates the center panel of the dialog containing the tabs.
     *
     * @return The created center panel.
     */
    @Nullable
    @Override
    protected JComponent createCenterPanel() {
        this.mainPanel.setMinimumSize(new Dimension(500, 500));

        if (manifestFile != null && manifestFile.exists()) {
            buildManifest = VpkBuildManifest.load(this.manifestFile);
            if (buildManifest == null) {
                manifestUnreadable = true;
                buildManifest = new VpkBuildManifest();
            }
        } else {
            buildManifest = new VpkBuildManifest();
            buildManifest.setName(toolboxProject.getProject().getName());
            buildManifest.setSummary("Package Summary");
            buildManifest.setDescription("Package Description");
        }

        nameField.setText(buildManifest.getName() != null ? buildManifest.getName().toUpperCase() : "");

        String currentAuthor = "";
        if (buildManifest.getAuthor() != null && !buildManifest.getAuthor().trim().isEmpty()) {
            currentAuthor = buildManifest.getAuthor();
        } else {
            if (toolboxProject.getVaultUser() != null && toolboxProject.getVaultUser().getUserName() != null) {
                currentAuthor = toolboxProject.getVaultUser().getUserName();
            } else {
                String defaultUsername = AppSettings.getInstance().getState().username;
                if (defaultUsername != null && !defaultUsername.trim().isEmpty()) {
                    currentAuthor = defaultUsername;
                }
            }
        }
        authorField.setText(currentAuthor);

        summaryField.setText(buildManifest.getSummary());
        descriptionField.setText(buildManifest.getDescription());

        VpkBuildManifest.Format initialFormat = (manifestFile != null && manifestFile.exists())
                ? buildManifest.resolvedFormat()
                : AppSettings.getDefaultVpkFormat();
        buildManifest.setFormat(initialFormat);

        packageFormatCombo.addItem(VpkBuildManifest.Format.UNORDERED);
        packageFormatCombo.addItem(VpkBuildManifest.Format.ORDERED);
        packageFormatCombo.setSelectedItem(initialFormat);
        packageFormatCombo.addActionListener(event -> {
            VpkBuildManifest.Format selected = (VpkBuildManifest.Format) packageFormatCombo.getSelectedItem();
            if (selected != null) {
                buildManifest.setFormat(selected);
                if (componentTreePanel != null) {
                    componentTreePanel.setFormat(selected);
                }
            }
        });

        detailsTab = FormBuilder.createFormBuilder()
                .addLabeledComponent("Name:", nameField, 5, true)
                .addLabeledComponent("Author:", authorField, 5, true)
                .addLabeledComponent("Summary:", summaryField, 5, true)
                .addLabeledComponent("Description:", descriptionField, 5, true)
                .addLabeledComponent(PackageFormatHelp.createLabelWithHelp("Package Format:", null), packageFormatCombo, 5, true)
                .addComponentFillVertically(new JBPanel<>(), 0)
                .getPanel();
        detailsTab.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

        includeSdkCheckBox.setText("Include Java SDK");
        deploymentOptionCombo.addItem(VaultPackage.JavaSdk.DeploymentOption.REPLACE_ALL);
        deploymentOptionCombo.addItem(VaultPackage.JavaSdk.DeploymentOption.INCREMENTAL);
        deploymentOptionCombo.addItem(VaultPackage.JavaSdk.DeploymentOption.DELETE_ALL);

        javaSdkTab = FormBuilder.createFormBuilder()
                .addComponent(includeSdkCheckBox, 5)
                .addLabeledComponent("SDK Path:", sdkPathField, 5, true)
                .addLabeledComponent("Deployment Options:", deploymentOptionCombo, 5, true)
                .addComponentFillVertically(new JBPanel<>(), 0)
                .getPanel();
        javaSdkTab.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

        if (buildManifest.getJavaSdk() != null) {
            includeSdkCheckBox.setSelected(true);
            sdkPathField.setText(buildManifest.getJavaSdk().getPath());
            deploymentOptionCombo.setSelectedItem(buildManifest.getJavaSdk().getDeploymentOption());
        }

        componentTreePanel = new ComponentTreePanel(toolboxProject, buildManifest);
        componentsTab.add(componentTreePanel, BorderLayout.CENTER);
        webSdkTab.add(new DistributionTreePanel(toolboxProject, buildManifest), BorderLayout.CENTER);

        optionsTabbedPane.addTab("Details", detailsTab);
        optionsTabbedPane.addTab("Java SDK", javaSdkTab);
        optionsTabbedPane.addTab("Components & Data", componentsTab);
        optionsTabbedPane.addTab("Web SDK", webSdkTab);

        mainPanel.add(optionsTabbedPane);

        FileChooserDescriptor fileChooserDescriptor = FileChooserDescriptorFactory.createSingleFileOrFolderDescriptor();
        fileChooserDescriptor.setForcedToUseIdeaFileChooser(true);
        VirtualFile projectBaseDirectory = VfsUtil.findFileByIoFile(new File(toolboxProject.getProject().getBasePath()), true);
        fileChooserDescriptor.setRoots(getSdkFolders(projectBaseDirectory));

        sdkPathField.addBrowseFolderListener(toolboxProject.getProject(), fileChooserDescriptor);

        sdkPathField.addDocumentListener(new DocumentListener() {
            /**
             * Converts a newly chosen absolute SDK path into a project-relative one.
             *
             * @param event the document event
             */
            @Override
            public void insertUpdate(DocumentEvent event) { updatePath(); }
            /**
             * Ignores text removal; only inserted paths need converting.
             *
             * @param event the document event
             */
            @Override
            public void removeUpdate(DocumentEvent event) { }
            /**
             * Ignores attribute changes, which do not affect the path text.
             *
             * @param event the document event
             */
            @Override
            public void changedUpdate(DocumentEvent event) { }

            /**
             * Strips the project base path from the SDK path field when it holds an absolute
             * path inside the project, leaving a project-relative path. The update is deferred
             * because the document cannot be modified from within its own listener.
             */
            private void updatePath() {
                String path = sdkPathField.getText();
                if (path != null && path.startsWith(toolboxProject.getProject().getBasePath())) {
                    ApplicationManager.getApplication().invokeLater(() -> {
                        String newPath = path.replace(toolboxProject.getProject().getBasePath(), "");
                        sdkPathField.setText(newPath);
                    });
                }
            }
        });

        includeSdkCheckBox.addActionListener(event -> toggleControls());
        toggleControls();

        return mainPanel;
    }

    /**
     * Retrieves the SDK folders for the project.
     *
     * @param parent The parent virtual file.
     * @return A list of virtual files representing the SDK folders.
     */
    private List<VirtualFile> getSdkFolders(VirtualFile parent) {
        return Sdk.getSdkFolders(toolboxProject, parent);
    }

    /**
     * Toggles the availability of SDK-related controls based on whether the "Include Java SDK" checkbox is selected.
     */
    private void toggleControls() {
        sdkPathField.setEnabled(includeSdkCheckBox.isSelected());
        deploymentOptionCombo.setEnabled(includeSdkCheckBox.isSelected());
        sdkPathField.setEditable(false);
        if (includeSdkCheckBox.isSelected()) {
            if (buildManifest.getJavaSdk() == null) {
                buildManifest.setJavaSdk(new VpkBuildManifest.JavaSdk());
            }
            if (buildManifest.getJavaSdk().getPath() == null) {
                buildManifest.getJavaSdk().setPath(DEFAULT_JAVA_PATH);
                sdkPathField.setText(buildManifest.getJavaSdk().getPath());
            }
            if (buildManifest.getJavaSdk().getDeploymentOption() == null) {
                buildManifest.getJavaSdk().setDeploymentOption(VaultPackage.JavaSdk.DeploymentOption.REPLACE_ALL);
                deploymentOptionCombo.setSelectedItem(buildManifest.getJavaSdk().getDeploymentOption());
            }
        } else {
            buildManifest.setJavaSdk(null);
            sdkPathField.setText("");
            deploymentOptionCombo.setSelectedIndex(-1);
        }
    }

    /**
     * Creates the dialog actions.
     *
     * @return an array of actions
     */
    @NotNull
    @Override
    protected Action[] createActions() {
        this.setOKButtonText("Save");
        return new Action[] { getOKAction(), getCancelAction() };
    }

    /**
     * Creates the left-side dialog actions.
     *
     * @return an array of actions
     */
    @NotNull
    @Override
    protected Action[] createLeftSideActions() {
        return new Action[0];
    }

    /**
     * Persists the current dialog configuration to the VPK manifest file.
     *
     * @return {@code true} if the manifest file was written
     */
    private boolean save() {
        try {
            String name = (nameField.getText() != null) ? nameField.getText().toUpperCase() : null;
            if (manifestFile == null) {
                String packageName = name != null && !name.isEmpty() ? name : "NEW_PACKAGE";
                manifestFile = newPackageManifestFile(packageName);
                manifestFile.getParentFile().mkdirs();
            }
            buildManifest.setName(name);
            buildManifest.setAuthor(authorField.getText());
            buildManifest.setSummary(summaryField.getText());
            buildManifest.setDescription(descriptionField.getText());
            buildManifest.setPackageType(VaultPackage.PackageType.MIGRATION);
            buildManifest.setFormat((VpkBuildManifest.Format) packageFormatCombo.getSelectedItem());

            if (includeSdkCheckBox.isSelected()) {
                if (buildManifest.getJavaSdk() == null) {
                    buildManifest.setJavaSdk(new VpkBuildManifest.JavaSdk());
                }
                buildManifest.getJavaSdk().setPath(sdkPathField.getText());
                buildManifest.getJavaSdk().setDeploymentOption(getJavaSdkDeploymentOption());
            } else {
                buildManifest.setJavaSdk(null);
            }

            if (!buildManifest.save(manifestFile)) {
                return false;
            }

            VirtualFile vpkVirtualDirectory = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(toolboxProject.getVpkDirectory());
            if (vpkVirtualDirectory != null) {
                vpkVirtualDirectory.refresh(false, true);
            }
            return true;
        } catch (Exception saveFailure) {
            logger.error(saveFailure.getMessage(), saveFailure);
            return false;
        }
    }
}
