package com.veeva.vault.toolbox.intellij.language.vql;

import com.intellij.openapi.fileTypes.LanguageFileType;
import icons.ToolboxIcons;
import org.jetbrains.annotations.NotNull;

import javax.swing.Icon;

/**
 * Defines the VQL file type backing the VQL Console editor. VQL is not associated with
 * on-disk files in normal use; the file type exists so the in-memory console document
 * gets syntax highlighting and completion.
 */
public final class VqlFileType extends LanguageFileType {

    /** The singleton instance of the VqlFileType. */
    public static final VqlFileType INSTANCE = new VqlFileType();

    /** Creates the file type bound to {@link VqlLanguage#INSTANCE}; use {@link #INSTANCE}. */
    private VqlFileType() {
        super(VqlLanguage.INSTANCE);
    }

    /** Returns the file type name {@code "VQL"}. */
    @NotNull
    @Override
    public String getName() {
        return "VQL";
    }

    /** Returns the description {@code "Vault Query Language"} shown in file type settings. */
    @NotNull
    @Override
    public String getDescription() {
        return "Vault Query Language";
    }

    /** Returns the default extension {@code vql}. */
    @NotNull
    @Override
    public String getDefaultExtension() {
        return "vql";
    }

    /** Returns the {@code Terminal} toolbox icon. */
    @Override
    public Icon getIcon() {
        return ToolboxIcons.Terminal;
    }
}
