package com.veeva.vault.toolbox.intellij.language;

import com.intellij.openapi.fileTypes.LanguageFileType;
import icons.ToolboxIcons;
import org.jetbrains.annotations.NotNull;

import javax.swing.Icon;

/**
 * File type registration for the {@code .vpk} extension.
 */
public final class VpkFileType extends LanguageFileType {

    public static final VpkFileType INSTANCE = new VpkFileType();

    /** Creates the file type bound to {@link VpkLanguage#INSTANCE}; use {@link #INSTANCE}. */
    private VpkFileType() {
        super(VpkLanguage.INSTANCE);
    }

    /** Returns the file type name {@code "VPK File"}. */
    @NotNull
    @Override
    public String getName() {
        return "VPK File";
    }

    /** Returns the description {@code "VPK language file"} shown in file type settings. */
    @NotNull
    @Override
    public String getDescription() {
        return "VPK language file";
    }

    /** Returns the default extension {@code vpk}. */
    @NotNull
    @Override
    public String getDefaultExtension() {
        return "vpk";
    }

    /** Returns the {@code Vpk} toolbox icon. */
    @Override
    public Icon getIcon() {
        return ToolboxIcons.Vpk;
    }
}
