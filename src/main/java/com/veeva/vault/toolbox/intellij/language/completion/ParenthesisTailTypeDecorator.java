package com.veeva.vault.toolbox.intellij.language.completion;

import com.intellij.codeInsight.TailType;
import com.intellij.codeInsight.completion.InsertionContext;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.codeInsight.lookup.TailTypeDecorator;
import com.intellij.openapi.editor.Editor;
import org.jetbrains.annotations.Nullable;

/**
 * Lookup element decorator that, after a completion is accepted, inserts a pair of
 * parentheses and positions the caret between them. Used for completions whose
 * resulting tokens take an argument list (for example MDL attributes).
 */
class ParenthesisTailTypeDecorator extends TailTypeDecorator<LookupElement> {

    /**
     * Wraps a lookup element so that accepting it appends {@code ()}.
     *
     * @param delegate the lookup element to decorate
     */
    public ParenthesisTailTypeDecorator(LookupElement delegate) {
        super(delegate);
    }

    /** Returns a new {@link ParenthesisTailType} for every accepted completion. */
    @Override
    protected @Nullable TailType computeTailType(InsertionContext insertionContext) {
        return new ParenthesisTailType();
    }

    /**
     * Tail type that inserts {@code ()} after the completed text and places the caret
     * between the parentheses.
     */
    private static class ParenthesisTailType extends TailType {
        /**
         * Inserts {@code (} and {@code )} at the tail offset and moves the caret back one
         * position so it sits between them.
         *
         * @param editor     the editor the completion was accepted in
         * @param tailOffSet the offset just after the completed text
         * @return the offset just after the inserted closing parenthesis
         */
        @Override
        public int processTail(Editor editor, int tailOffSet) {
            tailOffSet = insertChar(editor, tailOffSet, '(');
            tailOffSet = insertChar(editor, tailOffSet, ')');
            moveCaret(editor, tailOffSet, -1);
            return tailOffSet;
        }
    }
}
