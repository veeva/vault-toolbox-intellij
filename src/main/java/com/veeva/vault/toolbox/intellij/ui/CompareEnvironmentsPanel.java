package com.veeva.vault.toolbox.intellij.ui;

import com.intellij.diff.DiffContentFactory;
import com.intellij.diff.DiffManager;
import com.intellij.diff.DiffRequestPanel;
import com.intellij.diff.contents.DocumentContent;
import com.intellij.diff.requests.SimpleDiffRequest;
import com.intellij.icons.AllIcons;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.progress.impl.BackgroundableProcessIndicator;
import com.intellij.openapi.ui.Messages;
import com.intellij.ui.JBColor;
import com.intellij.ui.OnePixelSplitter;
import com.intellij.ui.SearchTextField;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.treeStructure.Tree;
import com.intellij.util.ui.JBUI;
import com.veeva.vault.toolbox.intellij.project.ToolboxProject;
import com.veeva.vault.toolbox.intellij.tasks.CompareEnvironmentsTask;
import com.veeva.vault.toolbox.intellij.ui.CompareEnvironmentsDialog.ComparisonType;
import com.veeva.vault.toolbox.intellij.ui.CompareEnvironmentsDialog.MdlFilter;
import com.veeva.vault.vapil.api.model.response.MdlExecuteResponse;
import com.veeva.vault.vapil.api.client.VaultClient;
import com.veeva.vault.vapil.api.model.response.DomainResponse;
import com.veeva.vault.vapil.api.model.response.VaultResponse;
import com.veeva.vault.vapil.api.request.DomainRequest;
import com.veeva.vault.vapil.api.request.MetaDataRequest;
import com.veeva.vault.vapil.api.request.SDKRequest;
import org.apache.commons.io.FileUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeCellRenderer;
import javax.swing.tree.DefaultTreeModel;
import java.awt.*;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Panel to manage comparison settings and display difference results between two Vaults.
 */
public class CompareEnvironmentsPanel extends JPanel implements Disposable {

    private static final Logger logger = LoggerFactory.getLogger(CompareEnvironmentsPanel.class);
    private static final String FILTER_ALL = "All Files";
    private static final String FILTER_DIFFS = "All Differences";
    private static final String STATUS_IDENTICAL = "Identical";

    /**
     * Data record for a single difference entry.
     */
    private record DiffEntry(ComparisonType comparisonType, String status, String componentType, String name,
                             File sourceFile, File targetFile) {}

    /**
     * Data record for a section node in the comparison tree.
     */
    private record SectionNode(ComparisonType type, int count) {}

    /**
     * Data record for a group node in the comparison tree.
     */
    private record GroupNode(String name, int count) {}

    private final ToolboxProject toolboxProject;

    private JBLabel sourceAuthStatus;
    private JBLabel targetAuthStatus;
    private JBLabel sourceDnsLabel;
    private JBLabel targetDnsLabel;
    private JButton sourceSignInButton;
    private JButton targetSignInButton;
    private JButton swapButton;
    private VaultClient sourceClient;
    private VaultClient targetClient;
    private String sourceClientDns = null;
    private String targetClientDns = null;
    private JCheckBox mdlCheckBox;
    private JComboBox<MdlFilter> mdlFilterCombo;
    private JCheckBox sdkCheckBox;
    private JButton compareButton;
    private JButton cancelButton;
    private JProgressBar loadingBar;
    private ProgressIndicator runningIndicator;
    private int comparisonRunId = 0;

    private final List<DiffEntry> entries = new ArrayList<>();
    private File lastComparisonBaseDirectory;
    private Tree resultsTree;
    private DefaultTreeModel treeModel;
    private DiffRequestPanel diffPanel;
    private JBLabel statusLabel;
    private JComboBox<String> resultsFilterCombo;
    private SearchTextField searchField;

    private JCheckBox enableApplyCheckBox;
    private JPanel applyActionStrip;
    private JPanel appliedBanner;
    private JBLabel appliedBannerLabel;
    private JButton applyToTargetButton;
    private JButton applyToSourceButton;
    private JButton revertButton;
    private JComboBox<String> viewModeCombo;
    private boolean applyChangesEnabled = false;
    private boolean applyInProgress = false;
    private boolean isUpdatingViewMode = false;
    private DiffEntry selectedEntry;
    private final Set<String> recentlyApplied = new LinkedHashSet<>();
    private final Map<String, File> backups = new LinkedHashMap<>();
    private final Map<String, Boolean> applyDirections = new LinkedHashMap<>();
    private Map<ComparisonType, File[]> comparisonDirectories = new LinkedHashMap<>();


    /**
     * Constructs the panel.
     *
     * @param toolboxProject the current toolbox project
     */
    public CompareEnvironmentsPanel(ToolboxProject toolboxProject) {
        super(new BorderLayout());
        this.toolboxProject = toolboxProject;
        init();
    }

    /**
     * Initializes the panel components.
     */
    private void init() {
        loadingBar = new JProgressBar();
        loadingBar.setIndeterminate(true);
        loadingBar.setVisible(false);

        JPanel northWrapper = new JPanel();
        northWrapper.setLayout(new BoxLayout(northWrapper, BoxLayout.Y_AXIS));
        northWrapper.add(buildSettingsPanel());
        northWrapper.add(loadingBar);

        add(northWrapper, BorderLayout.NORTH);
        add(buildContentSplit(), BorderLayout.CENTER);
        add(buildStatusBar(), BorderLayout.SOUTH);
    }

    /**
     * Builds the settings panel.
     *
     * @return the settings panel component
     */
    private JPanel buildSettingsPanel() {
        sourceDnsLabel = new JBLabel(" ");
        sourceDnsLabel.setForeground(JBColor.namedColor("Label.infoForeground", JBColor.GRAY));
        sourceSignInButton = new JButton("Sign In");

        sourceAuthStatus = new JBLabel(" ");
        sourceAuthStatus.setFont(sourceAuthStatus.getFont().deriveFont(sourceAuthStatus.getFont().getSize() - 1f));

        targetDnsLabel = new JBLabel(" ");
        targetDnsLabel.setForeground(JBColor.namedColor("Label.infoForeground", JBColor.GRAY));
        targetSignInButton = new JButton("Sign In");

        targetAuthStatus = new JBLabel(" ");
        targetAuthStatus.setFont(targetAuthStatus.getFont().deriveFont(targetAuthStatus.getFont().getSize() - 1f));

        sourceSignInButton.addActionListener(event -> {
            VaultAuthDialog signInDialog = new VaultAuthDialog(toolboxProject.getProject(), toolboxProject);
            if (signInDialog.showAndGet()) {
                String dns = signInDialog.getAuthenticatedDns();
                setClient(signInDialog.getAuthenticatedClient(), true, dns);
                setAuthStatus(sourceAuthStatus, true, "Authenticated");
                sourceDnsLabel.setText(dns);
                sourceDnsLabel.setForeground(UIManager.getColor("Label.foreground"));
                sourceSignInButton.setText("Change");
                updateCompareButton();
                discardComparisonResults();
            }
        });
        targetSignInButton.addActionListener(event -> {
            VaultAuthDialog signInDialog = new VaultAuthDialog(toolboxProject.getProject(), toolboxProject);
            if (signInDialog.showAndGet()) {
                String dns = signInDialog.getAuthenticatedDns();
                setClient(signInDialog.getAuthenticatedClient(), false, dns);
                setAuthStatus(targetAuthStatus, true, "Authenticated");
                targetDnsLabel.setText(dns);
                targetDnsLabel.setForeground(UIManager.getColor("Label.foreground"));
                targetSignInButton.setText("Change");
                updateCompareButton();
                discardComparisonResults();
            }
        });

        mdlCheckBox = new JCheckBox("MDL", true);
        mdlFilterCombo = new JComboBox<>(MdlFilter.values());
        mdlFilterCombo.setSelectedItem(MdlFilter.ALL);
        mdlCheckBox.addActionListener(event -> {
            mdlFilterCombo.setEnabled(mdlCheckBox.isSelected());
            applyResultsFilter();
        });
        mdlFilterCombo.addActionListener(event -> applyResultsFilter());

        sdkCheckBox = new JCheckBox("SDK", false);
        sdkCheckBox.addActionListener(event -> applyResultsFilter());

        compareButton = new JButton("Compare", AllIcons.Actions.Execute);
        compareButton.setEnabled(false);
        compareButton.addActionListener(event -> runComparison());

        cancelButton = new JButton("Stop", AllIcons.Actions.Suspend);
        cancelButton.setVisible(false);
        cancelButton.addActionListener(event -> cancelComparison());

        JPanel sourceRow = buildVaultRow("Source:", sourceDnsLabel, sourceSignInButton, sourceAuthStatus);
        JPanel targetRow = buildVaultRow("Target:", targetDnsLabel, targetSignInButton, targetAuthStatus);

        swapButton = new JButton("⇅ Swap");
        swapButton.setToolTipText("Swap Source and Target vaults");
        swapButton.addActionListener(event -> swapVaults());

        JPanel optionsRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        optionsRow.setOpaque(false);
        optionsRow.add(swapButton);
        optionsRow.add(Box.createHorizontalStrut(8));
        optionsRow.add(new JBLabel("Compare:"));
        optionsRow.add(mdlCheckBox);
        optionsRow.add(mdlFilterCombo);
        optionsRow.add(Box.createHorizontalStrut(4));
        optionsRow.add(sdkCheckBox);
        optionsRow.add(Box.createHorizontalStrut(8));
        optionsRow.add(compareButton);
        optionsRow.add(cancelButton);

        JPanel panel = new JPanel(new GridBagLayout());
        panel.setBorder(JBUI.Borders.compound(
                JBUI.Borders.customLine(JBColor.border(), 0, 0, 1, 0),
                JBUI.Borders.empty(8, 10, 8, 10)));

        GridBagConstraints rowConstraints = new GridBagConstraints();
        rowConstraints.fill = GridBagConstraints.HORIZONTAL;
        rowConstraints.weightx = 1.0; rowConstraints.gridx = 0;
        rowConstraints.gridy = 0; rowConstraints.insets = JBUI.insetsBottom(6); panel.add(sourceRow, rowConstraints);
        rowConstraints.gridy = 1; rowConstraints.insets = JBUI.insetsBottom(6); panel.add(targetRow, rowConstraints);
        rowConstraints.gridy = 2; rowConstraints.insets = new Insets(0, -4, 0, 0); panel.add(optionsRow, rowConstraints);
        return panel;
    }

    /**
     * Builds a single row for Vault configuration.
     *
     * @param label      the label for the row
     * @param dnsLabel   the label displaying DNS
     * @param signInButton  the sign in button
     * @param authStatus the label displaying auth status
     * @return the row panel
     */
    private JPanel buildVaultRow(String label, JBLabel dnsLabel, JButton signInButton, JBLabel authStatus) {
        JPanel row = new JPanel(new GridBagLayout());
        row.setOpaque(false);
        GridBagConstraints constraints = new GridBagConstraints();
        constraints.anchor = GridBagConstraints.WEST; constraints.gridy = 0;
        constraints.gridx = 0; constraints.weightx = 0; constraints.fill = GridBagConstraints.NONE; constraints.insets = JBUI.insetsRight(6);
        row.add(new JBLabel(label), constraints);
        constraints.gridx = 1; constraints.weightx = 0; constraints.fill = GridBagConstraints.NONE; constraints.insets = JBUI.insetsRight(8);
        row.add(signInButton, constraints);
        constraints.gridx = 2; constraints.weightx = 1.0; constraints.fill = GridBagConstraints.HORIZONTAL; constraints.insets = JBUI.insetsRight(8);
        row.add(dnsLabel, constraints);
        constraints.gridx = 3; constraints.weightx = 0; constraints.fill = GridBagConstraints.NONE; constraints.insets = JBUI.emptyInsets();
        row.add(authStatus, constraints);
        return row;
    }

    /**
     * Builds the content split pane comprising the tree and diff viewer.
     *
     * @return the split pane
     */
    private JComponent buildContentSplit() {
        DefaultMutableTreeNode root = new DefaultMutableTreeNode("root");
        treeModel   = new DefaultTreeModel(root);
        resultsTree = new Tree(treeModel);
        resultsTree.setRootVisible(false);
        resultsTree.setShowsRootHandles(true);
        resultsTree.setCellRenderer(new DiffTreeCellRenderer());

        resultsTree.addTreeSelectionListener(event -> {
            DefaultMutableTreeNode node =
                    (DefaultMutableTreeNode) resultsTree.getLastSelectedPathComponent();
            if (node != null && node.isLeaf() && node.getUserObject() instanceof DiffEntry entry) {
                selectedEntry = entry;
                showInlineDiff(entry);
                updateActionBar();
            } else {
                selectedEntry = null;
                updateActionBar();
            }
        });

        diffPanel = DiffManager.getInstance().createRequestPanel(
                toolboxProject.getProject(), this, null);

        appliedBannerLabel = new JBLabel();
        appliedBanner = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 4));
        appliedBanner.setBorder(JBUI.Borders.customLine(JBColor.border(), 0, 0, 1, 0));
        appliedBanner.add(appliedBannerLabel);
        appliedBanner.setVisible(false);

        applyToSourceButton = new JButton("Target to Source", AllIcons.General.ArrowLeft);
        applyToSourceButton.setEnabled(false);
        applyToSourceButton.addActionListener(event -> { if (selectedEntry != null) applyChange(selectedEntry, false); });

        revertButton = new JButton("Revert", AllIcons.Actions.Rollback);
        revertButton.setEnabled(false);
        revertButton.addActionListener(event -> { if (selectedEntry != null) revertChange(selectedEntry); });

        applyToTargetButton = new JButton("Source to Target", AllIcons.General.ArrowRight);
        applyToTargetButton.setHorizontalTextPosition(SwingConstants.LEFT);
        applyToTargetButton.setEnabled(false);
        applyToTargetButton.addActionListener(event -> { if (selectedEntry != null) applyChange(selectedEntry, true); });

        viewModeCombo = new JComboBox<>(new String[]{"Raw MDL View", "Semantic JSON View"});
        viewModeCombo.addActionListener(event -> { 
            if (!isUpdatingViewMode && selectedEntry != null) {
                showInlineDiff(selectedEntry); 
            }
        });
        viewModeCombo.setEnabled(false);

        enableApplyCheckBox = new JCheckBox("Enable Apply Changes");
        enableApplyCheckBox.setToolTipText("Enable applying changes between Vaults (irreversible)");
        enableApplyCheckBox.addActionListener(event -> {
            if (enableApplyCheckBox.isSelected()) {
                enableApplyChanges();
            } else {
                disableApplyChanges();
            }
        });

        JPanel viewModeStrip = new JPanel(new BorderLayout(4, 4));
        viewModeStrip.setBorder(JBUI.Borders.empty(2, 6));
        viewModeStrip.add(enableApplyCheckBox, BorderLayout.WEST);
        
        JPanel comboPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        comboPanel.add(viewModeCombo);
        viewModeStrip.add(comboPanel, BorderLayout.EAST);

        applyActionStrip = new JPanel(new FlowLayout(FlowLayout.CENTER, 6, 4));
        applyActionStrip.setBorder(JBUI.Borders.customLine(JBColor.border(), 1, 0, 0, 0));
        applyActionStrip.add(applyToSourceButton);
        applyActionStrip.add(revertButton);
        applyActionStrip.add(applyToTargetButton);
        applyActionStrip.setVisible(false);

        JPanel topBannerPanel = new JPanel(new BorderLayout());
        topBannerPanel.add(viewModeStrip, BorderLayout.NORTH);
        topBannerPanel.add(appliedBanner, BorderLayout.SOUTH);

        JPanel diffWrapper = new JPanel(new BorderLayout());
        diffWrapper.add(topBannerPanel, BorderLayout.NORTH);
        diffWrapper.add(diffPanel.getComponent(), BorderLayout.CENTER);
        diffWrapper.add(applyActionStrip, BorderLayout.SOUTH);

        resultsFilterCombo = new JComboBox<>(new String[]{
                FILTER_DIFFS, FILTER_ALL, "Modified", "Source Only", "Target Only"});
        resultsFilterCombo.addActionListener(event -> applyResultsFilter());

        searchField = new SearchTextField(false);
        searchField.getTextEditor().getEmptyText().setText("Search files");
        searchField.getTextEditor().getDocument().addDocumentListener(new DocumentListener() {
            /**
             * Refilters the results tree when text is typed into the search field.
             *
             * @param event the document change event
             */
            @Override public void insertUpdate(DocumentEvent event)  { applyResultsFilter(); }

            /**
             * Refilters the results tree when text is removed from the search field.
             *
             * @param event the document change event
             */
            @Override public void removeUpdate(DocumentEvent event)  { applyResultsFilter(); }

            /**
             * Ignores attribute changes, which do not change the search text.
             *
             * @param event the document change event
             */
            @Override public void changedUpdate(DocumentEvent event) {}
        });

        JBLabel treeTitle = new JBLabel("Files");
        treeTitle.setFont(treeTitle.getFont().deriveFont(Font.BOLD));

        JPanel treeHeader = new JPanel(new GridBagLayout());
        treeHeader.setBorder(JBUI.Borders.compound(
                JBUI.Borders.customLine(JBColor.border(), 0, 0, 1, 0),
                JBUI.Borders.empty(4, 8, 6, 8)));
        GridBagConstraints headerConstraints = new GridBagConstraints();
        headerConstraints.fill = GridBagConstraints.HORIZONTAL; headerConstraints.weightx = 1.0; headerConstraints.gridx = 0;
        headerConstraints.gridy = 0; headerConstraints.insets = JBUI.insetsBottom(4); treeHeader.add(treeTitle, headerConstraints);
        headerConstraints.gridy = 1; headerConstraints.insets = JBUI.insetsBottom(4); treeHeader.add(resultsFilterCombo, headerConstraints);
        headerConstraints.gridy = 2; headerConstraints.insets = JBUI.emptyInsets();   treeHeader.add(searchField, headerConstraints);

        JPanel treePanel = new JPanel(new BorderLayout());
        treePanel.add(treeHeader, BorderLayout.NORTH);
        treePanel.add(new JBScrollPane(resultsTree), BorderLayout.CENTER);
        treePanel.setMinimumSize(JBUI.size(400, -1));

        OnePixelSplitter split = new OnePixelSplitter(false, 0.22f);
        split.setFirstComponent(treePanel);
        split.setSecondComponent(diffWrapper);
        split.setBorder(JBUI.Borders.empty());
        return split;
    }


    /**
     * Builds the status bar component.
     *
     * @return the status bar component
     */
    private JComponent buildStatusBar() {
        statusLabel = new JBLabel(" ");
        statusLabel.setForeground(JBColor.namedColor("Label.infoForeground", JBColor.GRAY));
        statusLabel.setBorder(JBUI.Borders.compound(
                JBUI.Borders.customLine(JBColor.border(), 1, 0, 0, 0),
                JBUI.Borders.empty(4, 10)));
        return statusLabel;
    }

    /**
     * Sets the active Vault client for source or target.
     *
     * @param client   the Vault client
     * @param isSource whether it is the source client
     * @param dns      the DNS string
     */
    private void setClient(VaultClient client, boolean isSource, String dns) {
        if (isSource) { sourceClient = client; sourceClientDns = client != null ? dns : null; }
        else          { targetClient = client; targetClientDns = client != null ? dns : null; }
    }

    /**
     * Sets the text and color of the authentication status label.
     *
     * @param label         the label to update
     * @param authenticated whether authentication succeeded, or {@code null} when not yet known
     * @param text          the status text
     */
    private void setAuthStatus(JBLabel label, Boolean authenticated, String text) {
        if (authenticated == null) {
            label.setForeground(JBColor.namedColor("Label.infoForeground", JBColor.GRAY));
        } else if (authenticated) {
            label.setForeground(new JBColor(new Color(0, 128, 0), new Color(98, 150, 85)));
        } else {
            label.setForeground(JBColor.RED);
        }
        label.setText(text);
    }

    /**
     * Updates the enable state of the compare button. Compare is enabled only when both Vaults are
     * authenticated and no comparison is running.
     */
    private void updateCompareButton() {
        compareButton.setEnabled(runningIndicator == null && sourceClient != null && targetClient != null);
    }

    /**
     * Enables the Swap and Sign In/Change buttons only while no comparison, apply or revert is running,
     * so the Vaults cannot change under work that is still downloading or deploying.
     */
    private void updateVaultSelectionButtons() {
        if (swapButton == null || sourceSignInButton == null || targetSignInButton == null) {
            return;
        }
        boolean panelIdle = runningIndicator == null && !applyInProgress;
        swapButton.setEnabled(panelIdle);
        sourceSignInButton.setEnabled(panelIdle);
        targetSignInButton.setEnabled(panelIdle);
    }

    /**
     * Clears the results of the last comparison: the entries, the results tree, the diff viewer, the
     * comparison directories and their temp files, and the apply state. Called before a new comparison
     * and whenever a Vault changes, so Apply and Revert can never send files from an earlier pair of
     * Vaults through the current clients.
     */
    private void clearComparisonResults() {
        entries.clear();
        treeModel.setRoot(new DefaultMutableTreeNode("root"));
        diffPanel.setRequest(null);
        resetApplyState();
        comparisonDirectories = new LinkedHashMap<>();
        deleteTemporaryDirectory(lastComparisonBaseDirectory);
        lastComparisonBaseDirectory = null;
    }

    /**
     * Discards the results of the last comparison after the source or target Vault changed, and tells
     * the user to compare again when there were results to discard.
     */
    private void discardComparisonResults() {
        boolean hadResults = !entries.isEmpty() || lastComparisonBaseDirectory != null;
        clearComparisonResults();
        if (hadResults) {
            setStatus("Vaults changed. Run Compare again to see differences.");
        }
    }

    /**
     * Initiates the comparison task.
     */
    private void runComparison() {
        String sourceDns = getSourceDns();
        String targetDns = getTargetDns();
        if (sourceDns == null || sourceDns.isBlank()) { setStatus("Select a source Vault."); return; }
        if (targetDns == null || targetDns.isBlank()) { setStatus("Select a target Vault."); return; }
        if (sourceDns.equalsIgnoreCase(targetDns)) {
            com.intellij.openapi.ui.Messages.showErrorDialog(
                    toolboxProject.getProject(),
                    "Source and target environments must be different.\n\nBoth are currently signed in as: " + sourceDns,
                    "Same Environment Selected");
            return;
        }
        if (sourceClient == null || targetClient == null) {
            setStatus("Both vaults must be authenticated before comparing."); return;
        }

        Set<ComparisonType> types = EnumSet.noneOf(ComparisonType.class);
        if (mdlCheckBox.isSelected()) types.add(ComparisonType.MDL);
        if (sdkCheckBox.isSelected()) types.add(ComparisonType.SDK);
        if (types.isEmpty()) {
            setStatus("Select at least one comparison type."); return;
        }

        if (runningIndicator != null) {
            runningIndicator.cancel();
            runningIndicator = null;
        }

        int runId = ++comparisonRunId;
        compareButton.setEnabled(false);
        cancelButton.setVisible(true);
        loadingBar.setVisible(true);
        revalidate();
        setStatus("Downloading and comparing. This may take a moment.");
        clearComparisonResults();

        CompareEnvironmentsTask task = new CompareEnvironmentsTask(
                toolboxProject.getProject(), types, MdlFilter.ALL,
                sourceDns, sourceClient, targetDns, targetClient,
                results -> onResultsReady(runId, results), () -> onComparisonCancelled(runId));
        runningIndicator = new BackgroundableProcessIndicator(task);
        updateVaultSelectionButtons();
        ProgressManager.getInstance().runProcessWithProgressAsynchronously(task, runningIndicator);
    }

    /**
     * Cancels the currently running comparison task and triggers cleanup.
     */
    private void cancelComparison() {
        if (runningIndicator != null) {
            runningIndicator.cancel();
        }
    }

    /**
     * Callback invoked on the EDT when the task is cancelled by the user.
     * Restores UI state; temp file cleanup is handled by the task itself.
     * Ignored when a newer comparison has started since the cancelled one.
     *
     * @param runId the run number of the cancelled comparison
     */
    private void onComparisonCancelled(int runId) {
        if (runId != comparisonRunId) return;
        runningIndicator = null;
        loadingBar.setVisible(false);
        cancelButton.setVisible(false);
        updateCompareButton();
        updateVaultSelectionButtons();
        revalidate();
        setStatus("Comparison cancelled.");
    }

    /**
     * Callback invoked when comparison results are ready. When a newer comparison has started since
     * this one, the results are stale: their temp files are deleted and the panel is left untouched.
     *
     * @param runId   the run number of the comparison that produced the results
     * @param results the comparison results
     */
    private void onResultsReady(int runId, Map<ComparisonType, File[]> results) {
        ApplicationManager.getApplication().invokeLater(() -> {
            if (runId != comparisonRunId) {
                deleteTemporaryDirectory(comparisonBaseDirectory(results));
                return;
            }
            runningIndicator = null;
            updateVaultSelectionButtons();
            entries.clear();
            comparisonDirectories = results;
            recentlyApplied.clear();
            deleteAllBackups();
            backups.clear();

            for (var comparison : results.entrySet()) {
                collectDiffs(comparison.getKey(), comparison.getValue()[0], comparison.getValue()[1]);
                if (lastComparisonBaseDirectory == null && comparison.getValue()[0] != null) {
                    lastComparisonBaseDirectory = comparison.getValue()[0].getParentFile().getParentFile();
                }
            }

            loadingBar.setVisible(false);
            cancelButton.setVisible(false);
            revalidate();
            resultsFilterCombo.setSelectedItem(FILTER_DIFFS);
            applyResultsFilter();
            updateCompareButton();

            if (results.isEmpty()) {
                setStatus("Comparison could not complete. Check the error notification.");
            } else if (entries.isEmpty()) {
                setStatus("No files found.");
            } else {
                long diffCount = entries.stream().filter(entry -> !STATUS_IDENTICAL.equals(entry.status())).count();
                setStatus(entries.size() + " file(s) compared — "
                        + (diffCount == 0 ? "no differences found." : diffCount + " difference(s). Select a file to view the diff."));
            }
        });
    }

    /**
     * Returns the temp base directory that holds the downloaded files of a comparison.
     *
     * @param results the comparison results
     * @return the base directory, or {@code null} when the results hold no directories
     */
    private static File comparisonBaseDirectory(Map<ComparisonType, File[]> results) {
        for (File[] directories : results.values()) {
            if (directories[0] != null) {
                return directories[0].getParentFile().getParentFile();
            }
        }
        return null;
    }

    /**
     * Collects file differences into the entries list.
     *
     * @param type   the comparison type
     * @param sourceDirectory the source directory
     * @param targetDirectory the target directory
     */
    private void collectDiffs(ComparisonType type, File sourceDirectory, File targetDirectory) {
        if (!sourceDirectory.exists() || !targetDirectory.exists()) return;

        String[] extensions = type == ComparisonType.MDL ? new String[]{"mdl"} : new String[]{"java"};

        Collection<File> sourceFiles = FileUtils.listFiles(sourceDirectory, extensions, true);
        for (File sourceFile : sourceFiles) {
            String relativePath     = sourceDirectory.toURI().relativize(sourceFile.toURI()).getPath();
            File   targetFile = new File(targetDirectory, relativePath);
            String[] parts = parseParts(relativePath);
            if (!targetFile.exists()) {
                entries.add(new DiffEntry(type, "Source Only", parts[0], parts[1], sourceFile, null));
            } else {
                try {
                    String status = FileUtils.contentEquals(sourceFile, targetFile) ? STATUS_IDENTICAL : "Modified";
                    entries.add(new DiffEntry(type, status, parts[0], parts[1], sourceFile, targetFile));
                } catch (IOException compareFailure) {
                    logger.error("Error comparing {}", relativePath, compareFailure);
                }
            }
        }

        Collection<File> targetFiles = FileUtils.listFiles(targetDirectory, extensions, true);
        for (File targetFile : targetFiles) {
            String relativePath = targetDirectory.toURI().relativize(targetFile.toURI()).getPath();
            if (!new File(sourceDirectory, relativePath).exists()) {
                String[] parts = parseParts(relativePath);
                entries.add(new DiffEntry(type, "Target Only", parts[0], parts[1], null, targetFile));
            }
        }
    }
    /**
     * Applies UI filters to the collected diff entries and updates the tree.
     */
    private void applyResultsFilter() {
        String statusFilter = (String) resultsFilterCombo.getSelectedItem();
        Object selectedFilter = mdlFilterCombo.getSelectedItem();
        MdlFilter mdlFilter = selectedFilter instanceof MdlFilter selectedMdlFilter ? selectedMdlFilter : MdlFilter.ALL;
        boolean showMdl = mdlCheckBox.isSelected();
        boolean showSdk = sdkCheckBox.isSelected();

        String search = searchField.getText().trim().toLowerCase();

        List<DiffEntry> filtered = entries.stream()
                .filter(entry -> entry.comparisonType() == ComparisonType.MDL ? showMdl : showSdk)
                .filter(entry -> entry.comparisonType() != ComparisonType.MDL || mdlFilter.accepts(entry.name()))
                .filter(entry -> {
                    if (recentlyApplied.contains(entryKey(entry))) return true;
                    if (FILTER_ALL.equals(statusFilter)) return true;
                    if (FILTER_DIFFS.equals(statusFilter)) return !STATUS_IDENTICAL.equals(entry.status());
                    return entry.status().equals(statusFilter);
                })
                .filter(entry -> search.isEmpty() || entry.name().toLowerCase().contains(search))
                .collect(Collectors.toList());
        buildResultsTree(filtered);
    }

    /**
     * Builds the result tree model from filtered entries.
     *
     * @param toShow the list of entries to display
     */
    private void buildResultsTree(List<DiffEntry> toShow) {
        DefaultMutableTreeNode root = new DefaultMutableTreeNode("root");

        Map<ComparisonType, List<DiffEntry>> bySection = new LinkedHashMap<>();
        for (DiffEntry entry : toShow)
            bySection.computeIfAbsent(entry.comparisonType(), comparisonType -> new ArrayList<>()).add(entry);

        for (var sectionEntry : bySection.entrySet()) {
            List<DiffEntry> sectionEntries = sectionEntry.getValue();
            DefaultMutableTreeNode sectionNode = new DefaultMutableTreeNode(
                    new SectionNode(sectionEntry.getKey(), sectionEntries.size()));

            Map<String, List<DiffEntry>> byType = new LinkedHashMap<>();
            for (DiffEntry entry : sectionEntries)
                byType.computeIfAbsent(entry.componentType(), componentType -> new ArrayList<>()).add(entry);

            for (var typeEntry : byType.entrySet()) {
                List<DiffEntry> group = typeEntry.getValue();
                DefaultMutableTreeNode typeNode =
                        new DefaultMutableTreeNode(new GroupNode(typeEntry.getKey(), group.size()));
                group.stream()
                     .sorted((first, second) -> first.name().compareToIgnoreCase(second.name()))
                     .forEach(diff -> typeNode.add(new DefaultMutableTreeNode(diff)));
                sectionNode.add(typeNode);
            }
            root.add(sectionNode);
        }

        treeModel.setRoot(root);
        for (int i = 0; i < resultsTree.getRowCount(); i++) resultsTree.expandRow(i);
    }

    /**
     * Parses the relative path to extract type and file name.
     *
     * @param relative the relative file path
     * @return a string array containing type and name
     */
    private String[] parseParts(String relative) {
        int slash = relative.indexOf('/');
        if (slash > 0) {
            String type     = relative.substring(0, slash);
            String fileName = relative.substring(slash + 1);
            String name     = fileName.endsWith(".mdl")
                    ? fileName.substring(0, fileName.length() - 4) : fileName;
            return new String[]{type, name};
        }
        int last = relative.lastIndexOf('/');
        return new String[]{
                last > 0 ? relative.substring(0, last).replace('/', '.') : "SDK",
                last > 0 ? relative.substring(last + 1) : relative
        };
    }

    /**
     * Shows the diff for the selected entry in the diff panel.
     *
     * @param entry the selected diff entry
     */
    private void showInlineDiff(DiffEntry entry) {
        ApplicationManager.getApplication().invokeLater(() -> {
            try {
                if (recentlyApplied.contains(entryKey(entry))) {
                    Boolean toTarget = applyDirections.get(entryKey(entry));
                    String dns = toTarget == null ? "vault"
                            : toTarget ? getTargetDns() : getSourceDns();
                    diffPanel.setRequest(new com.intellij.diff.requests.MessageDiffRequest(
                            entry.name(), "Changes successfully applied to " + dns));
                    return;
                }

                File sourceFile = entry.sourceFile();
                File targetFile = entry.targetFile();

                boolean isJsonAvailable = entry.comparisonType() == ComparisonType.MDL &&
                        ((sourceFile != null && new File(sourceFile.getParentFile(), sourceFile.getName() + ".json").exists()) ||
                         (targetFile != null && new File(targetFile.getParentFile(), targetFile.getName() + ".json").exists()));

                viewModeCombo.setEnabled(isJsonAvailable);
                if (!isJsonAvailable) {
                    isUpdatingViewMode = true;
                    viewModeCombo.setSelectedItem("Raw MDL View");
                    isUpdatingViewMode = false;
                }

                String sourceText = "";
                String targetText = "";

                if (isJsonAvailable && "Semantic JSON View".equals(viewModeCombo.getSelectedItem())) {
                    if (sourceFile != null) {
                        File jsonFile = new File(sourceFile.getParentFile(), sourceFile.getName() + ".json");
                        if (jsonFile.exists()) {
                            sourceText = FileUtils.readFileToString(jsonFile, "UTF-8");
                            try {
                                com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
                                Object json = mapper.readValue(sourceText, Object.class);
                                sourceText = mapper.writerWithDefaultPrettyPrinter().writeValueAsString(json);
                            } catch (Exception jsonFormatFailure) {}
                        } else {
                            sourceText = FileUtils.readFileToString(sourceFile, "UTF-8");
                        }
                    }
                    if (targetFile != null) {
                        File jsonFile = new File(targetFile.getParentFile(), targetFile.getName() + ".json");
                        if (jsonFile.exists()) {
                            targetText = FileUtils.readFileToString(jsonFile, "UTF-8");
                            try {
                                com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
                                Object json = mapper.readValue(targetText, Object.class);
                                targetText = mapper.writerWithDefaultPrettyPrinter().writeValueAsString(json);
                            } catch (Exception jsonFormatFailure) {}
                        } else {
                            targetText = FileUtils.readFileToString(targetFile, "UTF-8");
                        }
                    }
                } else {
                    sourceText = sourceFile != null ? FileUtils.readFileToString(sourceFile, "UTF-8") : "";
                    targetText = targetFile != null ? FileUtils.readFileToString(targetFile, "UTF-8") : "";
                }

                DocumentContent sourceContent;
                DocumentContent targetContent;

                if (isJsonAvailable && "Semantic JSON View".equals(viewModeCombo.getSelectedItem())) {
                    sourceContent = DiffContentFactory.getInstance().create(sourceText);
                    targetContent = DiffContentFactory.getInstance().create(targetText);
                } else {
                    com.intellij.openapi.vfs.VirtualFile sourceVirtualFile = sourceFile != null ? com.intellij.openapi.vfs.LocalFileSystem.getInstance().refreshAndFindFileByIoFile(sourceFile) : null;
                    com.intellij.openapi.vfs.VirtualFile targetVirtualFile = targetFile != null ? com.intellij.openapi.vfs.LocalFileSystem.getInstance().refreshAndFindFileByIoFile(targetFile) : null;
                    
                    if (sourceVirtualFile != null) com.intellij.openapi.fileEditor.impl.NonProjectFileWritingAccessProvider.allowWriting(com.intellij.util.containers.ContainerUtil.createMaybeSingletonList(sourceVirtualFile));
                    if (targetVirtualFile != null) com.intellij.openapi.fileEditor.impl.NonProjectFileWritingAccessProvider.allowWriting(com.intellij.util.containers.ContainerUtil.createMaybeSingletonList(targetVirtualFile));

                    sourceContent = sourceVirtualFile != null ? (DocumentContent) DiffContentFactory.getInstance().createDocument(toolboxProject.getProject(), sourceVirtualFile) : DiffContentFactory.getInstance().create(sourceText);
                    targetContent = targetVirtualFile != null ? (DocumentContent) DiffContentFactory.getInstance().createDocument(toolboxProject.getProject(), targetVirtualFile) : DiffContentFactory.getInstance().create(targetText);
                }

                diffPanel.setRequest(new SimpleDiffRequest(
                        entry.name(), sourceContent, targetContent,
                        getSourceDns(), getTargetDns()));
            } catch (Exception diffDisplayFailure) {
                logger.error("Failed to show diff for {}", entry.name(), diffDisplayFailure);
            }
        });
    }

    /**
     * Returns a stable string key for a diff entry, used to track apply/revert state.
     *
     * @param entry the diff entry
     * @return a composite key string
     */
    private static String entryKey(DiffEntry entry) {
        return entry.comparisonType() + "|" + entry.componentType() + "|" + entry.name();
    }

    /**
     * Checks whether there are any applied changes with revertable backups.
     *
     * @return true if there are pending backups
     */
    public boolean hasAppliedChanges() {
        return !backups.isEmpty();
    }

    /**
     * Resets apply state: clears applied markers, deletes backups, disables apply mode.
     */
    private void resetApplyState() {
        deleteAllBackups();
        backups.clear();
        recentlyApplied.clear();
        applyDirections.clear();
        applyChangesEnabled = false;
        applyInProgress = false;
        selectedEntry = null;
        if (enableApplyCheckBox != null) enableApplyCheckBox.setSelected(false);
        updateActionBar();
    }

    /**
     * Disables apply changes mode without resetting applied history.
     */
    private void disableApplyChanges() {
        applyChangesEnabled = false;
        updateActionBar();
    }

    /**
     * Handles the "Enable Apply Changes" toggle. Checks on a pooled thread whether either Vault is a
     * production Vault, because that check calls the Vault API, then continues on the EDT with
     * {@link #confirmEnableApplyChanges}.
     */
    private void enableApplyChanges() {
        if (sourceClient == null || targetClient == null) {
            Messages.showErrorDialog(toolboxProject.getProject(),
                    "Both vaults must be authenticated before enabling apply changes.",
                    "Apply Changes");
            enableApplyCheckBox.setSelected(false);
            return;
        }

        VaultClient checkedSourceClient = sourceClient;
        VaultClient checkedTargetClient = targetClient;
        String checkedSourceDns = sourceClientDns;
        String checkedTargetDns = targetClientDns;
        enableApplyCheckBox.setEnabled(false);
        setStatus("Checking vault types");

        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            boolean productionVault = checkProductionVault(checkedSourceClient, checkedSourceDns)
                    || checkProductionVault(checkedTargetClient, checkedTargetDns);
            ApplicationManager.getApplication().invokeLater(() -> {
                enableApplyCheckBox.setEnabled(true);
                setStatus(" ");
                if (sourceClient != checkedSourceClient || targetClient != checkedTargetClient
                        || !enableApplyCheckBox.isSelected()) {
                    enableApplyCheckBox.setSelected(false);
                    return;
                }
                confirmEnableApplyChanges(productionVault);
            }, ModalityState.any());
        });
    }

    /**
     * Finishes enabling apply mode on the EDT once the production check is done. Refuses when either
     * Vault is a production Vault; otherwise shows the irreversibility warning and enables apply mode
     * if the user confirms.
     *
     * @param productionVault whether the source or target Vault is a production Vault
     */
    private void confirmEnableApplyChanges(boolean productionVault) {
        if (productionVault) {
            Message message = toolboxProject.newMessage();
            message.append("Apply changes cannot be enabled on a production vault.");
            message.showError();
            enableApplyCheckBox.setSelected(false);
            return;
        }

        int result = Messages.showOkCancelDialog(
                toolboxProject.getProject(),
                "<html><b>Warning: Apply Changes is Irreversible</b><br><br>" +
                "Enabling this feature allows you to deploy configurations directly between " +
                "Vault environments. These changes will immediately affect the target Vault.<br><br>" +
                "Do you want to enable apply changes?</html>",
                "Enable Apply Changes",
                "Enable",
                "Cancel",
                Messages.getWarningIcon());

        if (result != Messages.OK) {
            enableApplyCheckBox.setSelected(false);
            return;
        }

        applyChangesEnabled = true;
        updateActionBar();
        setStatus("Apply changes enabled. Select a file and choose a direction to apply.");
    }

    /**
     * Swaps the source and target vault configurations and discards the results of the last
     * comparison, whose source and target files no longer match the swapped Vaults.
     */
    private void swapVaults() {
        VaultClient savedSourceClient = sourceClient;
        String savedSourceDns = sourceClientDns;
        String savedSourceDnsText = sourceDnsLabel.getText();
        String savedSourceButtonText = sourceSignInButton.getText();
        Color savedSourceDnsColor = sourceDnsLabel.getForeground();
        String savedSourceAuthText = sourceAuthStatus.getText();
        Color savedSourceAuthColor = sourceAuthStatus.getForeground();

        sourceClient = targetClient;
        sourceClientDns = targetClientDns;
        sourceDnsLabel.setText(targetDnsLabel.getText());
        sourceDnsLabel.setForeground(targetDnsLabel.getForeground());
        sourceSignInButton.setText(targetSignInButton.getText());
        sourceAuthStatus.setText(targetAuthStatus.getText());
        sourceAuthStatus.setForeground(targetAuthStatus.getForeground());

        targetClient = savedSourceClient;
        targetClientDns = savedSourceDns;
        targetDnsLabel.setText(savedSourceDnsText);
        targetDnsLabel.setForeground(savedSourceDnsColor);
        targetSignInButton.setText(savedSourceButtonText);
        targetAuthStatus.setText(savedSourceAuthText);
        targetAuthStatus.setForeground(savedSourceAuthColor);

        discardComparisonResults();
        updateCompareButton();
    }

    /**
     * Checks whether a vault client is connected to a production environment.
     * First applies a quick DNS exemption for known non-production domains (vaultdev.com, vaultpvm.com),
     * then calls the Vault API to retrieve the domain type.
     *
     * @param client the vault client to check
     * @param dns    the vault DNS (used for the quick DNS exemption check)
     * @return true if the vault is a production environment
     */
    private static boolean checkProductionVault(VaultClient client, String dns) {
        if (client == null) return false;
        if (dns != null) {
            String lower = dns.toLowerCase();
            if (lower.contains("vaultdev.com") || lower.contains("vaultpvm.com")) return false;
        }
        try {
            DomainResponse response = client.newRequest(DomainRequest.class).retrieveDomainInformation();
            if (response != null && !response.isFailure() && response.getDomain() != null) {
                return "PRODUCTION".equalsIgnoreCase(response.getDomain().getDomainType());
            }
        } catch (Exception domainLookupFailure) {
            logger.warn("Could not determine production vault status for {}: {}", dns, domainLookupFailure.getMessage());
        }
        return false;
    }

    /**
     * Shows/hides the apply strip and refreshes button states and the applied banner.
     */
    private void updateActionBar() {
        updateVaultSelectionButtons();
        if (applyActionStrip == null) return;
        applyActionStrip.setVisible(applyChangesEnabled);

        if (!applyChangesEnabled || applyInProgress) {
            setApplyButtonsEnabled(false, false, false);
            updateAppliedBanner();
            return;
        }

        if (selectedEntry == null) {
            setApplyButtonsEnabled(false, false, false);
            applyToSourceButton.setToolTipText("Select a file to apply");
            applyToTargetButton.setToolTipText("Select a file to apply");
            revertButton.setToolTipText("Select a file to revert");
            updateAppliedBanner();
            return;
        }

        String key = entryKey(selectedEntry);
        boolean isApplied = recentlyApplied.contains(key);
        boolean hasBackup = backups.containsKey(key);
        boolean identical = STATUS_IDENTICAL.equals(selectedEntry.status());
        boolean canApplyToSource = !identical && selectedEntry.targetFile() != null && !isApplied;
        boolean canApplyToTarget = !identical && selectedEntry.sourceFile() != null && !isApplied;

        setApplyButtonsEnabled(canApplyToSource, isApplied, canApplyToTarget);

        String fullSource = getSourceDns();
        String fullTarget = getTargetDns();
        applyToSourceButton.setToolTipText(canApplyToSource ? "Deploy target content to " + fullSource
                : isApplied ? "Already applied" : "Not applicable for this entry");
        applyToTargetButton.setToolTipText(canApplyToTarget ? "Deploy source content to " + fullTarget
                : isApplied ? "Already applied" : "Not applicable for this entry");
        revertButton.setToolTipText(isApplied
                ? (hasBackup ? "Re-deploy original content to undo the applied change"
                             : "Re-deploy original content (no prior backup)")
                : "No applied change to revert");

        updateAppliedBanner();
    }

    /**
     * Sets the enabled state of the apply buttons.
     *
     * @param source true to enable apply to source button
     * @param revert true to enable revert button
     * @param target true to enable apply to target button
     */
    private void setApplyButtonsEnabled(boolean source, boolean revert, boolean target) {
        if (applyToSourceButton != null) applyToSourceButton.setEnabled(source);
        if (revertButton        != null) revertButton.setEnabled(revert);
        if (applyToTargetButton != null) applyToTargetButton.setEnabled(target);
    }

    /**
     * Updates the applied banner above the diff viewer based on the current selection.
     */
    private void updateAppliedBanner() {
        if (appliedBanner == null) return;
        if (selectedEntry != null && recentlyApplied.contains(entryKey(selectedEntry))) {
            Boolean toTarget = applyDirections.get(entryKey(selectedEntry));
            String dns = toTarget == null ? "vault"
                    : toTarget ? getTargetDns() : getSourceDns();
            appliedBannerLabel.setIcon(AllIcons.Actions.Checked);
            appliedBannerLabel.setText(" Applied to " + dns);
            appliedBanner.setVisible(true);
        } else {
            appliedBanner.setVisible(false);
        }
    }

    /**
     * Applies the selected diff entry's changes to the destination vault.
     *
     * @param entry    the diff entry to apply
     * @param toTarget true to apply source → target; false to apply target → source
     */
    private void applyChange(DiffEntry entry, boolean toTarget) {
        File fileToApply = toTarget ? entry.sourceFile() : entry.targetFile();
        if (fileToApply == null || !fileToApply.exists()) {
            Messages.showErrorDialog(toolboxProject.getProject(),
                    "The file to apply could not be found.", "Apply Error");
            return;
        }

        VaultClient destinationClient = toTarget ? targetClient : sourceClient;
        String destinationDns = toTarget ? getTargetDns() : getSourceDns();


        String key = entryKey(entry);
        File originalDestinationFile = toTarget ? entry.targetFile() : entry.sourceFile();
        if (originalDestinationFile != null && originalDestinationFile.exists() && !backups.containsKey(key)) {
            File backup = new File(originalDestinationFile.getAbsolutePath() + ".bak");
            try {
                FileUtils.copyFile(originalDestinationFile, backup);
                backups.put(key, backup);
            } catch (IOException backupFailure) {
                logger.warn("Could not create backup for {}: {}", key, backupFailure.getMessage());
            }
        }

        applyInProgress = true;
        updateVaultSelectionButtons();
        setApplyButtonsEnabled(false, false, false);
        setStatus("Checking vault type and applying changes to " + destinationDns);

        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            try {
                if (checkProductionVault(destinationClient, destinationDns)) {
                    ApplicationManager.getApplication().invokeLater(() -> {
                        File discardedBackup = backups.remove(key);
                        if (discardedBackup != null) discardedBackup.delete();
                        Message message = toolboxProject.newMessage();
                        message.append("This action cannot be performed on this vault.");
                        message.showError();
                        applyInProgress = false;
                        setStatus("Apply changes could not be completed for " + destinationDns + ".");
                        updateActionBar();
                    }, ModalityState.any());
                    return;
                }

                VaultResponse response = deployToVault(destinationClient, entry, fileToApply);
                boolean success = response != null && !response.isFailure();

                ApplicationManager.getApplication().invokeLater(() -> {
                    if (success) {
                        updateLocalDestinationFile(entry, toTarget, fileToApply);
                        recentlyApplied.add(key);
                        applyDirections.put(key, toTarget);
                        resultsTree.repaint();
                        showInlineDiff(entry);
                        setStatus("Changes applied to " + destinationDns + ".");
                    } else {
                        File discardedBackup = backups.remove(key);
                        if (discardedBackup != null) discardedBackup.delete();
                        setStatus("Failed to apply changes to " + destinationDns + ".");
                    }
                    applyInProgress = false;
                    showResultDialog(response, "Apply: " + entry.name() + " → " + destinationDns);
                    selectedEntry = entry;
                    updateActionBar();
                }, ModalityState.any());
            } catch (Exception applyFailure) {
                logger.error("Error applying changes for {}", key, applyFailure);
                ApplicationManager.getApplication().invokeLater(() -> {
                    applyInProgress = false;
                    File discardedBackup = backups.remove(key);
                    if (discardedBackup != null) discardedBackup.delete();
                    setStatus("Error applying changes.");
                    Messages.showErrorDialog(toolboxProject.getProject(),
                            "Exception: " + applyFailure.getMessage(),
                            "Apply: " + entry.name() + " → " + destinationDns);
                    updateActionBar();
                }, ModalityState.any());
            }
        });
    }

    /**
     * Deploys the given file's content to the destination vault.
     *
     * @param client      the vault client to deploy to
     * @param entry       the diff entry (used to determine type)
     * @param fileToApply the file whose content should be deployed
     * @return the vault response
     */
    private VaultResponse deployToVault(VaultClient client, DiffEntry entry, File fileToApply) throws Exception {
        if (entry.comparisonType() == ComparisonType.MDL) {
            String mdlContent = FileUtils.readFileToString(fileToApply, "UTF-8");
            return client.newRequest(MetaDataRequest.class)
                    .setRequestString(mdlContent)
                    .executeMDLScript();
        } else {
            byte[] bytes = FileUtils.readFileToByteArray(fileToApply);
            return client.newRequest(SDKRequest.class)
                    .setBinaryFile(fileToApply.getName(), bytes)
                    .addOrReplaceSingleSourceCodeFile();
        }
    }

    /**
     * Updates the local temp file in the destination directory to reflect the applied content.
     * For "Source Only" entries applying to target, this creates the target temp file.
     *
     * @param entry       the diff entry
     * @param toTarget    true if applying source → target
     * @param fileToApply the source file being applied
     */
    private void updateLocalDestinationFile(DiffEntry entry, boolean toTarget, File fileToApply) {
        File destinationFile = toTarget ? entry.targetFile() : entry.sourceFile();

        if (destinationFile == null) {
            File[] directories = comparisonDirectories.get(entry.comparisonType());
            if (directories == null) return;
            File fromDirectory = toTarget ? directories[0] : directories[1];
            File toDirectory   = toTarget ? directories[1] : directories[0];
            String relativePath = fromDirectory.toURI().relativize(fileToApply.toURI()).getPath();
            destinationFile = new File(toDirectory, relativePath);
        }

        try {
            destinationFile.getParentFile().mkdirs();
            FileUtils.copyFile(fileToApply, destinationFile);
        } catch (IOException localCopyFailure) {
            logger.warn("Could not update local dest file: {}", localCopyFailure.getMessage());
        }
    }

    /**
     * Reverts a previously applied change.
     * <ul>
     *   <li>If a backup exists ("Modified" entries): re-deploys the backup content.</li>
     *   <li>If no backup ("Source Only" / "Target Only" entries): deletes the newly
     *       created component from the destination vault.</li>
     * </ul>
     *
     * @param entry the diff entry to revert
     */
    private void revertChange(DiffEntry entry) {
        String key = entryKey(entry);
        Boolean wasAppliedToTarget = applyDirections.get(key);
        if (wasAppliedToTarget == null) {
            Messages.showErrorDialog(toolboxProject.getProject(),
                    "Cannot determine apply direction. This change cannot be automatically reverted.",
                    "Revert Error");
            return;
        }

        VaultClient clientToRevert = wasAppliedToTarget ? targetClient : sourceClient;
        String dns = wasAppliedToTarget ? getTargetDns() : getSourceDns();
        File backup = backups.get(key);

        if (backup == null || !backup.exists()) {

            File appliedFile = wasAppliedToTarget ? entry.sourceFile() : entry.targetFile();
            if (appliedFile == null || !appliedFile.exists()) {
                Messages.showErrorDialog(toolboxProject.getProject(),
                        "Cannot revert: the applied file is no longer accessible.", "Revert Error");
                return;
            }

            int result = Messages.showOkCancelDialog(
                    toolboxProject.getProject(),
                    "This will delete the component from " + dns + ".\n\n" +
                    "Are you sure you want to revert?",
                    "Revert Applied Change",
                    "Revert",
                    "Cancel",
                    Messages.getWarningIcon());
            if (result != Messages.OK) return;

            applyInProgress = true;
            updateVaultSelectionButtons();
        updateVaultSelectionButtons();
            setApplyButtonsEnabled(false, false, false);
            setStatus("Reverting (deleting from " + dns + ")");

            ApplicationManager.getApplication().executeOnPooledThread(() -> {
                try {
                    VaultResponse response = deleteFromVault(clientToRevert, entry, appliedFile);
                    boolean success = response != null && !response.isFailure();

                    ApplicationManager.getApplication().invokeLater(() -> {
                        applyInProgress = false;
                        if (success) {
                            removeLocalDestinationFile(entry, wasAppliedToTarget);
                            recentlyApplied.remove(key);
                            applyDirections.remove(key);
                            resultsTree.repaint();
                            showInlineDiff(entry);
                            setStatus("Changes reverted in " + dns + ".");
                        } else {
                            setStatus("Failed to revert in " + dns + ".");
                        }
                        showResultDialog(response, "Revert: " + entry.name() + " in " + dns);
                        selectedEntry = entry;
                        updateActionBar();
                    }, ModalityState.any());
                } catch (Exception deleteFailure) {
                    logger.error("Error reverting changes for {}", key, deleteFailure);
                    ApplicationManager.getApplication().invokeLater(() -> {
                        applyInProgress = false;
                        setStatus("Error reverting changes.");
                        Messages.showErrorDialog(toolboxProject.getProject(),
                                "Exception: " + deleteFailure.getMessage(),
                                "Revert: " + entry.name() + " in " + dns);
                        updateActionBar();
                    }, ModalityState.any());
                }
            });
            return;
        }

        int result = Messages.showOkCancelDialog(
                toolboxProject.getProject(),
                "This will re-deploy the original content to " + dns + ".\n\n" +
                "Are you sure you want to revert?",
                "Revert Applied Change",
                "Revert",
                "Cancel",
                Messages.getWarningIcon());
        if (result != Messages.OK) return;

        applyInProgress = true;
        updateVaultSelectionButtons();
        setApplyButtonsEnabled(false, false, false);
        setStatus("Reverting changes in " + dns);

        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            try {
                VaultResponse response = deployToVault(clientToRevert, entry, backup);
                boolean success = response != null && !response.isFailure();

                ApplicationManager.getApplication().invokeLater(() -> {
                    applyInProgress = false;
                    if (success) {
                        File destinationFile = wasAppliedToTarget ? entry.targetFile() : entry.sourceFile();
                        if (destinationFile != null) {
                            try {
                                FileUtils.copyFile(backup, destinationFile);
                            } catch (IOException restoreFailure) {
                                logger.warn("Could not restore local file from backup: {}", restoreFailure.getMessage());
                            }
                        }
                        backup.delete();
                        backups.remove(key);
                        recentlyApplied.remove(key);
                        applyDirections.remove(key);
                        resultsTree.repaint();
                        showInlineDiff(entry);
                        setStatus("Changes reverted in " + dns + ".");
                    } else {
                        setStatus("Failed to revert changes in " + dns + ".");
                    }
                    showResultDialog(response, "Revert: " + entry.name() + " in " + dns);
                    selectedEntry = entry;
                    updateActionBar();
                }, ModalityState.any());
            } catch (Exception redeployFailure) {
                logger.error("Error reverting changes for {}", key, redeployFailure);
                ApplicationManager.getApplication().invokeLater(() -> {
                    applyInProgress = false;
                    setStatus("Error reverting changes.");
                    Messages.showErrorDialog(toolboxProject.getProject(),
                            "Exception: " + redeployFailure.getMessage(),
                            "Revert: " + entry.name() + " in " + dns);
                    updateActionBar();
                }, ModalityState.any());
            }
        });
    }

    /**
     * Deletes a component from the destination vault. Used to revert a "Source Only" or
     * "Target Only" apply where no backup exists to re-deploy.
     *
     * @param client      the vault client to issue the delete against
     * @param entry       the diff entry (used to derive component type and name)
     * @param appliedFile the local file that was applied (used for SDK request body)
     * @return the vault response
     */
    private VaultResponse deleteFromVault(VaultClient client, DiffEntry entry, File appliedFile) throws Exception {
        if (entry.comparisonType() == ComparisonType.MDL) {
            String componentType = entry.componentType();
            String prefixDot = componentType + ".";
            String componentName = entry.name().startsWith(prefixDot)
                    ? entry.name().substring(prefixDot.length()) : entry.name();
            String dropStatement = "DROP " + componentType + " " + componentName + ";";
            return client.newRequest(MetaDataRequest.class)
                    .setRequestString(dropStatement)
                    .executeMDLScript();
        } else {
            String fullPath = entry.componentType() + "/" + entry.name();
            String componentName = fullPath.replace('/', '.').replace(".java", "");
            byte[] bytes = FileUtils.readFileToByteArray(appliedFile);
            return client.newRequest(SDKRequest.class)
                    .setBinaryFile(appliedFile.getName(), bytes)
                    .deleteSingleSourceCodeFile(componentName);
        }
    }

    /**
     * Removes the local temp file that was created in the destination directory by
     * {@link #updateLocalDestinationFile} when a "Source Only" or "Target Only" entry was applied.
     *
     * @param entry              the diff entry
     * @param wasAppliedToTarget true if the apply went source → target
     */
    private void removeLocalDestinationFile(DiffEntry entry, boolean wasAppliedToTarget) {
        File[] directories = comparisonDirectories.get(entry.comparisonType());
        if (directories == null) return;
        File fromDirectory = wasAppliedToTarget ? directories[0] : directories[1];
        File toDirectory   = wasAppliedToTarget ? directories[1] : directories[0];
        File appliedFile = wasAppliedToTarget ? entry.sourceFile() : entry.targetFile();
        if (appliedFile == null) return;
        String relativePath = fromDirectory.toURI().relativize(appliedFile.toURI()).getPath();
        File destinationFile = new File(toDirectory, relativePath);
        if (destinationFile.exists()) destinationFile.delete();
    }

    /**
     * Shows a synchronous result dialog for an apply or revert operation.
     * Mirrors the logic of {@code Deploy.showResults} but calls {@code Messages.*} directly
     * so the dialog appears immediately inside the modal Compare Environments dialog.
     *
     * @param response the vault response; may be {@code null}
     * @param title    the dialog title
     */
    private void showResultDialog(VaultResponse response, String title) {
        int errorCount = 0;
        int warningCount = 0;
        StringBuilder resultText = new StringBuilder();
        try {
            if (response == null) {
                resultText.append("No response received from vault.");
                errorCount = 1;
            } else {
                resultText.append(response.getResponseStatus());
                if (response.getResponseMessage() != null) {
                    resultText.append("\n\n").append(response.getResponseMessage());
                }
                if (response.hasErrors()) {
                    for (VaultResponse.APIResponseError error : response.getErrors()) {
                        resultText.append("\n").append(error.getMessage());
                        errorCount++;
                    }
                }
                if (response instanceof MdlExecuteResponse mdlResponse) {
                    MdlExecuteResponse.ScriptExecution scriptExecution = mdlResponse.getScriptExecution();
                    if (scriptExecution != null) {
                        warningCount = scriptExecution.getWarnings() != null ? scriptExecution.getWarnings() : 0;
                        errorCount += (scriptExecution.getFailures() != null ? scriptExecution.getFailures() : 0)
                                + (scriptExecution.getExceptions() != null ? scriptExecution.getExceptions() : 0);
                        resultText.append("\n\nmessage = ").append(scriptExecution.getMessage());
                        resultText.append("\nwarnings = ").append(scriptExecution.getWarnings());
                        resultText.append("\nfailures = ").append(scriptExecution.getFailures());
                        resultText.append("\nexceptions = ").append(scriptExecution.getExceptions());
                        resultText.append("\ncomponents_affected = ").append(scriptExecution.getComponentsAffected());
                    }
                    List<MdlExecuteResponse.StatementExecution> statements = mdlResponse.getStatementExecution();
                    if (statements != null) {
                        for (MdlExecuteResponse.StatementExecution statement : statements) {
                            resultText.append("\n\ncommand = ").append(statement.getCommand());
                            resultText.append("\ncomponent = ").append(statement.getComponent());
                            resultText.append("\nmessage = ").append(statement.getMessage());
                            resultText.append("\nresponse = ").append(statement.getResponse());
                            Object rawErrors = statement.get("errors");
                            if (rawErrors instanceof List<?> errors) {
                                for (Object errorObject : errors) {
                                    if (errorObject instanceof Map<?, ?> errorFields) {
                                        resultText.append("\n").append(errorFields.get("message"));
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } catch (Exception responseReadFailure) {
            errorCount = 1;
            resultText.append("\nexception = ").append(FailureText.of(responseReadFailure));
        }

        String text = resultText.toString();
        if (errorCount > 0) {
            Messages.showErrorDialog(toolboxProject.getProject(), text, title);
        } else if (warningCount > 0) {
            Messages.showWarningDialog(toolboxProject.getProject(), text, title);
        } else {
            Messages.showInfoMessage(toolboxProject.getProject(), text, title);
        }
    }

    /**
     * Deletes all backup files currently tracked.
     */
    private void deleteAllBackups() {
        for (File backup : backups.values()) {
            if (backup != null && backup.exists()) {
                backup.delete();
            }
        }
    }



    /**
     * Gets the source Vault DNS.
     *
     * @return the source DNS
     */
    private String getSourceDns() { return sourceClientDns; }

    /**
     * Gets the target Vault DNS.
     *
     * @return the target DNS
     */
    private String getTargetDns() { return targetClientDns; }

    /**
     * Updates the status bar text.
     *
     * @param text the text to set
     */
    private void setStatus(String text) { statusLabel.setText(text); }

    /**
     * Disposes panel resources. Cancels any in-flight comparison task (which triggers
     * cleanup of its own temp dir via {@code onCancel}), then deletes the last completed
     * run's temp dir and any backup files. Advances the run number first so callbacks from the
     * cancelled comparison are ignored.
     */
    @Override
    public void dispose() {
        comparisonRunId++;
        if (runningIndicator != null) {
            runningIndicator.cancel();
            runningIndicator = null;
        }
        deleteAllBackups();
        deleteTemporaryDirectory(lastComparisonBaseDirectory);
    }

    /**
     * Deletes temporary directories used for comparison.
     *
     * @param directory the base directory
     */
    private void deleteTemporaryDirectory(File directory) {
        if (directory == null) return;
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            try {
                FileUtils.deleteDirectory(directory);
            } catch (IOException deleteFailure) {
                logger.warn("Could not delete temp comparison dir: {}", directory, deleteFailure);
            }
        });
    }

    /**
     * Custom tree cell renderer for the diff result tree.
     * Non-static so it can access the panel's {@code recentlyApplied} set.
     */
    private class DiffTreeCellRenderer extends DefaultTreeCellRenderer {
        private static final Color SOURCE_ONLY = new JBColor(new Color(0, 128, 64),   new Color(80, 200, 120));
        private static final Color TARGET_ONLY = new JBColor(new Color(180, 40, 40),  new Color(220, 100, 100));
        private static final Color MODIFIED    = new JBColor(new Color(160, 90, 0),   new Color(210, 150, 50));
        private static final Color IDENTICAL   = JBColor.namedColor("Label.disabledForeground", JBColor.GRAY);
        private static final Color APPLIED     = new JBColor(new Color(0, 100, 200),  new Color(90, 155, 230));

        /**
         * Renders a section, component type group, or diff entry node with an icon, a count or status
         * label, and a color that shows whether the file is modified, only on one side, identical, or applied.
         *
         * @param tree     the tree being painted
         * @param value    the tree node to render
         * @param rowSelected whether the node is selected
         * @param expanded whether the node is expanded
         * @param leaf     whether the node is a leaf
         * @param row      the row index of the node
         * @param hasFocus whether the node has focus
         * @return this renderer, configured for the node
         */
        @Override
        public Component getTreeCellRendererComponent(JTree tree, Object value,
                boolean rowSelected, boolean expanded, boolean leaf, int row, boolean hasFocus) {
            super.getTreeCellRendererComponent(tree, value, rowSelected, expanded, leaf, row, hasFocus);

            if (!(value instanceof DefaultMutableTreeNode node)) return this;

            Font plain = tree.getFont().deriveFont(Font.PLAIN);
            Font bold  = tree.getFont().deriveFont(Font.BOLD);

            if (node.getUserObject() instanceof SectionNode section) {
                Icon icon = section.type() == ComparisonType.MDL
                        ? AllIcons.Nodes.Module
                        : AllIcons.Nodes.Package;
                setIcon(icon);
                setText(section.type().name() + "  (" + section.count() + ")");
                setFont(bold);
                if (!rowSelected) setForeground(tree.getForeground());

            } else if (node.getUserObject() instanceof GroupNode group) {
                setIcon(AllIcons.Nodes.Folder);
                setText(group.name() + "  (" + group.count() + ")");
                setFont(bold);
                if (!rowSelected) setForeground(tree.getForeground());

            } else if (node.getUserObject() instanceof DiffEntry entry) {
                setFont(plain);
                boolean applied = recentlyApplied.contains(entryKey(entry));

                if (applied) {
                    setIcon(AllIcons.Actions.Checked);
                    setText(entry.name() + "  (applied)");
                    setToolTipText("Changes applied");
                    if (!rowSelected) setForeground(APPLIED);
                } else if (STATUS_IDENTICAL.equals(entry.status())) {
                    setIcon(AllIcons.FileTypes.Text);
                    setText(entry.name());
                    setToolTipText("Identical");
                    if (!rowSelected) setForeground(IDENTICAL);
                } else {
                    Color statusColor = switch (entry.status()) {
                        case "Source Only" -> SOURCE_ONLY;
                        case "Target Only" -> TARGET_ONLY;
                        default            -> MODIFIED;
                    };
                    Icon statusIcon = switch (entry.status()) {
                        case "Source Only" -> AllIcons.General.Add;
                        case "Target Only" -> AllIcons.General.Remove;
                        default            -> AllIcons.Actions.Edit;
                    };
                    setIcon(statusIcon);
                    setText(entry.name());
                    setToolTipText(entry.status());
                    if (!rowSelected) setForeground(statusColor);
                }
            }
            return this;
        }
    }
}
