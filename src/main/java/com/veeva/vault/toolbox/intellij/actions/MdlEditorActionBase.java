package com.veeva.vault.toolbox.intellij.actions;

import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.editor.Editor;
import com.intellij.psi.PsiFile;
import com.veeva.vault.toolbox.intellij.language.MdlFile;
import com.veeva.vault.toolbox.intellij.language.MdlReferenceResolver;
import org.jetbrains.annotations.Nullable;

/**
 * Base for the editor right-click actions that operate on the Vault reference under the caret in
 * an MDL file. These actions exist so every schema capability (navigate, find usages, show docs)
 * is reachable from the mouse menu — users never have to learn a keyboard shortcut.
 */
abstract class MdlEditorActionBase extends AnAction {

    /**
     * Returns the editor the action was invoked from.
     *
     * @param event the action event
     * @return the editor, or {@code null} if the action was not invoked from an editor
     */
    @Nullable
    protected Editor editor(AnActionEvent event) {
        return event.getData(CommonDataKeys.EDITOR);
    }

    /**
     * Returns the PSI file open in the editor the action was invoked from.
     *
     * @param event the action event
     * @return the PSI file, or {@code null} if there is none
     */
    @Nullable
    protected PsiFile psiFile(AnActionEvent event) {
        return event.getData(CommonDataKeys.PSI_FILE);
    }

    /**
     * Resolves the Vault reference at the caret position in the current MDL editor.
     *
     * @param event the action event
     * @return the resolved reference, or {@code null} if nothing resolves at the caret
     */
    @Nullable
    protected MdlReferenceResolver.Ref resolve(AnActionEvent event) {
        return MdlReferenceResolver.resolveAtCaret(editor(event), psiFile(event));
    }

    /**
     * Shows the action only in MDL editors and enables it only when {@link #isEnabled} accepts the
     * reference at the caret.
     *
     * @param event the action event
     */
    @Override
    public void update(AnActionEvent event) {
        boolean inMdl = psiFile(event) instanceof MdlFile && editor(event) != null;
        event.getPresentation().setVisible(inMdl);
        event.getPresentation().setEnabled(inMdl && isEnabled(resolve(event)));
    }

    /** @return whether the action applies to the resolved reference (may be {@code null}). */
    protected abstract boolean isEnabled(@Nullable MdlReferenceResolver.Ref reference);

    /**
     * Runs {@link #update} on a background thread, because resolving the caret reference reads PSI.
     *
     * @return {@link ActionUpdateThread#BGT}
     */
    @Override
    public ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.BGT;
    }
}
