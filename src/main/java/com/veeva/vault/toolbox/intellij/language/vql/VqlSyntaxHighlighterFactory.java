package com.veeva.vault.toolbox.intellij.language.vql;

import com.intellij.openapi.fileTypes.SyntaxHighlighter;
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Factory for creating VQL syntax highlighters.
 */
public class VqlSyntaxHighlighterFactory extends SyntaxHighlighterFactory {

    /** Returns a new VQL syntax highlighter; the project and file are not used. */
    @NotNull
    @Override
    public SyntaxHighlighter getSyntaxHighlighter(@Nullable Project project, @Nullable VirtualFile virtualFile) {
        return new VqlSyntaxHighlighter();
    }
}
