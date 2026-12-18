package com.veeva.vault.toolbox.intellij.ui;

import com.fasterxml.jackson.dataformat.xml.XmlMapper;
import com.intellij.icons.AllIcons;
import com.intellij.openapi.actionSystem.*;
import com.intellij.openapi.fileChooser.FileChooser;
import com.intellij.openapi.fileChooser.FileChooserDescriptor;
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.vfs.VfsUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBList;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.treeStructure.Tree;
import com.intellij.ui.TreeSpeedSearch;
import com.veeva.vault.toolbox.core.config.VaultPackage;
import com.veeva.vault.toolbox.core.models.CsvDataStep;
import com.veeva.vault.toolbox.core.models.CsvManifest;
import com.veeva.vault.toolbox.core.vpk.MdlCommand;
import com.veeva.vault.toolbox.core.vpk.MdlCommandSplitter;
import com.veeva.vault.toolbox.core.vpk.UnorderedPackageLayout;
import com.veeva.vault.toolbox.intellij.listeners.ToolboxTreeNodeListener;
import com.veeva.vault.toolbox.intellij.project.ToolboxProject;
import com.veeva.vault.toolbox.core.models.VpkBuildManifest;
import icons.ToolboxIcons;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.*;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreeNode;
import javax.swing.tree.TreePath;
import javax.swing.tree.TreeSelectionModel;
import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * Panel that displays and manages the hierarchy of components in a Vault VPK package.
 * Supports adding, removing, and reordering components (MDL, CSV, JSON).
 *
 * <p>Renders two distinct trees depending on {@link VpkBuildManifest#resolvedFormat()}: the
 * Ordered tree shows step label nodes and supports Move Up/Down and drag reorder; the
 * Unordered tree groups components by Type, data by dataset, and adds a Settings
 * group, with its own toolbar actions (Add Folder…, Preview Package Layout) chosen by
 * {@link #setFormat(VpkBuildManifest.Format)}.
 */
public class ComponentTreePanel extends JPanel {
	private static final Logger logger = LoggerFactory.getLogger(ComponentTreePanel.class);

	/** Build output and dependency folders that Add Folder never scans. */
	private static final Set<String> SKIPPED_FOLDER_NAMES = Set.of("build", "packages", "node_modules");

	private final ToolboxProject toolboxProject;
	private final VpkBuildManifest buildManifest;
	private JTree tree;
	private DefaultTreeModel treeModel;
	private ToolboxTreeNode rootNode;
	private ActionToolbar actionToolbar;
	private VpkBuildManifest.Format format;

	/**
	 * One MDL command resolved from a component's {@code .mdl} file, grouped by component Type for
	 * the Unordered components tree.
	 */
	private record ComponentLeaf(String name, String displayPath, VpkBuildManifest.Component component) {
	}

	/**
	 * One entry shown under the Unordered tree's "Problems" group: a display line plus the manifest
	 * item (a {@link VpkBuildManifest.Component} or a settings path {@link String}) it came from, so
	 * selecting it and choosing Remove removes the offending entry.
	 */
	private record ProblemEntry(String text, Object source) {
	}

	/**
	 * Initializes the component tree panel.
	 *
	 * @param toolboxProject The toolbox project context.
	 * @param buildManifest  The package build manifest to manage.
	 */
	public ComponentTreePanel(ToolboxProject toolboxProject, VpkBuildManifest buildManifest) {
		super();
		this.toolboxProject = toolboxProject;
		this.buildManifest = buildManifest;
		init();
	}

	/**
	 * Configures the UI components, toolbar, and initial tree state.
	 */
	private void init() {
		this.format = buildManifest.resolvedFormat();
		this.setLayout(new BorderLayout());
		ToolboxTreeNodeRenderer renderer = new ToolboxTreeNodeRenderer();
		rootNode = new ToolboxTreeNode("Components", true, ToolboxIcons.Menu);
		treeModel = new DefaultTreeModel(rootNode);

		tree = new Tree(treeModel);
		tree.setOpaque(false);
		tree.setCellRenderer(renderer);
		tree.addMouseListener(new ToolboxTreeNodeMouseListener(tree));

		tree.getSelectionModel().setSelectionMode(TreeSelectionModel.DISCONTIGUOUS_TREE_SELECTION);

		TreeSpeedSearch.installOn(tree);

		tree.setDragEnabled(format == VpkBuildManifest.Format.ORDERED);
		tree.setDropMode(DropMode.INSERT);
		tree.setTransferHandler(new ComponentTransferHandler());

		this.add(createToolbar(), BorderLayout.NORTH);
		this.add(new JScrollPane(tree), BorderLayout.CENTER);

		buildTree();
	}

	/**
	 * Switches between the Ordered and Unordered tree/toolbar and rebuilds the tree to match.
	 *
	 * @param newFormat the format to render
	 */
	public void setFormat(VpkBuildManifest.Format newFormat) {
		this.format = newFormat != null ? newFormat : VpkBuildManifest.Format.ORDERED;
		tree.setDragEnabled(format == VpkBuildManifest.Format.ORDERED);
		tree.clearSelection();
		if (actionToolbar != null) {
			actionToolbar.updateActionsAsync();
		}
		buildTree();
	}

	/**
	 * Creates the management toolbar with actions for modifying the component list. Move Up/Down
	 * and Preview/Add Folder are shown or hidden depending on {@link #format}.
	 *
	 * @return The toolbar component.
	 */
	private JComponent createToolbar() {
		DefaultActionGroup actionGroup = new DefaultActionGroup();

		actionGroup.add(new AnAction("Add Component", "Add a new component", AllIcons.General.Add) {
			/**
			 * Opens a file chooser and adds the chosen file to the package.
			 *
			 * @param event the action event
			 */
			@Override
			public void actionPerformed(@NotNull AnActionEvent event) {
				addComponent();
			}
		});

		actionGroup.add(new AnAction("Add Folder", "Add every .mdl/.csv file under a folder as components, "
				+ "and every .json file as settings", ToolboxIcons.Folder) {
			/**
			 * Opens a folder chooser and adds every supported file under the chosen folder.
			 *
			 * @param event the action event
			 */
			@Override
			public void actionPerformed(@NotNull AnActionEvent event) {
				addFolder();
			}
			/**
			 * Shows the action only for Unordered packages.
			 *
			 * @param event the action event
			 */
			@Override
			public void update(@NotNull AnActionEvent event) {
				event.getPresentation().setVisible(format == VpkBuildManifest.Format.UNORDERED);
			}
		});

		actionGroup.add(new AnAction("Remove Component", "Remove selected component(s)", AllIcons.General.Remove) {
			/**
			 * Removes the selected components and settings from the package.
			 *
			 * @param event the action event
			 */
			@Override
			public void actionPerformed(@NotNull AnActionEvent event) {
				removeSelected();
			}
			/**
			 * Enables the action when at least one component or setting is selected.
			 *
			 * @param event the action event
			 */
			@Override
			public void update(@NotNull AnActionEvent event) {
				event.getPresentation().setEnabled(!getSelectedComponents().isEmpty() || !getSelectedSettingsPaths().isEmpty());
			}
		});

		actionGroup.add(new AnAction("Move Up", "Move component up", AllIcons.Actions.MoveUp) {
			/**
			 * Moves the selected component one step earlier in the package.
			 *
			 * @param event the action event
			 */
			@Override
			public void actionPerformed(@NotNull AnActionEvent event) {
				moveComponentUp();
			}
			/**
			 * Shows the action only for Ordered packages and enables it when a single component
			 * that is not already first is selected.
			 *
			 * @param event the action event
			 */
			@Override
			public void update(@NotNull AnActionEvent event) {
				event.getPresentation().setVisible(format == VpkBuildManifest.Format.ORDERED);
				event.getPresentation().setEnabled(canMoveUp());
			}
		});

		actionGroup.add(new AnAction("Move Down", "Move component down", AllIcons.Actions.MoveDown) {
			/**
			 * Moves the selected component one step later in the package.
			 *
			 * @param event the action event
			 */
			@Override
			public void actionPerformed(@NotNull AnActionEvent event) {
				moveComponentDown();
			}
			/**
			 * Shows the action only for Ordered packages and enables it when a single component
			 * that is not already last is selected.
			 *
			 * @param event the action event
			 */
			@Override
			public void update(@NotNull AnActionEvent event) {
				event.getPresentation().setVisible(format == VpkBuildManifest.Format.ORDERED);
				event.getPresentation().setEnabled(canMoveDown());
			}
		});

		actionGroup.add(new AnAction("Preview Package Layout", "Preview the planned unordered package layout "
				+ "and its validation results", AllIcons.Actions.Preview) {
			/**
			 * Opens the package layout preview dialog.
			 *
			 * @param event the action event
			 */
			@Override
			public void actionPerformed(@NotNull AnActionEvent event) {
				previewPackageLayout();
			}
			/**
			 * Shows the action only for Unordered packages.
			 *
			 * @param event the action event
			 */
			@Override
			public void update(@NotNull AnActionEvent event) {
				event.getPresentation().setVisible(format == VpkBuildManifest.Format.UNORDERED);
			}
		});

		actionToolbar = ActionManager.getInstance().createActionToolbar("ComponentTreeToolbar", actionGroup, true);
		actionToolbar.setTargetComponent(this);
		return actionToolbar.getComponent();
	}

	/**
	 * Opens a file chooser to select a new component to add to the package.
	 */
	private void addComponent() {
		FileChooserDescriptor fileChooserDescriptor = FileChooserDescriptorFactory.createSingleFileOrFolderDescriptor();
		fileChooserDescriptor.setForcedToUseIdeaFileChooser(true);

		VirtualFile projectBaseDirectory = VfsUtil.findFileByIoFile(new File(toolboxProject.getProject().getBasePath()), true);
		fileChooserDescriptor.setRoots(projectBaseDirectory);
		VirtualFile chosenFile = FileChooser.chooseFile(fileChooserDescriptor, toolboxProject.getProject(), null);
		if (chosenFile != null) {
			String path = chosenFile.getPath();
			if (path != null && !path.isEmpty()) {
				String relativePath = path.replace(toolboxProject.getProject().getBasePath(), "");
				addComponent(relativePath);
			}
		}
	}

	/**
	 * Adds a component at the specified relative path and refreshes the tree. In Unordered mode a
	 * chosen {@code .json} file is added as a Vault setting instead of a component.
	 *
	 * @param path The relative project path of the component.
	 */
	private void addComponent(String path) {
		if (!isValidFileType(path)) {
			Messages.showErrorDialog(this, "Invalid file type. Only .mdl, .csv, and .json files are supported.", "Invalid File");
			return;
		}

		if (format == VpkBuildManifest.Format.UNORDERED) {
			addUnorderedComponent(path);
			return;
		}

		if (componentPathExists(path) || settingsPathExists(path)) {
			Messages.showWarningDialog(this, "'" + path + "' is already in this package.", "Duplicate Component");
			return;
		}

		VpkBuildManifest.Component component = new VpkBuildManifest.Component("", path);
		buildManifest.addComponent(component);
		regenerateStepLabels();
		buildTree();

		int newIndex = buildManifest.getComponents().size() - 1;
		selectComponentAtIndex(newIndex);
	}

	/**
	 * Adds a component in Unordered mode: {@code .json} files become Vault settings, {@code .mdl}
	 * and {@code .csv} files become components. Duplicate paths are rejected whether they are
	 * already present as a component or a setting.
	 *
	 * @param path the relative project path chosen by the user
	 */
	private void addUnorderedComponent(String path) {
		if (componentPathExists(path) || settingsPathExists(path)) {
			Messages.showWarningDialog(this, "Component with path '" + path + "' already exists.", "Duplicate Component");
			return;
		}

		if (path.toLowerCase().endsWith(".json")) {
			buildManifest.addSetting(path);
		} else {
			buildManifest.addComponent(new VpkBuildManifest.Component("", path));
			regenerateStepLabels();
		}
		buildTree();
	}

	/**
	 * Opens a folder chooser rooted at the project and recursively adds every {@code .mdl}/
	 * {@code .csv} file under it as a component and every Vault settings file (for example
	 * {@code general_settings__sys.json}) as a setting, in path order, skipping paths already present.
	 * Hidden folders and the {@link #SKIPPED_FOLDER_NAMES build output and dependency folders} are not
	 * scanned. Paths are stored relative to the project, with {@code /} separators on every platform.
	 */
	private void addFolder() {
		FileChooserDescriptor fileChooserDescriptor = FileChooserDescriptorFactory.createSingleFolderDescriptor();
		fileChooserDescriptor.setForcedToUseIdeaFileChooser(true);

		String basePath = toolboxProject.getProject().getBasePath();
		VirtualFile projectBaseDirectory = VfsUtil.findFileByIoFile(new File(basePath), true);
		fileChooserDescriptor.setRoots(projectBaseDirectory);
		VirtualFile chosenFolder = FileChooser.chooseFile(fileChooserDescriptor, toolboxProject.getProject(), null);
		if (chosenFolder == null) {
			return;
		}

		Path projectRoot = Path.of(basePath);
		Path folder = Path.of(chosenFolder.getPath());
		List<File> files = new ArrayList<>();
		try (Stream<Path> fileWalk = Files.walk(folder)) {
			fileWalk.filter(Files::isRegularFile)
					.filter(filePath -> !isInSkippedFolder(folder, filePath))
					.forEach(filePath -> files.add(filePath.toFile()));
		} catch (IOException scanFailure) {
			logger.error("Could not scan folder " + folder, scanFailure);
		}
		files.sort(Comparator.comparing(File::getPath));

		int addedComponents = 0;
		int addedSettings = 0;
		int alreadyPresent = 0;
		for (File file : files) {
			String lowerName = file.getName().toLowerCase();
			boolean isSettingsFile = UnorderedPackageLayout.isSettingsFileName(file.getName());
			if (!lowerName.endsWith(".mdl") && !lowerName.endsWith(".csv") && !isSettingsFile) {
				continue;
			}
			String path = "/" + projectRoot.relativize(file.toPath()).toString().replace(File.separatorChar, '/');
			if (componentPathExists(path) || settingsPathExists(path)) {
				alreadyPresent++;
				continue;
			}
			if (isSettingsFile) {
				buildManifest.addSetting(path);
				addedSettings++;
			} else {
				buildManifest.addComponent(new VpkBuildManifest.Component("", path));
				addedComponents++;
			}
		}

		if (addedComponents > 0) {
			regenerateStepLabels();
		}
		buildTree();

		Messages.showInfoMessage(toolboxProject.getProject(),
				"Added " + addedComponents + (addedComponents == 1 ? " component" : " components")
						+ " and " + addedSettings + (addedSettings == 1 ? " setting" : " settings") + ". "
						+ alreadyPresent + " already in the package.",
				"Add Folder");
	}

	/**
	 * Opens the Unordered package layout preview: the planned zip tree plus every validation error
	 * and warning.
	 */
	private void previewPackageLayout() {
		VaultPackage.UnorderedBuildResult result = VaultPackage.planUnordered(
				buildManifest, new File(toolboxProject.getProject().getBasePath()));
		new PackageLayoutPreviewDialog(toolboxProject.getProject(), result).show();
	}

	/**
	 * Checks if the given path represents a valid file type.
	 *
	 * @param path the file path
	 * @return true if valid, false otherwise
	 */
	private boolean isValidFileType(String path) {
		if (path == null) return false;
		String lowerPath = path.toLowerCase();
		return lowerPath.endsWith(".mdl") || lowerPath.endsWith(".csv") || lowerPath.endsWith(".json");
	}

	/**
	 * Checks whether a file found by Add Folder sits in a folder that is never scanned: a hidden
	 * folder or one of the {@link #SKIPPED_FOLDER_NAMES}, at any depth below the scanned folder.
	 *
	 * @param scannedFolder the folder the user chose
	 * @param filePath a file found under {@code scannedFolder}
	 * @return {@code true} if the file should be ignored
	 */
	private boolean isInSkippedFolder(Path scannedFolder, Path filePath) {
		Path relativeParent = scannedFolder.relativize(filePath).getParent();
		if (relativeParent == null) {
			return false;
		}
		for (Path folderName : relativeParent) {
			String name = folderName.toString();
			if (name.startsWith(".") || SKIPPED_FOLDER_NAMES.contains(name)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Checks whether a component with the given path is already in the manifest.
	 *
	 * @param path the manifest-relative path to look for
	 * @return {@code true} if a component has exactly this path
	 */
	private boolean componentPathExists(String path) {
		if (buildManifest.getComponents() == null) {
			return false;
		}
		for (VpkBuildManifest.Component component : buildManifest.getComponents()) {
			if (Objects.equals(component.getPath(), path)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Checks whether the manifest already lists the given path as a setting.
	 *
	 * @param path the relative project path to check
	 * @return {@code true} if {@code path} is already a manifest settings path
	 */
	private boolean settingsPathExists(String path) {
		return buildManifest.getSettings() != null && buildManifest.getSettings().contains(path);
	}

	/**
	 * Collects the manifest components behind the selected tree nodes, without duplicates.
	 * Group nodes and settings nodes are ignored.
	 *
	 * @return the selected components, in selection order; empty if none
	 */
	private List<VpkBuildManifest.Component> getSelectedComponents() {
		List<VpkBuildManifest.Component> components = new ArrayList<>();
		TreePath[] selectionPaths = tree.getSelectionPaths();
		if (selectionPaths != null) {
			for (TreePath path : selectionPaths) {
				ToolboxTreeNode selectedNode = (ToolboxTreeNode) path.getLastPathComponent();
				Object userObject = selectedNode.getUserObject();
				if (userObject instanceof VpkBuildManifest.Component && !components.contains(userObject)) {
					components.add((VpkBuildManifest.Component) userObject);
				}
			}
		}
		return components;
	}

	/**
	 * Returns the first selected manifest component.
	 *
	 * @return the first selected component, or {@code null} if none is selected
	 */
	private VpkBuildManifest.Component getSelectedComponent() {
		List<VpkBuildManifest.Component> selected = getSelectedComponents();
		return selected.isEmpty() ? null : selected.get(0);
	}

	/**
	 * Collects the settings paths behind the selected tree nodes, without duplicates.
	 *
	 * @return the settings paths behind the currently selected settings leaves, in either format
	 */
	private List<String> getSelectedSettingsPaths() {
		List<String> paths = new ArrayList<>();
		if (buildManifest.getSettings() == null) {
			return paths;
		}
		TreePath[] selectionPaths = tree.getSelectionPaths();
		if (selectionPaths != null) {
			for (TreePath path : selectionPaths) {
				ToolboxTreeNode selectedNode = (ToolboxTreeNode) path.getLastPathComponent();
				Object userObject = selectedNode.getUserObject();
				if (userObject instanceof String settingPath
						&& buildManifest.getSettings().contains(settingPath)
						&& !paths.contains(settingPath)) {
					paths.add(settingPath);
				}
			}
		}
		return paths;
	}

	/**
	 * Removes the current selection, dispatching to the Ordered or Unordered behaviour.
	 */
	private void removeSelected() {
		if (format == VpkBuildManifest.Format.UNORDERED) {
			removeSelectedUnordered();
		} else {
			removeComponent();
		}
	}

	/**
	 * Removes the selected components and settings from the manifest in Ordered mode, refreshes
	 * the tree, and selects the step that took the first removed component's place.
	 */
	private void removeComponent() {
		List<String> settingsPaths = getSelectedSettingsPaths();
		List<VpkBuildManifest.Component> components = getSelectedComponents();
		for (String path : settingsPaths) {
			buildManifest.removeSetting(path);
		}
		if (components.isEmpty() && !settingsPaths.isEmpty()) {
			buildTree();
		}
		if (!components.isEmpty()) {
			int minIndex = Integer.MAX_VALUE;
			for (VpkBuildManifest.Component component : components) {
				int index = buildManifest.getComponents().indexOf(component);
				if (index != -1 && index < minIndex) {
					minIndex = index;
				}
				buildManifest.removeComponent(component);
			}
			regenerateStepLabels();
			buildTree();

			if (buildManifest.getComponents().size() > 0 && minIndex != Integer.MAX_VALUE) {
				int newIndex = Math.min(minIndex, buildManifest.getComponents().size() - 1);
				selectComponentAtIndex(newIndex);
			}
		}
	}

	/**
	 * Counts the MDL commands in a component's {@code .mdl} file.
	 *
	 * @param component a manifest component
	 * @return the number of commands, or {@code 0} for non-MDL, missing, or unreadable files
	 */
	private int countMdlCommands(VpkBuildManifest.Component component) {
		String path = component.getPath();
		if (path == null || !path.toLowerCase().endsWith(".mdl")) {
			return 0;
		}
		File mdlFile = new File(toolboxProject.getProject().getBasePath(), path);
		try {
			return MdlCommandSplitter.split(Files.readString(mdlFile.toPath(), StandardCharsets.UTF_8)).size();
		} catch (IOException readFailure) {
			return 0;
		}
	}

	/**
	 * Removes the manifest component or settings path behind the selected Unordered tree leaves.
	 * Selecting a Type or group node removes nothing. The package lists whole {@code .mdl} files, so
	 * when a selected leaf comes from a file that defines several components, the user confirms
	 * removing the whole file first.
	 */
	private void removeSelectedUnordered() {
		List<VpkBuildManifest.Component> components = getSelectedComponents();
		List<String> settingsPaths = getSelectedSettingsPaths();
		if (components.isEmpty() && settingsPaths.isEmpty()) {
			return;
		}

		List<String> multiComponentFiles = new ArrayList<>();
		for (VpkBuildManifest.Component component : components) {
			int commandCount = countMdlCommands(component);
			if (commandCount > 1) {
				multiComponentFiles.add(component.getPath() + " (" + commandCount + " components)");
			}
		}
		if (!multiComponentFiles.isEmpty()) {
			int choice = Messages.showOkCancelDialog(toolboxProject.getProject(),
					"These files define several components. Removing them takes every component in the file "
							+ "out of the package:\n\n" + String.join("\n", multiComponentFiles),
					"Remove MDL File", "Remove", "Cancel", Messages.getWarningIcon());
			if (choice != Messages.OK) {
				return;
			}
		}

		for (VpkBuildManifest.Component component : components) {
			buildManifest.removeComponent(component);
		}
		for (String path : settingsPaths) {
			buildManifest.removeSetting(path);
		}
		regenerateStepLabels();
		buildTree();
	}

	/**
	 * Reorders the selected component one step up in the manifest.
	 */
	private void moveComponentUp() {
		int index = getSelectedComponentIndex();
		if (index > 0) {
			buildManifest.moveComponent(index, index - 1);
			regenerateStepLabels();
			buildTree();
			selectComponentAtIndex(index - 1);
		}
	}

	/**
	 * Reorders the selected component one step down in the manifest.
	 */
	private void moveComponentDown() {
		int index = getSelectedComponentIndex();
		if (index >= 0 && buildManifest.getComponents() != null && index < buildManifest.getComponents().size() - 1) {
			buildManifest.moveComponent(index, index + 1);
			regenerateStepLabels();
			buildTree();
			selectComponentAtIndex(index + 1);
		}
	}

	/**
	 * Recalculates the numerical step IDs for all components based on their current order. Called
	 * in both modes so switching back to Ordered keeps the existing order.
	 */
	private void regenerateStepLabels() {
		if (buildManifest.getComponents() != null) {
			for (int i = 0; i < buildManifest.getComponents().size(); i++) {
				VpkBuildManifest.Component component = buildManifest.getComponents().get(i);
				String step = String.format("%05d", (i + 1) * 10);
				component.setStep(step);
			}
		}
	}

	/**
	 * Returns the manifest index of the first selected component.
	 *
	 * @return the component's index in the manifest, or -1 if none is selected
	 */
	private int getSelectedComponentIndex() {
		VpkBuildManifest.Component selectedComponent = getSelectedComponent();
		if (selectedComponent != null && buildManifest.getComponents() != null) {
			return buildManifest.getComponents().indexOf(selectedComponent);
		}
		return -1;
	}

	/**
	 * Selects and scrolls to the top-level tree node at the given index. In the Ordered tree
	 * each top-level node is a component's step node, so the index matches the manifest index.
	 *
	 * @param index the index of the top-level node to select; out-of-range values are ignored
	 */
	private void selectComponentAtIndex(int index) {
		if (index >= 0 && index < rootNode.getChildCount()) {
			TreeNode node = rootNode.getChildAt(index);
			if (node instanceof ToolboxTreeNode) {
				TreePath path = new TreePath(((ToolboxTreeNode) node).getPath());
				tree.setSelectionPath(path);
				tree.scrollPathToVisible(path);
			}
		}
	}

	/**
	 * Checks if the selected component can be moved up.
	 *
	 * @return true if it can be moved up, false otherwise
	 */
	private boolean canMoveUp() {
		if (getSelectedComponents().size() != 1) return false;
		int index = getSelectedComponentIndex();
		return index > 0;
	}

	/**
	 * Checks if the selected component can be moved down.
	 *
	 * @return true if it can be moved down, false otherwise
	 */
	private boolean canMoveDown() {
		if (getSelectedComponents().size() != 1) return false;
		int index = getSelectedComponentIndex();
		return index >= 0 && buildManifest.getComponents() != null && index < buildManifest.getComponents().size() - 1;
	}

	/**
	 * Determines the file type from the path.
	 *
	 * @param path the file path
	 * @return the file type string
	 */
	private String getFileType(String path) {
		if (path == null) return "Unknown";
		String lowerPath = path.toLowerCase();
		if (lowerPath.endsWith(".mdl")) return "MDL";
		if (lowerPath.endsWith(".csv")) return "CSV";
		if (lowerPath.endsWith(".json")) return "JSON";
		return "Unknown";
	}

	/**
	 * Rebuilds the visual tree structure based on the current state of the build manifest and
	 * {@link #format}.
	 */
	void buildTree() {
		if (format == VpkBuildManifest.Format.UNORDERED) {
			buildUnorderedTree();
		} else {
			buildOrderedTree();
		}
	}

	/**
	 * Builds the Ordered tree: step label nodes with path children. If the manifest has settings (saved while in Unordered mode), a trailing greyed,
	 * non-interactive "Settings" node lists them, since they are not included in Ordered builds.
	 */
	private void buildOrderedTree() {
		rootNode.removeAllChildren();
		List<VpkBuildManifest.Component> components = buildManifest.getComponents();
		if (components != null && !components.isEmpty()) {
			for (VpkBuildManifest.Component component : components) {
				ToolboxTreeNode stepNode = new ToolboxTreeNode(component, true, ToolboxIcons.ComponentFolder);
				String type = getFileType(component.getPath());
				stepNode.setText(component.getStep());

				if ("CSV".equals(type)) {
					ToolboxTreeNode csvNode = new ToolboxTreeNode(component, true, ToolboxIcons.Database);
					csvNode.setText(component.getPath());
					csvNode.toolboxTreeNodeListener = new ToolboxTreeNodeListener() {
						/**
						 * Does nothing; single clicks only select the node.
						 *
						 * @param node the clicked node
						 */
						@Override
						public void singleClick(ToolboxTreeNode node) {}

						/**
						 * Opens the CSV data viewer for this component.
						 *
						 * @param node the double-clicked node
						 */
						@Override
						public void doubleClick(ToolboxTreeNode node) {
							openCsvDataViewer(component);
						}
					};
					stepNode.add(csvNode);

					String xmlPath = component.getPath().substring(0, component.getPath().lastIndexOf(".")) + ".xml";
					File xmlFile = new File(toolboxProject.getProject().getBasePath(), xmlPath);

					ToolboxTreeNode xmlNode = new ToolboxTreeNode(component, true, ToolboxIcons.Xml);
					if (xmlFile.exists()) {
						xmlNode.setText(xmlPath);
					} else {
						xmlNode.setText("{missing data manifest}");
					}

					xmlNode.toolboxTreeNodeListener = new ToolboxTreeNodeListener() {
						/**
						 * Does nothing; single clicks only select the node.
						 *
						 * @param node the clicked node
						 */
						@Override
						public void singleClick(ToolboxTreeNode node) {}

						/**
						 * Opens the CSV data manifest editor for this component.
						 *
						 * @param node the double-clicked node
						 */
						@Override
						public void doubleClick(ToolboxTreeNode node) {
							openCsvDataEditor(component);
						}
					};
					stepNode.add(xmlNode);
				} else {
					Icon pathIcon = ToolboxIcons.Component;
					if ("JSON".equals(type)) {
						pathIcon = ToolboxIcons.Json;
					}

					ToolboxTreeNode pathNode = new ToolboxTreeNode(component, true, pathIcon);
					pathNode.setText(component.getPath());
					stepNode.add(pathNode);
				}

				rootNode.add(stepNode);
			}
		}

		List<String> settingsPaths = buildManifest.getSettings();
		if (settingsPaths != null && !settingsPaths.isEmpty()) {
			ToolboxTreeNode settingsGroup = new ToolboxTreeNode(null, true, ToolboxIcons.Json);
			settingsGroup.setText(grey("Settings (Unordered only — not included in Ordered builds)"));
			for (String path : settingsPaths) {
				ToolboxTreeNode settingNode = new ToolboxTreeNode(path, true, ToolboxIcons.Json);
				settingNode.setText(grey(stripExtension(new File(path).getName()) + "  —  " + path));
				settingsGroup.add(settingNode);
			}
			rootNode.add(settingsGroup);
		}

		treeModel.reload();
		for (int i = 0; i < tree.getRowCount(); i++) {
			tree.expandRow(i);
		}
		tree.setRootVisible(false);
	}

	/**
	 * Builds the Unordered tree: {@code Components (N)} grouped by Type then component name,
	 * {@code Data (N)} grouped by dataset, {@code Settings (N)} one leaf per settings path, and
	 * (when non-empty) {@code Problems (N)} for missing files, empty files, and unparseable MDL.
	 * Missing data files are left out of dataset numbering, as in the build. Re-reads every
	 * referenced file on each rebuild; this panel is not meant to be rebuilt in a hot loop.
	 */
	private void buildUnorderedTree() {
		rootNode.removeAllChildren();

		String basePath = toolboxProject.getProject().getBasePath();
		Map<String, List<ComponentLeaf>> componentsByType = new TreeMap<>();
		List<ProblemEntry> problems = new ArrayList<>();
		List<VpkBuildManifest.Component> csvComponents = new ArrayList<>();
		int componentCount = 0;

		List<VpkBuildManifest.Component> components = buildManifest.getComponents();
		if (components != null) {
			for (VpkBuildManifest.Component component : components) {
				String path = component.getPath();
				String type = getFileType(path);

				if ("CSV".equals(type)) {
					if (new File(basePath, path).exists()) {
						csvComponents.add(component);
					} else {
						problems.add(new ProblemEntry("{missing file} " + path, component));
					}
					continue;
				}
				if (!"MDL".equals(type)) {
					problems.add(new ProblemEntry("{unsupported component file} " + path, component));
					continue;
				}

				File mdlFile = new File(basePath, path);
				if (!mdlFile.exists()) {
					problems.add(new ProblemEntry("{missing file} " + path, component));
					continue;
				}

				String content;
				try {
					content = new String(Files.readAllBytes(mdlFile.toPath()), StandardCharsets.UTF_8);
				} catch (IOException readFailure) {
					problems.add(new ProblemEntry("{unparseable MDL} " + path, component));
					continue;
				}

				List<MdlCommand> mdlCommands = MdlCommandSplitter.split(content);
				if (mdlCommands.isEmpty()) {
					problems.add(new ProblemEntry("{no MDL commands} " + path, component));
				}
				for (MdlCommand mdlCommand : mdlCommands) {
					if (mdlCommand.type() == null || mdlCommand.name() == null) {
						problems.add(new ProblemEntry("{unparseable MDL} " + path, component));
						continue;
					}
					componentsByType.computeIfAbsent(mdlCommand.type(), key -> new ArrayList<>())
							.add(new ComponentLeaf(mdlCommand.name(), path, component));
					componentCount++;
				}
			}
		}

		ToolboxTreeNode componentsGroup = new ToolboxTreeNode(null, true, ToolboxIcons.ComponentFolder);
		componentsGroup.setText("Components (" + componentCount + ")");
		for (Map.Entry<String, List<ComponentLeaf>> typeEntry : componentsByType.entrySet()) {
			List<ComponentLeaf> leaves = typeEntry.getValue();
			leaves.sort(Comparator.comparing(ComponentLeaf::name));

			ToolboxTreeNode typeNode = new ToolboxTreeNode(null, true, ToolboxIcons.ComponentFolder);
			typeNode.setText(typeEntry.getKey() + " (" + leaves.size() + ")");
			for (ComponentLeaf leaf : leaves) {
				ToolboxTreeNode leafNode = new ToolboxTreeNode(leaf.component(), true, ToolboxIcons.Component);
				leafNode.setText(leaf.name() + "  —  " + leaf.displayPath());
				typeNode.add(leafNode);
			}
			componentsGroup.add(typeNode);
		}
		rootNode.add(componentsGroup);

		ToolboxTreeNode dataGroup = new ToolboxTreeNode(null, true, ToolboxIcons.Database);
		dataGroup.setText("Data (" + csvComponents.size() + ")");
		int datasetIndex = 0;
		for (VpkBuildManifest.Component component : csvComponents) {
			datasetIndex++;
			String datasetId = String.format("DSET-%05d", datasetIndex);
			String objectName = readCsvObject(component.getPath());
			String folderName = datasetId + "-" + (objectName != null ? objectName : "{no object}");

			ToolboxTreeNode datasetNode = new ToolboxTreeNode(null, true, ToolboxIcons.Database);
			datasetNode.setText(folderName);

			ToolboxTreeNode csvNode = new ToolboxTreeNode(component, true, ToolboxIcons.Database);
			csvNode.setText(component.getPath());
			csvNode.toolboxTreeNodeListener = new ToolboxTreeNodeListener() {
				/**
				 * Does nothing; single clicks only select the node.
				 *
				 * @param node the clicked node
				 */
				@Override
				public void singleClick(ToolboxTreeNode node) {}

				/**
				 * Opens the CSV data viewer for this component.
				 *
				 * @param node the double-clicked node
				 */
				@Override
				public void doubleClick(ToolboxTreeNode node) {
					openCsvDataViewer(component);
				}
			};
			datasetNode.add(csvNode);

			String xmlPath = component.getPath().substring(0, component.getPath().lastIndexOf(".")) + ".xml";
			File xmlFile = new File(basePath, xmlPath);
			ToolboxTreeNode xmlNode = new ToolboxTreeNode(component, true, ToolboxIcons.Xml);
			xmlNode.setText(xmlFile.exists() ? xmlPath : "{missing data manifest}");
			xmlNode.toolboxTreeNodeListener = new ToolboxTreeNodeListener() {
				/**
				 * Does nothing; single clicks only select the node.
				 *
				 * @param node the clicked node
				 */
				@Override
				public void singleClick(ToolboxTreeNode node) {}

				/**
				 * Opens the CSV data manifest editor for this component.
				 *
				 * @param node the double-clicked node
				 */
				@Override
				public void doubleClick(ToolboxTreeNode node) {
					openCsvDataEditor(component);
				}
			};
			datasetNode.add(xmlNode);

			dataGroup.add(datasetNode);
		}
		rootNode.add(dataGroup);

		List<String> settingsPaths = buildManifest.getSettings();
		List<String> validSettings = new ArrayList<>();
		if (settingsPaths != null) {
			for (String path : settingsPaths) {
				File settingsFile = new File(basePath, path);
				if (!settingsFile.exists()) {
					problems.add(new ProblemEntry("{missing file} " + path, path));
				} else {
					validSettings.add(path);
				}
			}
		}

		ToolboxTreeNode settingsGroup = new ToolboxTreeNode(null, true, ToolboxIcons.Json);
		settingsGroup.setText("Settings (" + validSettings.size() + ")");
		for (String path : validSettings) {
			ToolboxTreeNode settingNode = new ToolboxTreeNode(path, true, ToolboxIcons.Json);
			settingNode.setText(stripExtension(new File(path).getName()) + "  —  " + path);
			settingsGroup.add(settingNode);
		}
		rootNode.add(settingsGroup);

		if (!problems.isEmpty()) {
			ToolboxTreeNode problemsGroup = new ToolboxTreeNode(null, true, AllIcons.General.Error);
			problemsGroup.setText("Problems (" + problems.size() + ")");
			for (ProblemEntry problem : problems) {
				ToolboxTreeNode problemNode = new ToolboxTreeNode(problem.source(), true, AllIcons.General.Error);
				problemNode.setText(problem.text());
				problemsGroup.add(problemNode);
			}
			rootNode.add(problemsGroup);
		}

		treeModel.reload();
		for (int i = 0; i < tree.getRowCount(); i++) {
			tree.expandRow(i);
		}
		tree.setRootVisible(false);
	}

	/**
	 * Reads the {@code <object>} value from a CSV component's sibling {@code .xml} manifest.
	 *
	 * @param csvPath the relative project path of the CSV file
	 * @return the object name, or {@code null} if the manifest is missing, unreadable, or has no object
	 */
	private String readCsvObject(String csvPath) {
		String xmlPath = csvPath.substring(0, csvPath.lastIndexOf(".")) + ".xml";
		File xmlFile = new File(toolboxProject.getProject().getBasePath(), xmlPath);
		if (!xmlFile.exists()) {
			return null;
		}
		try {
			CsvManifest manifest = new XmlMapper().readValue(xmlFile, CsvManifest.class);
			CsvDataStep dataStep = manifest.getCsvDataStep();
			String objectName = dataStep != null ? dataStep.getObject() : null;
			return (objectName != null && !objectName.isBlank()) ? objectName : null;
		} catch (Exception failure) {
			return null;
		}
	}

	/**
	 * Strips the extension from a file name.
	 *
	 * @param fileName the file name
	 * @return the file name without its extension
	 */
	private static String stripExtension(String fileName) {
		int dotIndex = fileName.lastIndexOf('.');
		return dotIndex < 0 ? fileName : fileName.substring(0, dotIndex);
	}

	/**
	 * Wraps {@code text} in HTML markup rendering it in a grey font, for non-interactive tree nodes.
	 *
	 * @param text the plain display text
	 * @return the HTML-wrapped, greyed display text
	 */
	private static String grey(String text) {
		String escaped = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
		return "<html><font color=\"gray\">" + escaped + "</font></html>";
	}

	/**
	 * Opens the CSV data editor for the specified component.
	 *
	 * @param component The component whose data manifest should be edited.
	 */
	private void openCsvDataEditor(VpkBuildManifest.Component component) {
		File csvFile = new File(toolboxProject.getProject().getBasePath(), component.getPath());
		if (csvFile.exists()) {
			CsvDataEditorDialog dialog = new CsvDataEditorDialog(toolboxProject, csvFile);
			if (dialog.showAndGet()) {
				buildTree();
			}
		} else {
			Messages.showErrorDialog(this, "The CSV file doesn't exist: " + csvFile.getAbsolutePath(), "CSV Data Editor");
		}
	}

	/**
	 * Opens the CSV data viewer for the specified component.
	 *
	 * @param component The component whose CSV data should be viewed.
	 */
	private void openCsvDataViewer(VpkBuildManifest.Component component) {
		File csvFile = new File(toolboxProject.getProject().getBasePath(), component.getPath());
		if (csvFile.exists()) {
			CsvDataViewerDialog dialog = new CsvDataViewerDialog(toolboxProject.getProject(), csvFile);
			dialog.show();
		} else {
			Messages.showErrorDialog(this, "The CSV file doesn't exist: " + csvFile.getAbsolutePath(), "CSV Data Viewer");
		}
	}

	/**
	 * Handles drag and drop operations within the component tree. Refuses drops in Unordered mode,
	 * where the tree order has no effect on the build and reordering is not offered.
	 */
	private class ComponentTransferHandler extends TransferHandler {
		private DataFlavor componentsFlavor;

		/**
		 * Creates the handler and its JVM-local data flavor for arrays of manifest components.
		 * If the flavor cannot be created, the error is logged and all drops are refused.
		 */
		public ComponentTransferHandler() {
			try {
				String mimeType = DataFlavor.javaJVMLocalObjectMimeType + ";class=\"" +
						VpkBuildManifest.Component[].class.getName() + "\"";
				componentsFlavor = new DataFlavor(mimeType);
			} catch (ClassNotFoundException missingClass) {
				logger.error("ClassNotFound: " + missingClass.getMessage());
			}
		}

		/**
		 * Accepts a drop only in Ordered mode, when the dragged data is a set of components
		 * and the drop lands on a tree path.
		 *
		 * @param support the drop details
		 * @return {@code true} if the drop is accepted
		 */
		@Override
		public boolean canImport(TransferSupport support) {
			if (format == VpkBuildManifest.Format.UNORDERED) return false;
			if (!support.isDrop() || componentsFlavor == null) return false;
			support.setShowDropLocation(true);
			if (!support.isDataFlavorSupported(componentsFlavor)) return false;

			JTree.DropLocation dropLocation = (JTree.DropLocation) support.getDropLocation();
			TreePath dropPath = dropLocation.getPath();
			return dropPath != null;
		}

		/**
		 * Packages the selected components for dragging.
		 *
		 * @param source the tree the drag started from
		 * @return the transferable, or {@code null} if no component is selected
		 */
		@Override
		protected Transferable createTransferable(JComponent source) {
			List<VpkBuildManifest.Component> selected = getSelectedComponents();
			if (selected.isEmpty()) return null;
			return new Transferable() {
				/**
				 * Returns the single supported flavor, an array of manifest components.
				 *
				 * @return the supported data flavors
				 */
				@Override
				public DataFlavor[] getTransferDataFlavors() { return new DataFlavor[]{componentsFlavor}; }
				/**
				 * Checks whether the given flavor is the component-array flavor.
				 *
				 * @param flavor the requested flavor
				 * @return {@code true} if the flavor is supported
				 */
				@Override
				public boolean isDataFlavorSupported(DataFlavor flavor) { return componentsFlavor.equals(flavor); }
				/**
				 * Returns the dragged components.
				 *
				 * @param flavor the requested flavor
				 * @return the dragged components as an array
				 * @throws UnsupportedFlavorException if {@code flavor} is not the component-array flavor
				 */
				@Override
				public Object getTransferData(DataFlavor flavor) throws UnsupportedFlavorException {
					if (!isDataFlavorSupported(flavor)) throw new UnsupportedFlavorException(flavor);
					return selected.toArray(new VpkBuildManifest.Component[0]);
				}
			};
		}

		/**
		 * Allows components to be moved, not copied.
		 *
		 * @param source the tree the drag started from
		 * @return {@link TransferHandler#MOVE}
		 */
		@Override
		public int getSourceActions(JComponent source) {
			return MOVE;
		}

		/**
		 * Moves the dragged components to the drop position: before the component they were dropped
		 * on, or at the insertion point between steps (the end when there is none), then renumbers the
		 * steps and reselects the moved components. The position accounts for dragged components that
		 * were above it, so dragging down lands where the user dropped.
		 *
		 * @param support the drop details
		 * @return {@code true} if the components were moved
		 */
		@Override
		public boolean importData(TransferSupport support) {
			if (!canImport(support)) return false;

			try {
				VpkBuildManifest.Component[] draggedComponents = (VpkBuildManifest.Component[]) support.getTransferable().getTransferData(componentsFlavor);
				JTree.DropLocation dropLocation = (JTree.DropLocation) support.getDropLocation();
				TreePath dropPath = dropLocation.getPath();

				ToolboxTreeNode dropTargetNode = (ToolboxTreeNode) dropPath.getLastPathComponent();
				Object userObject = dropTargetNode.getUserObject();
				List<VpkBuildManifest.Component> componentsList = buildManifest.getComponents();
				int dropIndex;
				if (userObject instanceof VpkBuildManifest.Component) {
					dropIndex = componentsList.indexOf((VpkBuildManifest.Component) userObject);
				} else if (dropTargetNode == rootNode) {
					int insertionIndex = dropLocation.getChildIndex();
					dropIndex = insertionIndex >= 0 ? Math.min(insertionIndex, componentsList.size()) : componentsList.size();
				} else {
					return false;
				}

				int draggedFromAbove = 0;
				for (VpkBuildManifest.Component draggedComponent : draggedComponents) {
					int originalIndex = componentsList.indexOf(draggedComponent);
					if (originalIndex >= 0 && originalIndex < dropIndex) {
						draggedFromAbove++;
					}
				}
				for (VpkBuildManifest.Component draggedComponent : draggedComponents) {
					componentsList.remove(draggedComponent);
				}
				dropIndex -= draggedFromAbove;

				dropIndex = Math.min(dropIndex, componentsList.size());
				for (int i = 0; i < draggedComponents.length; i++) {
					componentsList.add(dropIndex + i, draggedComponents[i]);
				}

				regenerateStepLabels();
				buildTree();

				tree.clearSelection();
				for (VpkBuildManifest.Component draggedComponent : draggedComponents) {
					int newIndex = buildManifest.getComponents().indexOf(draggedComponent);
					if (newIndex != -1) {
						TreeNode node = rootNode.getChildAt(newIndex);
						TreePath path = new TreePath(((ToolboxTreeNode) node).getPath());
						tree.addSelectionPath(path);
						tree.scrollPathToVisible(path);
					}
				}
				return true;
			} catch (Exception failure) {
				logger.error("Import data failed: " + failure.getMessage(), failure);
			}
			return false;
		}
	}

	/**
	 * Modal preview of an Unordered package's planned layout: the planned zip entry paths, plus
	 * every validation error and warning found by {@link VaultPackage#planUnordered}.
	 */
	private static class PackageLayoutPreviewDialog extends DialogWrapper {
		private final VaultPackage.UnorderedBuildResult result;

		/**
		 * Creates and initializes the preview dialog.
		 *
		 * @param project the project the dialog belongs to
		 * @param result  the planned layout and its validation results
		 */
		PackageLayoutPreviewDialog(Project project, VaultPackage.UnorderedBuildResult result) {
			super(project, true);
			this.result = result;
			setTitle("Package Layout Preview");
			init();
		}

		/**
		 * Builds the dialog body: the planned entry paths on top and the errors and warnings,
		 * or a "No problems found" line, underneath.
		 *
		 * @return the dialog's center panel
		 */
		@Override
		protected @Nullable JComponent createCenterPanel() {
			JPanel panel = new JPanel(new BorderLayout());

			JBList<String> pathList = new JBList<>(result.getPlan().targetPaths());
			JBScrollPane pathScrollPane = new JBScrollPane(pathList);
			pathScrollPane.setPreferredSize(new Dimension(640, 320));
			panel.add(pathScrollPane, BorderLayout.CENTER);

			JPanel problemsPanel = new JPanel();
			problemsPanel.setLayout(new BoxLayout(problemsPanel, BoxLayout.Y_AXIS));
			List<String> errors = result.getErrors();
			List<String> warnings = result.getWarnings();
			if (errors.isEmpty() && warnings.isEmpty()) {
				problemsPanel.add(new JBLabel("No problems found", AllIcons.General.InspectionsOK, SwingConstants.LEFT));
			} else {
				for (String error : errors) {
					problemsPanel.add(new JBLabel(error, AllIcons.General.Error, SwingConstants.LEFT));
				}
				for (String warning : warnings) {
					problemsPanel.add(new JBLabel(warning, AllIcons.General.Warning, SwingConstants.LEFT));
				}
			}
			JBScrollPane problemsScrollPane = new JBScrollPane(problemsPanel);
			problemsScrollPane.setPreferredSize(new Dimension(640, 160));
			panel.add(problemsScrollPane, BorderLayout.SOUTH);

			return panel;
		}

		/**
		 * Offers only an OK button, since the preview changes nothing.
		 *
		 * @return the dialog actions
		 */
		@NotNull
		@Override
		protected Action[] createActions() {
			return new Action[]{getOKAction()};
		}
	}
}
