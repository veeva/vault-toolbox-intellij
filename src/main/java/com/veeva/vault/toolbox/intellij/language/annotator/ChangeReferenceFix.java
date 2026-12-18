package com.veeva.vault.toolbox.intellij.language.annotator;

import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiFile;
import com.intellij.util.IncorrectOperationException;
import org.jetbrains.annotations.NotNull;

/**
 * Quick-fix that replaces the text in a range with a suggested name (e.g. correcting a typo'd
 * object reference to a real object name).
 */
class ChangeReferenceFix implements IntentionAction {

    private final TextRange range;
    private final String originalName;
    private final String replacement;

    /**
     * Creates a fix that replaces a flagged name.
     *
     * @param range        the document range of the flagged name when it was flagged
     * @param originalName the flagged name, so the fix can tell whether the range still holds it
     * @param replacement  the name to put in its place
     */
    ChangeReferenceFix(TextRange range, String originalName, String replacement) {
        this.range = range;
        this.originalName = originalName;
        this.replacement = replacement;
    }

    /** Returns the intention label naming the replacement. */
    @NotNull
    @Override
    public String getText() {
        return "Change to '" + replacement + "'";
    }

    /** Returns the family name that groups all Vault schema fixes. */
    @NotNull
    @Override
    public String getFamilyName() {
        return "Vault schema";
    }

    /**
     * Offers the fix only while the flagged range still holds the flagged name, so an edit made
     * after the file was annotated cannot make it overwrite unrelated text.
     *
     * @param project the current project
     * @param editor  the editor the fix would apply in
     * @param file    the file the fix would apply to
     * @return {@code true} when the range still holds the flagged name
     */
    @Override
    public boolean isAvailable(@NotNull Project project, Editor editor, PsiFile file) {
        if (file == null) {
            return false;
        }
        Document document = PsiDocumentManager.getInstance(project).getDocument(file);
        return document != null && rangeHoldsOriginalName(document);
    }

    /**
     * Replaces the flagged name with the suggestion, unless the range no longer holds the
     * flagged name.
     *
     * @param project the current project
     * @param editor  the editor the fix applies in
     * @param file    the file the fix applies to
     * @throws IncorrectOperationException never thrown by this fix
     */
    @Override
    public void invoke(@NotNull Project project, Editor editor, PsiFile file) throws IncorrectOperationException {
        Document document = PsiDocumentManager.getInstance(project).getDocument(file);
        if (document == null || !rangeHoldsOriginalName(document)) {
            return;
        }
        document.replaceString(range.getStartOffset(), range.getEndOffset(), replacement);
        PsiDocumentManager.getInstance(project).commitDocument(document);
    }

    /** Returns {@code true} so the platform runs {@link #invoke} inside a write action. */
    @Override
    public boolean startInWriteAction() {
        return true;
    }

    /**
     * Tells whether the document still holds the flagged name at the flagged range.
     *
     * @param document the document to check
     * @return {@code true} when the range lies within the document and its text equals the
     * flagged name
     */
    private boolean rangeHoldsOriginalName(Document document) {
        return range.getEndOffset() <= document.getTextLength()
                && originalName.equals(document.getText(range));
    }
}
