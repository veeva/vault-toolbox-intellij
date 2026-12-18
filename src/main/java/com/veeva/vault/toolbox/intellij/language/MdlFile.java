package com.veeva.vault.toolbox.intellij.language;

import com.intellij.extapi.psi.PsiFileBase;
import com.intellij.openapi.fileTypes.FileType;
import com.intellij.psi.FileViewProvider;
import org.jetbrains.annotations.NotNull;

/**
 * PSI file representation for an MDL source file.
 */
public class MdlFile extends PsiFileBase {

    /**
     * Creates the PSI file for a MDL document.
     *
     * @param viewProvider the view provider supplying the document content
     */
    public MdlFile(@NotNull FileViewProvider viewProvider) {
        super(viewProvider, MdlLanguage.INSTANCE);
    }

    /** Returns {@link MdlFileType#INSTANCE}. */
    @NotNull
    @Override
    public FileType getFileType() {
        return MdlFileType.INSTANCE;
    }

    /** Returns {@code "MDL File"} for PSI viewers and debug output. */
    @Override
    public String toString() {
        return "MDL File";
    }
}
