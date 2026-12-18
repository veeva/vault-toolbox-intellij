package com.veeva.vault.toolbox.intellij.language.vql;

import com.intellij.extapi.psi.PsiFileBase;
import com.intellij.openapi.fileTypes.FileType;
import com.intellij.psi.FileViewProvider;
import org.jetbrains.annotations.NotNull;

/**
 * Represents a VQL document in the IntelliJ PSI tree.
 */
public class VqlFile extends PsiFileBase {

    /**
     * Creates the PSI file for a VQL document.
     *
     * @param viewProvider the view provider supplying the document content
     */
    public VqlFile(@NotNull FileViewProvider viewProvider) {
        super(viewProvider, VqlLanguage.INSTANCE);
    }

    /** Returns {@link VqlFileType#INSTANCE}. */
    @NotNull
    @Override
    public FileType getFileType() {
        return VqlFileType.INSTANCE;
    }

    /** Returns {@code "VQL File"} for PSI viewers and debug output. */
    @Override
    public String toString() {
        return "VQL File";
    }
}
