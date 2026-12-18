package com.veeva.vault.toolbox.intellij.language.completion;

import com.intellij.codeInsight.completion.CompletionParameters;
import com.intellij.codeInsight.completion.CompletionProvider;
import com.intellij.codeInsight.completion.CompletionResultSet;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiElement;
import com.intellij.util.ProcessingContext;
import com.veeva.vault.toolbox.intellij.language.MdlPsiContext;
import com.veeva.vault.toolbox.intellij.metadata.MetadataIndex;
import com.veeva.vault.toolbox.intellij.metadata.MetadataService;
import com.veeva.vault.toolbox.intellij.metadata.mdl.MdlReferenceKindRegistry;
import com.veeva.vault.toolbox.intellij.metadata.mdl.MdlReferenceKindRegistry.RefKind;
import com.veeva.vault.toolbox.intellij.metadata.model.FieldMeta;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * Suggests Vault component names inside reference-bearing string slots — e.g. object names
 * inside {@code object('…')} or picklist names inside {@code picklist('…')}. The slot's
 * reference kind is resolved via {@link MdlReferenceKindRegistry}; unmapped slots produce no
 * suggestions, so this provider never adds noise to ordinary string literals.
 */
class ReferenceValueCompletionProvider extends CompletionProvider<CompletionParameters> {

    /**
     * Adds the component names that fit the reference slot at the caret, matched against the
     * text typed so far. Adds nothing when the slot is not a mapped reference or the metadata
     * index is not ready.
     *
     * @param parameters        the completion parameters, giving the caret position
     * @param processingContext the completion processing context (not used)
     * @param resultSet         the result set that receives the suggestions
     */
    @Override
    protected void addCompletions(
            @NotNull CompletionParameters parameters,
            @NotNull ProcessingContext processingContext,
            @NotNull CompletionResultSet resultSet) {
        PsiElement position = parameters.getPosition();
        String attributeName = MdlPsiContext.attributeNameOf(position);
        if (attributeName == null) {
            return;
        }
        RefKind kind = MdlReferenceKindRegistry.kindFor(MdlPsiContext.componentTypeOf(position), attributeName);
        if (kind == RefKind.NONE) {
            return;
        }

        Project project = position.getProject();
        MetadataService service = MetadataService.getInstance(project);
        if (service == null) {
            return;
        }
        MetadataIndex index = service.getIndex();
        if (!index.isReady()) {
            return;
        }

        Collection<String> names = namesFor(kind, index, service, position);
        if (names.isEmpty()) {
            return;
        }

        String prefix = typedPrefix(parameters, position);
        CompletionResultSet result = resultSet.withPrefixMatcher(prefix);
        for (String name : names) {
            result.addElement(LookupElementBuilderFactory.create(name));
        }
    }

    /**
     * Returns the text the user typed between the start of the completion token and the caret.
     * The token's text also holds the synthetic completion identifier and anything after the
     * caret, so using the whole token as the prefix would make accepting a suggestion replace
     * more than was typed, such as the opening quote.
     *
     * @param parameters the completion parameters, giving the caret offset
     * @param position   the completion token
     * @return the typed prefix, or an empty string when the caret lies outside the token
     */
    private static String typedPrefix(CompletionParameters parameters, PsiElement position) {
        String tokenText = position.getText();
        int prefixLength = parameters.getOffset() - position.getTextRange().getStartOffset();
        if (prefixLength <= 0) {
            return "";
        }
        return tokenText.substring(0, Math.min(prefixLength, tokenText.length()));
    }

    /**
     * Returns the candidate names for a reference kind. Picklist names are qualified with
     * {@code Picklist.} because MDL references picklists in that form, for example
     * {@code picklist('Picklist.color__c')}.
     *
     * @param kind     the reference kind of the slot
     * @param index    the ready metadata index
     * @param service  the metadata service, used to lazily load object fields
     * @param position the completion token
     * @return the candidate names, or an empty list when there are none yet
     */
    private Collection<String> namesFor(RefKind kind, MetadataIndex index, MetadataService service, PsiElement position) {
        switch (kind) {
            case OBJECT:
                return index.objectNames();
            case PICKLIST:
                return qualified("Picklist.", index.picklistNames());
            case COMPONENT_TYPE:
                return index.componentTypeNames();
            case DOC_TYPE:
                return index.docTypeNames();
            case FIELD:
                return fieldNames(index, service, position);
            default:
                return Collections.emptyList();
        }
    }

    /**
     * Prepends a prefix to every name.
     *
     * @param prefix the text to prepend, such as {@code Picklist.}
     * @param names  the names to qualify
     * @return a new list of prefixed names in the original order
     */
    private Collection<String> qualified(String prefix, Collection<String> names) {
        List<String> result = new ArrayList<>(names.size());
        for (String name : names) {
            result.add(prefix + name);
        }
        return result;
    }

    /** Field names of the enclosing {@code Object} declaration; triggers a lazy load if needed. */
    private Collection<String> fieldNames(MetadataIndex index, MetadataService service, PsiElement position) {
        String objectName = MdlPsiContext.recordNameForComponentType(position, "Object");
        if (objectName == null) {
            return Collections.emptyList();
        }
        if (!index.fieldsLoaded(objectName)) {
            service.ensureObjectFieldsLoaded(objectName);
            return Collections.emptyList();
        }
        List<String> names = new ArrayList<>();
        for (FieldMeta field : index.fieldsFor(objectName)) {
            if (field.getName() != null) {
                names.add(field.getName());
            }
        }
        return names;
    }
}
