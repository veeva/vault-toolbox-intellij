package com.veeva.vault.toolbox.intellij.actions;

import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.veeva.vault.toolbox.intellij.language.MdlReferenceResolver;
import com.veeva.vault.toolbox.intellij.ui.MdlUsageSearch;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Editor right-click action: finds where the component referenced under the caret is used across
 * the extracted MDL files, showing the matches in a navigable popup.
 */
public class VaultFindUsagesAction extends MdlEditorActionBase {

    /**
     * Enables the action when the caret is on a reference with a component name.
     *
     * @param reference the reference at the caret, or {@code null}
     * @return {@code true} if the reference has a non-empty name
     */
    @Override
    protected boolean isEnabled(@Nullable MdlReferenceResolver.Ref reference) {
        return reference != null && reference.name != null && !reference.name.isEmpty();
    }

    /**
     * Searches the extracted MDL files for usages of the component named at the caret and shows the
     * matches in a popup anchored to the editor.
     *
     * @param event the action event
     */
    @Override
    public void actionPerformed(@NotNull AnActionEvent event) {
        Project project = event.getProject();
        Editor editor = editor(event);
        MdlReferenceResolver.Ref reference = resolve(event);
        if (project == null || editor == null || reference == null || reference.name == null) {
            return;
        }
        MdlUsageSearch.findInMdl(project, editor.getContentComponent(), reference.name);
    }
}
