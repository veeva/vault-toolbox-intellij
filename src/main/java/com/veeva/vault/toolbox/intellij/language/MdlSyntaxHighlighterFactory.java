package com.veeva.vault.toolbox.intellij.language;

import com.intellij.openapi.fileTypes.SyntaxHighlighter;
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;

/**
 * Factory that supplies the IDE with an {@link MdlSyntaxHighlighter} instance for
 * each MDL file.
 */
public class MdlSyntaxHighlighterFactory extends SyntaxHighlighterFactory {
    /** Returns a new MDL syntax highlighter; the project and file are not used. */
    @NotNull
    @Override
    public SyntaxHighlighter getSyntaxHighlighter(Project project, VirtualFile virtualFile) {
        return new MdlSyntaxHighlighter();
    }
}
