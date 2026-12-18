package com.veeva.vault.toolbox.intellij.language;

import com.intellij.openapi.fileTypes.LanguageFileType;
import icons.ToolboxIcons;
import org.jetbrains.annotations.NotNull;

import javax.swing.Icon;

/**
 * File type registration for the {@code .mdl} extension.
 */
public final class MdlFileType extends LanguageFileType {

    public static final MdlFileType INSTANCE = new MdlFileType();

    /** Creates the file type bound to {@link MdlLanguage#INSTANCE}; use {@link #INSTANCE}. */
    private MdlFileType() {
        super(MdlLanguage.INSTANCE);
    }

    /** Returns the file type name {@code "MDL File"}. */
    @NotNull
    @Override
    public String getName() {
        return "MDL File";
    }

    /** Returns the description {@code "MDL language file"} shown in file type settings. */
    @NotNull
    @Override
    public String getDescription() {
        return "MDL language file";
    }

    /** Returns the default extension {@code mdl}. */
    @NotNull
    @Override
    public String getDefaultExtension() {
        return "mdl";
    }

    /** Returns the {@code Mdl} toolbox icon. */
    @Override
    public Icon getIcon() {
        return ToolboxIcons.Mdl;
    }
}
