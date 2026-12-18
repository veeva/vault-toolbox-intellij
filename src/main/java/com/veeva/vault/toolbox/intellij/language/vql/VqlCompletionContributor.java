package com.veeva.vault.toolbox.intellij.language.vql;

import com.intellij.codeInsight.completion.CompletionContributor;
import com.intellij.codeInsight.completion.CompletionParameters;
import com.intellij.codeInsight.completion.CompletionProvider;
import com.intellij.codeInsight.completion.CompletionResultSet;
import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.lookup.LookupElementBuilder;
import com.intellij.openapi.project.Project;
import com.intellij.patterns.PlatformPatterns;
import com.intellij.util.ProcessingContext;
import com.veeva.vault.toolbox.intellij.metadata.MetadataIndex;
import com.veeva.vault.toolbox.intellij.metadata.MetadataService;
import com.veeva.vault.toolbox.intellij.metadata.RelationshipDirection;
import com.veeva.vault.toolbox.intellij.metadata.model.FieldMeta;
import com.veeva.vault.toolbox.intellij.metadata.model.RelationshipMeta;
import icons.ToolboxIcons;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

/**
 * Provides VQL completions in the console editor. Object and field names come from the
 * shared {@link MetadataService} cache (EDT-safe, no network on the completion path);
 * fields and relationships are fetched in the background on first use, so a name that is
 * not loaded yet is simply not offered.
 *
 * <ul>
 *   <li>After a top-level {@code FROM}: object names.</li>
 *   <li>After {@code FROM} inside a subquery: the inbound relationships of the object the
 *       subquery belongs to, such as {@code approved_countries__cr}.</li>
 *   <li>After a relationship and a dot, such as {@code country__cr.}: the fields of the
 *       object the relationship points to.</li>
 *   <li>Elsewhere: the fields of the object in scope (inside a subquery, the related
 *       object), the VQL keywords, and at the top level the object names.</li>
 * </ul>
 */
public class VqlCompletionContributor extends CompletionContributor {

    /**
     * Registers the VQL completion provider for every position in a VQL file.
     */
    public VqlCompletionContributor() {
        extend(CompletionType.BASIC, PlatformPatterns.psiElement(), new CompletionProvider<>() {
            /** Adds the VQL completions for the caret position. */
            @Override
            protected void addCompletions(@NotNull CompletionParameters parameters,
                                          @NotNull ProcessingContext context,
                                          @NotNull CompletionResultSet result) {
                addVqlCompletions(parameters, result);
            }
        });
    }

    /**
     * Adds the completions that fit the caret position, as described on the class.
     *
     * @param parameters the completion request
     * @param result     the result set to add completions to
     */
    private static void addVqlCompletions(CompletionParameters parameters, CompletionResultSet result) {
        Project project = parameters.getPosition().getProject();
        String text = parameters.getEditor().getDocument().getImmutableCharSequence().toString();
        int offset = Math.min(parameters.getOffset(), text.length());
        String before = text.substring(0, offset);

        String prefix = wordPrefix(before);
        int prefixStart = offset - prefix.length();
        CompletionResultSet prefixed = result.withPrefixMatcher(prefix);

        MetadataService service = MetadataService.getInstance(project);
        String queriedObject = VqlText.objectInFrom(text);
        List<String> subqueries = VqlText.enclosingSubqueries(text, prefixStart);

        if (prefixStart > 0 && text.charAt(prefixStart - 1) == '.') {
            String lookupTarget = followRelationships(service,
                    objectInScope(service, queriedObject, subqueries), relationshipPath(before, prefixStart - 1));
            if (lookupTarget != null) {
                addFields(prefixed, service, lookupTarget);
            }
            return;
        }

        if ("from".equalsIgnoreCase(previousWord(before, prefix.length()))) {
            if (subqueries.isEmpty()) {
                addObjects(prefixed, service.getIndex());
            } else {
                String parent = objectInScope(service, queriedObject, subqueries.subList(0, subqueries.size() - 1));
                addInboundRelationships(prefixed, service, parent);
            }
            return;
        }

        String scope = objectInScope(service, queriedObject, subqueries);
        if (scope != null) {
            addFields(prefixed, service, scope);
        }
        addKeywords(prefixed);
        if (subqueries.isEmpty()) {
            addObjects(prefixed, service.getIndex());
        }
    }

    /**
     * Finds the object whose fields are in scope: the queried object at the top level, or
     * inside subqueries the object reached by following each subquery's relationship.
     *
     * @param service       the metadata service
     * @param queriedObject the object in the top-level {@code FROM}, possibly {@code null}
     * @param subqueries    the bodies of the enclosing subqueries, outermost first
     * @return the object in scope, or {@code null} when a name is unknown or not loaded yet
     */
    private static String objectInScope(MetadataService service, String queriedObject, List<String> subqueries) {
        List<String> relationships = new ArrayList<>(subqueries.size());
        for (String subquery : subqueries) {
            relationships.add(VqlText.objectInFrom(subquery));
        }
        return followRelationships(service, queriedObject, relationships);
    }

    /**
     * Follows a chain of relationship names from an object to the object at the end.
     *
     * @param service       the metadata service
     * @param object        the object to start from, possibly {@code null}
     * @param relationships the relationship names to follow in order, possibly {@code null}
     * @return the object reached, or {@code null} when any step is unknown or not loaded yet
     */
    private static String followRelationships(MetadataService service, String object, List<String> relationships) {
        if (relationships == null) {
            return null;
        }
        String current = object;
        for (String relationship : relationships) {
            if (current == null || relationship == null) {
                return null;
            }
            current = referencedObject(service, current, relationship);
        }
        return current;
    }

    /**
     * Finds the object a relationship of an object points to, starting a background load of
     * the object's relationships when they are not cached yet.
     *
     * @param service          the metadata service
     * @param object           the object that owns the relationship
     * @param relationshipName the relationship name, matched ignoring case
     * @return the referenced object, or {@code null} when the relationship is unknown or not loaded yet
     */
    private static String referencedObject(MetadataService service, String object, String relationshipName) {
        service.ensureObjectFieldsLoaded(object);
        for (RelationshipMeta relationship : service.getIndex().relationshipsFor(object)) {
            if (relationshipName.equalsIgnoreCase(relationship.getName())) {
                return relationship.getReferencedObject();
            }
        }
        return null;
    }

    /**
     * Reads the relationship names before a dot, such as {@code country__cr} in
     * {@code country__cr.} or both names in {@code product__cr.country__cr.}.
     *
     * @param before   the text before the caret
     * @param dotIndex the index of the dot just before the caret word
     * @return the relationship names in order, or {@code null} when the dot does not follow a name
     */
    static List<String> relationshipPath(String before, int dotIndex) {
        List<String> path = new ArrayList<>();
        int end = dotIndex;
        while (true) {
            int start = end;
            while (start > 0 && VqlText.isWordChar(before.charAt(start - 1))) {
                start--;
            }
            if (start == end) {
                return null;
            }
            path.add(0, before.substring(start, end));
            if (start == 0 || before.charAt(start - 1) != '.') {
                return path;
            }
            end = start - 1;
        }
    }

    /**
     * Adds the fields of an object, labelled with their types, starting a background load
     * when they are not cached yet.
     *
     * @param result  the result set to add to
     * @param service the metadata service
     * @param object  the object whose fields to add
     */
    private static void addFields(CompletionResultSet result, MetadataService service, String object) {
        service.ensureObjectFieldsLoaded(object);
        for (FieldMeta field : service.getIndex().fieldsFor(object)) {
            String type = field.getType() != null ? field.getType() : "";
            result.addElement(LookupElementBuilder.create(field.getName())
                    .withIcon(ToolboxIcons.Code)
                    .withTypeText(type));
        }
    }

    /**
     * Adds the inbound relationships of an object, the names a subquery can read from,
     * labelled with the object each one points to.
     *
     * @param result  the result set to add to
     * @param service the metadata service
     * @param object  the object the subquery belongs to, possibly {@code null}
     */
    private static void addInboundRelationships(CompletionResultSet result, MetadataService service, String object) {
        if (object == null) {
            return;
        }
        service.ensureObjectFieldsLoaded(object);
        for (RelationshipMeta relationship : service.getIndex().relationshipsFor(object)) {
            if (relationship.getName() != null && RelationshipDirection.isInbound(relationship)) {
                String target = relationship.getReferencedObject() != null ? relationship.getReferencedObject() : "";
                result.addElement(LookupElementBuilder.create(relationship.getName())
                        .withIcon(ToolboxIcons.Link)
                        .withTypeText(target));
            }
        }
    }

    /**
     * Adds the names of all cached objects.
     *
     * @param result the result set to add to
     * @param index  the metadata index
     */
    private static void addObjects(CompletionResultSet result, MetadataIndex index) {
        for (String object : index.objectNames()) {
            result.addElement(LookupElementBuilder.create(object).withIcon(ToolboxIcons.Component));
        }
    }

    /**
     * Adds the VQL keywords in upper case.
     *
     * @param result the result set to add to
     */
    private static void addKeywords(CompletionResultSet result) {
        for (String keyword : VqlLexer.KEYWORDS) {
            result.addElement(LookupElementBuilder.create(keyword.toUpperCase()).bold());
        }
    }

    /**
     * Reads the identifier characters immediately before the caret.
     *
     * @param before the text before the caret
     * @return the partial word being typed, possibly empty
     */
    private static String wordPrefix(String before) {
        int i = before.length();
        while (i > 0 && VqlText.isWordChar(before.charAt(i - 1))) {
            i--;
        }
        return before.substring(i);
    }

    /**
     * Reads the whole word that appears just before the prefix currently being typed.
     *
     * @param before       the text before the caret
     * @param prefixLength the length of the partial word being typed
     * @return the previous word, possibly empty
     */
    private static String previousWord(String before, int prefixLength) {
        int end = before.length() - prefixLength;
        while (end > 0 && Character.isWhitespace(before.charAt(end - 1))) {
            end--;
        }
        int start = end;
        while (start > 0 && VqlText.isWordChar(before.charAt(start - 1))) {
            start--;
        }
        return before.substring(start, end);
    }
}
