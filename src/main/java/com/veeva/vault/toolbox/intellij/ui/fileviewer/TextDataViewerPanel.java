package com.veeva.vault.toolbox.intellij.ui.fileviewer;

import com.veeva.vault.toolbox.intellij.ui.FailureText;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.EditorFactory;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.components.JBPanel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextArea;

import javax.swing.*;
import java.awt.*;
import java.io.File;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;

/**
 * A panel that uses the IntelliJ Editor framework to display text file content.
 * Provides a read-only view with syntax highlighting if the project context allows.
 */
public class TextDataViewerPanel extends JBPanel<TextDataViewerPanel> {
    private Editor editor;

    /**
     * Initializes the text data viewer panel.
     *
     * @param project          The current IntelliJ project.
     * @param textFile         The text file to display.
     * @param parentDisposable Disposable parent used to release the editor instance.
     */
    public TextDataViewerPanel(Project project, File textFile, Disposable parentDisposable) {
        setLayout(new BorderLayout());
        
        try {
            String content = StringUtil.convertLineSeparators(new String(Files.readAllBytes(textFile.toPath()), StandardCharsets.UTF_8));
            
            VirtualFile virtualFile = LocalFileSystem.getInstance().findFileByIoFile(textFile);
            
            Document document = EditorFactory.getInstance().createDocument(content);
            document.setReadOnly(true);
            
            if (virtualFile != null) {
                editor = EditorFactory.getInstance().createEditor(document, project, virtualFile, true);
            } else {
                editor = EditorFactory.getInstance().createViewer(document, project);
            }
            
            Disposer.register(parentDisposable, () -> {
                if (editor != null && !editor.isDisposed()) {
                    EditorFactory.getInstance().releaseEditor(editor);
                }
            });
            
            add(editor.getComponent(), BorderLayout.CENTER);
        } catch (Exception loadFailure) {
            JBTextArea textArea = new JBTextArea();
            textArea.setEditable(false);
            textArea.setText("Couldn't open the file: " + FailureText.of(loadFailure));
            add(new JBScrollPane(textArea), BorderLayout.CENTER);
        }
    }
}
