package com.veeva.vault.toolbox.intellij.language.documentation;

import com.intellij.lang.documentation.AbstractDocumentationProvider;
import com.intellij.openapi.editor.Editor;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.xml.util.XmlStringUtil;
import com.veeva.vault.toolbox.intellij.language.MdlReferenceResolver;
import com.veeva.vault.toolbox.intellij.metadata.MetadataIndex;
import com.veeva.vault.toolbox.intellij.metadata.MetadataService;
import com.veeva.vault.toolbox.intellij.metadata.mdl.MdlReferenceKindRegistry.RefKind;
import com.veeva.vault.toolbox.intellij.metadata.model.AttributeMeta;
import com.veeva.vault.toolbox.intellij.metadata.model.ComponentTypeMeta;
import com.veeva.vault.toolbox.intellij.metadata.model.FieldMeta;
import com.veeva.vault.toolbox.intellij.metadata.model.ObjectMeta;
import com.veeva.vault.toolbox.intellij.metadata.model.PicklistMeta;
import com.veeva.vault.toolbox.intellij.metadata.model.PicklistValueMeta;
import org.jetbrains.annotations.Nullable;

/**
 * Shows Quick Documentation (Ctrl/Cmd-Q and hover) for MDL references using the cached vault
 * schema: objects list their fields, picklists list their values, component types list their
 * attributes, and an object/picklist declaration name shows its own detail. The first lookup of
 * a deep slice triggers a background fetch, so a second invocation is fully populated.
 */
public class MdlDocumentationProvider extends AbstractDocumentationProvider {

    private static final int MAX_ROWS = 100;

    /**
     * Returns the token under the caret as the element to document. MDL references are plain
     * tokens with no {@code PsiReference}, so the context element itself is documented.
     *
     * @param editor         the editor showing the file
     * @param file           the file being documented
     * @param contextElement the leaf element under the caret, or {@code null}
     * @param targetOffset   the caret offset in the file
     * @return the context element, or {@code null} when there is none
     */
    @Nullable
    @Override
    public PsiElement getCustomDocumentationElement(Editor editor, PsiFile file,
                                                    @Nullable PsiElement contextElement, int targetOffset) {
        return contextElement;
    }

    /**
     * Returns the one-line hover summary for an MDL reference, made of its kind and name.
     *
     * @param element         the element being documented
     * @param originalElement the element under the mouse, preferred when not {@code null}
     * @return the kind and name of the reference, or {@code null} when the token is not a reference
     */
    @Nullable
    @Override
    public String getQuickNavigateInfo(PsiElement element, PsiElement originalElement) {
        MdlReferenceResolver.Ref reference = MdlReferenceResolver.resolve(originalElement != null ? originalElement : element);
        if (reference == null || reference.kind == RefKind.NONE) {
            return null;
        }
        return reference.kind + " " + reference.name;
    }

    /**
     * Builds the Quick Documentation HTML for an MDL reference from the cached vault schema.
     * Returns {@code null} when the token is not a reference, the project has no metadata
     * service, or the metadata index is not built yet.
     *
     * @param element         the element being documented
     * @param originalElement the element under the caret, preferred when not {@code null}
     * @return the documentation HTML, or {@code null} when nothing can be shown
     */
    @Nullable
    @Override
    public String generateDoc(PsiElement element, @Nullable PsiElement originalElement) {
        PsiElement leaf = originalElement != null ? originalElement : element;
        MdlReferenceResolver.Ref reference = MdlReferenceResolver.resolve(leaf);
        if (reference == null) {
            return null;
        }
        MetadataService service = MetadataService.getInstance(leaf.getProject());
        if (service == null) {
            return null;
        }
        MetadataIndex index = service.getIndex();
        if (!index.isReady()) {
            return null;
        }
        switch (reference.kind) {
            case OBJECT:
                return objectDocumentation(service, index, reference.name);
            case PICKLIST:
                return picklistDocumentation(service, index, reference.name);
            case COMPONENT_TYPE:
                return componentTypeDocumentation(service, index, reference.name);
            case FIELD:
                return fieldDocumentation(service, index, reference.objectContext, reference.name);
            default:
                return null;
        }
    }

    /**
     * Builds the documentation HTML for an object: its heading, field count, and up to
     * {@link #MAX_ROWS} fields with their types and referenced object or picklist. When the
     * object's fields are not cached yet, starts loading them and shows a loading note.
     *
     * @param service the metadata service used to load missing fields
     * @param index   the cached metadata index
     * @param name    the object name
     * @return the documentation HTML, or {@code null} when the object is not in the index
     */
    private String objectDocumentation(MetadataService service, MetadataIndex index, String name) {
        ObjectMeta object = index.object(name);
        if (object == null) {
            return null;
        }
        StringBuilder html = new StringBuilder();
        html.append(heading("Object", name, object.getLabel()));
        if (index.fieldsLoaded(name)) {
            html.append(row("Fields", String.valueOf(object.getFieldsByName().size())));
            html.append("<hr/>");
            int count = 0;
            for (FieldMeta field : index.fieldsFor(name)) {
                if (count++ >= MAX_ROWS) {
                    html.append("<i>More not shown</i><br/>");
                    break;
                }
                String detail = field.getType() != null ? field.getType() : "";
                if (field.getReferencedObject() != null) {
                    detail += " → " + field.getReferencedObject();
                } else if (field.getPicklist() != null) {
                    detail += " → " + field.getPicklist();
                }
                html.append(escape(field.getName())).append("&nbsp;&nbsp;<i>").append(escape(detail)).append("</i><br/>");
            }
        } else {
            service.ensureObjectFieldsLoaded(name);
            html.append("<hr/><i>Loading fields</i>");
        }
        return html.toString();
    }

    /**
     * Builds the documentation HTML for a picklist: its heading, value count, and up to
     * {@link #MAX_ROWS} values with their labels. When the values are not cached yet, starts
     * loading them and shows a loading note.
     *
     * @param service the metadata service used to load missing values
     * @param index   the cached metadata index
     * @param name    the picklist name
     * @return the documentation HTML, or {@code null} when the picklist is not in the index
     */
    private String picklistDocumentation(MetadataService service, MetadataIndex index, String name) {
        PicklistMeta picklist = index.picklist(name);
        if (picklist == null) {
            return null;
        }
        StringBuilder html = new StringBuilder();
        html.append(heading("Picklist", name, picklist.getLabel()));
        if (index.valuesLoaded(name)) {
            html.append(row("Values", String.valueOf(picklist.getValuesByName().size())));
            html.append("<hr/>");
            int count = 0;
            for (PicklistValueMeta value : index.valuesFor(name)) {
                if (count++ >= MAX_ROWS) {
                    html.append("<i>More not shown</i><br/>");
                    break;
                }
                String label = value.getLabel() != null ? "&nbsp;&nbsp;<i>" + escape(value.getLabel()) + "</i>" : "";
                html.append(escape(value.getName())).append(label).append("<br/>");
            }
        } else {
            service.ensurePicklistValuesLoaded(name);
            html.append("<hr/><i>Loading values</i>");
        }
        return html.toString();
    }

    /**
     * Builds the documentation HTML for a component type: its heading, attribute count, and up
     * to {@link #MAX_ROWS} attributes with their types. When the attributes are not cached yet,
     * starts loading them and shows a loading note.
     *
     * @param service the metadata service used to load missing attributes
     * @param index   the cached metadata index
     * @param name    the component type name
     * @return the documentation HTML, or {@code null} when the component type is not in the index
     */
    private String componentTypeDocumentation(MetadataService service, MetadataIndex index, String name) {
        ComponentTypeMeta type = index.componentType(name);
        if (type == null) {
            return null;
        }
        StringBuilder html = new StringBuilder();
        html.append(heading("Component Type", name, type.getLabel()));
        if (index.attributesLoaded(name)) {
            html.append(row("Attributes", String.valueOf(type.getAttributesByName().size())));
            html.append("<hr/>");
            int count = 0;
            for (AttributeMeta attribute : index.attributesFor(name)) {
                if (count++ >= MAX_ROWS) {
                    html.append("<i>More not shown</i><br/>");
                    break;
                }
                String detail = attribute.getType() != null ? attribute.getType() : "";
                html.append(escape(attribute.getName())).append("&nbsp;&nbsp;<i>").append(escape(detail)).append("</i><br/>");
            }
        } else {
            service.ensureComponentTypeAttributesLoaded(name);
            html.append("<hr/><i>Loading attributes</i>");
        }
        return html.toString();
    }

    /**
     * Builds the documentation HTML for a field of an object: its owning object, type,
     * referenced object, picklist, and whether it is required. When the object's fields are not
     * cached yet, starts loading them and shows a loading note.
     *
     * @param service       the metadata service used to load missing fields
     * @param index         the cached metadata index
     * @param objectContext the name of the object that owns the field, or {@code null} when unknown
     * @param fieldName     the field name
     * @return the documentation HTML, or {@code null} when the object is unknown or has no such field
     */
    private String fieldDocumentation(MetadataService service, MetadataIndex index, String objectContext, String fieldName) {
        if (objectContext == null) {
            return null;
        }
        if (!index.fieldsLoaded(objectContext)) {
            service.ensureObjectFieldsLoaded(objectContext);
            return heading("Field", fieldName, null) + "<hr/><i>Loading " + escape(objectContext) + " fields</i>";
        }
        ObjectMeta object = index.object(objectContext);
        FieldMeta field = object != null ? object.getFieldsByName().get(fieldName) : null;
        if (field == null) {
            return null;
        }
        StringBuilder html = new StringBuilder();
        html.append(heading("Field", fieldName, field.getLabel()));
        html.append(row("On object", objectContext));
        if (field.getType() != null) {
            html.append(row("Type", field.getType()));
        }
        if (field.getReferencedObject() != null) {
            html.append(row("References", field.getReferencedObject()));
        }
        if (field.getPicklist() != null) {
            html.append(row("Picklist", field.getPicklist()));
        }
        html.append(row("Required", field.isRequired() ? "Yes" : "No"));
        return html.toString();
    }

    /**
     * Builds the documentation heading: the bold name, then the kind and optional label.
     *
     * @param kind  the kind of definition, such as {@code Object} or {@code Picklist}
     * @param name  the definition name
     * @param label the display label, or {@code null} when there is none
     * @return the heading HTML
     */
    private String heading(String kind, String name, @Nullable String label) {
        String labelPart = label != null && !label.isEmpty() ? " — " + escape(label) : "";
        return "<b>" + escape(name) + "</b><br/>" + kind + labelPart + "<br/>";
    }

    /**
     * Builds one {@code key: value} line of the documentation, escaping the value.
     *
     * @param key   the line caption
     * @param value the line value
     * @return the line HTML
     */
    private String row(String key, String value) {
        return key + ": " + escape(value) + "<br/>";
    }

    /**
     * Escapes text for safe use in the documentation HTML.
     *
     * @param text the text to escape, or {@code null}
     * @return the escaped text, or an empty string when {@code text} is {@code null}
     */
    private String escape(String text) {
        return text == null ? "" : XmlStringUtil.escapeString(text);
    }
}
