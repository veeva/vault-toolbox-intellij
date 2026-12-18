package com.veeva.vault.toolbox.intellij.language.annotator;

import com.intellij.lang.ASTNode;
import com.intellij.lang.annotation.AnnotationHolder;
import com.intellij.lang.annotation.ExternalAnnotator;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.tree.IElementType;
import com.veeva.vault.toolbox.intellij.language.MdlPsiContext;
import com.veeva.vault.toolbox.intellij.language.psi.MdlTypes;
import com.veeva.vault.toolbox.intellij.metadata.MetadataIndex;
import com.veeva.vault.toolbox.intellij.metadata.MetadataIndex.Existence;
import com.veeva.vault.toolbox.intellij.metadata.MetadataService;
import com.veeva.vault.toolbox.intellij.metadata.mdl.MdlReferenceKindRegistry;
import com.veeva.vault.toolbox.intellij.metadata.mdl.MdlReferenceKindRegistry.RefKind;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;

/**
 * Validates the names an MDL file references against the connected vault's cached schema and
 * squiggles the ones that do not exist (e.g. a typo'd object name in {@code object('prdct__v')}
 * or an unknown component type). Only name-level references are checked in this milestone.
 *
 * <p>Implemented as an {@link ExternalAnnotator} so the schema lookups run off the EDT: PSI is
 * traversed in {@link #collectInformation(PsiFile)} (read action, EDT), existence is resolved in
 * {@link #doAnnotate(CollectedInfo)} (background thread, no PSI access), and annotations are
 * created in {@link #apply}. Only {@link Existence#MISSING} is ever flagged — {@code UNKNOWN}
 * (not connected, snapshot absent, or a slice not yet loaded) is treated as "do not flag" to
 * avoid false positives.</p>
 */
public class MdlSchemaAnnotator extends ExternalAnnotator<MdlSchemaAnnotator.CollectedInfo, List<MdlSchemaAnnotator.Problem>> {

    /** Maximum number of "Change to 'X'" suggestions offered per problem. */
    private static final int MAX_SUGGESTIONS = 3;

    /** Top-level command element types whose COMPONENT_TYPE names exist in the metadata index. */
    private static final Set<IElementType> TOP_LEVEL_COMMANDS = Set.of(
            MdlTypes.RECORD_CHANGE_COMMAND,
            MdlTypes.COMPONENT_CHANGE_COMMAND,
            MdlTypes.RECORD_DROP_COMMAND,
            MdlTypes.COMPONENT_DROP_COMMAND,
            MdlTypes.RECORD_RENAME_COMMAND,
            MdlTypes.COMPONENT_RENAME_COMMAND);

    /** Nested subcomponent command element types whose COMPONENT_TYPE names are not top-level. */
    private static final Set<IElementType> SUBCOMPONENT_COMMANDS = Set.of(
            MdlTypes.SUBCOMPONENT_CHANGE_COMMAND,
            MdlTypes.SUBCOMPONENT_DROP_COMMAND,
            MdlTypes.SUBCOMPONENT_RENAME_COMMAND);

    /**
     * Gathers every reference in the file that can be checked against the schema.
     *
     * @param file the MDL file being annotated
     * @return the collected references, or {@code null} when there is nothing to check
     */
    @Nullable
    @Override
    public CollectedInfo collectInformation(@NotNull PsiFile file) {
        List<Candidate> candidates = new ArrayList<>();
        collect(file, candidates);
        if (candidates.isEmpty()) {
            return null;
        }
        return new CollectedInfo(file.getProject(), candidates);
    }

    /**
     * Recursively adds checkable references under an element: component type tokens of
     * top-level commands, and string values in mapped reference slots. Subcomponent types (such
     * as {@code Picklistentry} or {@code Field}) are skipped because the component metadata API
     * does not return them, so they must not be flagged.
     *
     * @param element    the element whose descendants are scanned
     * @param candidates the list that receives the references found
     */
    private void collect(PsiElement element, List<Candidate> candidates) {
        for (PsiElement child = element.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child.getNode() == null) {
                continue;
            }
            if (child.getNode().getElementType() == MdlTypes.COMPONENT_TYPE) {
                if (isTopLevelComponentType(child)) {
                    candidates.add(new Candidate(CheckKind.COMPONENT_TYPE, child.getText(), child.getTextRange()));
                }
            } else if (child.getNode().getElementType() == MdlTypes.STRING_VALUE) {
                addStringCandidate(child, candidates);
            }
            collect(child, candidates);
        }
    }

    /**
     * @return whether the {@code COMPONENT_TYPE} token sits in a top-level command (e.g.
     * {@code RECREATE Picklist x}) rather than a nested subcomponent command (e.g.
     * {@code Picklistentry y}). Decided by the nearest enclosing command in the AST.
     */
    private boolean isTopLevelComponentType(PsiElement componentTypeLeaf) {
        ASTNode node = componentTypeLeaf.getNode().getTreeParent();
        while (node != null) {
            IElementType type = node.getElementType();
            if (SUBCOMPONENT_COMMANDS.contains(type)) {
                return false;
            }
            if (TOP_LEVEL_COMMANDS.contains(type)) {
                return true;
            }
            node = node.getTreeParent();
        }
        return false;
    }

    /**
     * Adds a string value as a candidate when its attribute slot maps to an object or picklist
     * reference. MDL references may be qualified (for example {@code Picklist.default_status__v}),
     * so the bare name is validated and only the name portion is underlined, which lets any fix
     * keep the prefix.
     *
     * @param stringValue the {@code STRING_VALUE} element
     * @param candidates  the list that receives the candidate
     */
    private void addStringCandidate(PsiElement stringValue, List<Candidate> candidates) {
        String attributeName = MdlPsiContext.attributeNameOf(stringValue);
        if (attributeName == null) {
            return;
        }
        RefKind kind = MdlReferenceKindRegistry.kindFor(MdlPsiContext.componentTypeOf(stringValue), attributeName);
        CheckKind checkKind = toCheckKind(kind);
        if (checkKind == null) {
            return;
        }
        MdlPsiContext.UnquotedValue value = MdlPsiContext.unquote(stringValue);
        if (value == null || value.getText().isEmpty()) {
            return;
        }
        String raw = value.getText();
        String bareName = MdlPsiContext.bareName(raw);
        TextRange range = value.getRange();
        if (!bareName.equals(raw)) {
            range = new TextRange(range.getEndOffset() - bareName.length(), range.getEndOffset());
        }
        candidates.add(new Candidate(checkKind, bareName, range));
    }

    /**
     * Checks each candidate against the metadata index off the EDT and builds a problem, with
     * close-name suggestions, for each one the index reports as missing.
     *
     * @param info the references collected from the file
     * @return the problems found, or {@code null} when there are none or the index is not ready
     */
    @Nullable
    @Override
    public List<Problem> doAnnotate(CollectedInfo info) {
        MetadataService service = MetadataService.getInstance(info.project);
        if (service == null) {
            return null;
        }
        MetadataIndex index = service.getIndex();
        if (!index.isReady()) {
            return null;
        }

        List<Problem> problems = new ArrayList<>();
        for (Candidate candidate : info.candidates) {
            Existence existence = existenceOf(candidate, index);
            if (existence != Existence.MISSING) {
                continue;
            }
            Collection<String> universe = universeOf(candidate.kind, index);
            problems.add(new Problem(candidate.range, candidate.name, candidate.describe(),
                    suggest(candidate.name, universe)));
        }
        return problems.isEmpty() ? null : problems;
    }

    /**
     * Creates a warning annotation for each problem, with one change fix per suggestion.
     *
     * @param file     the annotated file
     * @param problems the problems found in the background pass
     * @param holder   the holder that receives the annotations
     */
    @Override
    public void apply(@NotNull PsiFile file, List<Problem> problems, @NotNull AnnotationHolder holder) {
        for (Problem problem : problems) {
            var builder = holder.newAnnotation(HighlightSeverity.WARNING, problem.message)
                    .range(problem.range);
            for (String suggestion : problem.suggestions) {
                builder = builder.withFix(new ChangeReferenceFix(problem.range, problem.name, suggestion));
            }
            builder.create();
        }
    }

    /**
     * Looks a candidate up in the index. A component type that differs from a known one only in
     * letter case counts as existing, because component type names are canonical-cased and a
     * casing difference should not be flagged.
     *
     * @param candidate the reference to check
     * @param index     the ready metadata index
     * @return whether the referenced name exists
     */
    private Existence existenceOf(Candidate candidate, MetadataIndex index) {
        switch (candidate.kind) {
            case OBJECT:
                return index.objectExists(candidate.name);
            case PICKLIST:
                return index.picklistExists(candidate.name);
            case COMPONENT_TYPE:
                Existence existence = index.componentTypeExists(candidate.name);
                if (existence == Existence.MISSING && containsIgnoreCase(index.componentTypeNames(), candidate.name)) {
                    return Existence.EXISTS;
                }
                return existence;
            default:
                return Existence.UNKNOWN;
        }
    }

    /**
     * Returns every known name of a kind, used as the pool for suggestions.
     *
     * @param kind  the kind of name
     * @param index the ready metadata index
     * @return the known names of that kind
     */
    private Collection<String> universeOf(CheckKind kind, MetadataIndex index) {
        switch (kind) {
            case OBJECT:
                return index.objectNames();
            case PICKLIST:
                return index.picklistNames();
            case COMPONENT_TYPE:
                return index.componentTypeNames();
            default:
                return List.of();
        }
    }

    /**
     * Tells whether a collection holds a name, ignoring letter case.
     *
     * @param names  the names to search
     * @param target the name to look for
     * @return {@code true} when a name matches ignoring case
     */
    private static boolean containsIgnoreCase(Collection<String> names, String target) {
        for (String name : names) {
            if (name.equalsIgnoreCase(target)) {
                return true;
            }
        }
        return false;
    }

    /** Returns up to {@link #MAX_SUGGESTIONS} close names by edit distance, nearest first. */
    private static List<String> suggest(String name, Collection<String> universe) {
        int threshold = Math.max(2, name.length() / 3);
        List<String> ranked = new ArrayList<>();
        List<int[]> distances = new ArrayList<>();
        for (String candidate : universe) {
            int distance = levenshtein(name, candidate, threshold);
            if (distance >= 0 && distance <= threshold) {
                insertRanked(ranked, distances, candidate, distance);
            }
        }
        return ranked.size() > MAX_SUGGESTIONS ? ranked.subList(0, MAX_SUGGESTIONS) : ranked;
    }

    /**
     * Inserts a name into the ranked list after every name at the same or a smaller distance,
     * keeping both lists ordered by distance.
     *
     * @param ranked    the names ranked nearest first
     * @param distances the distance of each ranked name, at the same positions
     * @param candidate the name to insert
     * @param distance  the edit distance of {@code candidate}
     */
    private static void insertRanked(List<String> ranked, List<int[]> distances, String candidate, int distance) {
        int insertAt = 0;
        while (insertAt < distances.size() && distances.get(insertAt)[0] <= distance) {
            insertAt++;
        }
        ranked.add(insertAt, candidate);
        distances.add(insertAt, new int[]{distance});
    }

    /** Bounded Levenshtein distance; returns -1 when it provably exceeds {@code max}. */
    private static int levenshtein(String source, String target, int max) {
        int sourceLength = source.length();
        int targetLength = target.length();
        if (Math.abs(sourceLength - targetLength) > max) {
            return -1;
        }
        int[] previousRow = new int[targetLength + 1];
        int[] currentRow = new int[targetLength + 1];
        for (int j = 0; j <= targetLength; j++) {
            previousRow[j] = j;
        }
        for (int i = 1; i <= sourceLength; i++) {
            currentRow[0] = i;
            int rowMin = currentRow[0];
            for (int j = 1; j <= targetLength; j++) {
                int cost = source.charAt(i - 1) == target.charAt(j - 1) ? 0 : 1;
                currentRow[j] = Math.min(Math.min(currentRow[j - 1] + 1, previousRow[j] + 1), previousRow[j - 1] + cost);
                rowMin = Math.min(rowMin, currentRow[j]);
            }
            if (rowMin > max) {
                return -1;
            }
            int[] swap = previousRow;
            previousRow = currentRow;
            currentRow = swap;
        }
        return previousRow[targetLength];
    }

    /**
     * Maps a reference kind to the check it gets; only object and picklist references are
     * validated.
     *
     * @param kind the reference kind of a string slot
     * @return the matching check kind, or {@code null} when the kind is not validated
     */
    @Nullable
    private static CheckKind toCheckKind(RefKind kind) {
        switch (kind) {
            case OBJECT:
                return CheckKind.OBJECT;
            case PICKLIST:
                return CheckKind.PICKLIST;
            default:
                return null;
        }
    }

    /** What a candidate should be validated against. */
    private enum CheckKind {
        OBJECT("object"),
        PICKLIST("picklist"),
        COMPONENT_TYPE("component type");

        private final String label;

        /**
         * Creates a check kind.
         *
         * @param label the kind name used in the warning message
         */
        CheckKind(String label) {
            this.label = label;
        }
    }

    /** A reference found in the file to be validated. */
    private static final class Candidate {
        private final CheckKind kind;
        private final String name;
        private final TextRange range;

        /**
         * Creates a candidate reference.
         *
         * @param kind  what the name should be validated against
         * @param name  the bare name to validate
         * @param range the document range of the name
         */
        Candidate(CheckKind kind, String name, TextRange range) {
            this.kind = kind;
            this.name = name;
            this.range = range;
        }

        /** @return the warning message naming the kind and the unknown name */
        String describe() {
            return "Unknown " + kind.label + " '" + name + "' — not found in the connected vault";
        }
    }

    /** Information gathered on the EDT and handed to the background {@link #doAnnotate}. */
    static final class CollectedInfo {
        private final Project project;
        private final List<Candidate> candidates;

        /**
         * Creates the collected information.
         *
         * @param project    the project that owns the file, used to find the metadata service
         * @param candidates the references to check
         */
        CollectedInfo(Project project, List<Candidate> candidates) {
            this.project = project;
            this.candidates = candidates;
        }
    }

    /** A resolved problem to be turned into an annotation on the EDT. */
    static final class Problem {
        private final TextRange range;
        private final String name;
        private final String message;
        private final List<String> suggestions;

        /**
         * Creates a problem for a flagged reference.
         *
         * @param range       the document range of the flagged name
         * @param name        the flagged name, exactly as it appears in {@code range}
         * @param message     the warning shown to the user
         * @param suggestions close names offered as replacements
         */
        Problem(TextRange range, String name, String message, List<String> suggestions) {
            this.range = range;
            this.name = name;
            this.message = message;
            this.suggestions = suggestions;
        }
    }
}
