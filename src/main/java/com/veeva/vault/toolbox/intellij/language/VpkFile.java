package com.veeva.vault.toolbox.intellij.language;

import com.intellij.extapi.psi.PsiFileBase;
import com.intellij.openapi.fileTypes.FileType;
import com.intellij.psi.FileViewProvider;
import org.jetbrains.annotations.NotNull;

/**
 * PSI file representation for a VPK package file.
 */
public class VpkFile extends PsiFileBase {

    /**
     * Creates the PSI file for a VPK document.
     *
     * @param viewProvider the view provider supplying the document content
     */
    public VpkFile(@NotNull FileViewProvider viewProvider) {
        super(viewProvider, VpkLanguage.INSTANCE);
    }

    /** Returns {@link VpkFileType#INSTANCE}. */
    @NotNull
    @Override
    public FileType getFileType() {
        return VpkFileType.INSTANCE;
    }

    /** Returns {@code "VPK File"} for PSI viewers and debug output. */
    @Override
    public String toString() {
        return "VPK File";
    }
}
