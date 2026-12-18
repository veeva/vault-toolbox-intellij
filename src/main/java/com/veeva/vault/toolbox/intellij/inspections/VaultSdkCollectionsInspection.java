package com.veeva.vault.toolbox.intellij.inspections;

import com.intellij.codeInspection.AbstractBaseJavaLocalInspectionTool;
import com.intellij.codeInspection.LocalQuickFix;
import com.intellij.codeInspection.ProblemDescriptor;
import com.intellij.codeInspection.ProblemsHolder;
import com.intellij.openapi.project.Project;
import com.intellij.psi.*;
import com.intellij.psi.codeStyle.JavaCodeStyleManager;
import org.jetbrains.annotations.NotNull;

import java.util.Map;
import java.util.Set;

/**
 * Inspection that flags use of standard Java collection classes and
 * {@code java.util.stream.Collectors} in Vault Java SDK projects.
 * <p>
 * The Vault sandbox requires {@code VaultCollections} for collection instantiation
 * and {@code VaultCollectors} for stream terminal operations. Provides quick-fixes
 * for {@code Collectors.toList()} and {@code Collectors.toSet()}.
 */
public class VaultSdkCollectionsInspection extends AbstractBaseJavaLocalInspectionTool {

    private static final Set<String> FORBIDDEN_COLLECTION_CLASSES = Set.of(
            "java.util.ArrayList",
            "java.util.LinkedList",
            "java.util.HashMap",
            "java.util.LinkedHashMap",
            "java.util.TreeMap",
            "java.util.HashSet",
            "java.util.LinkedHashSet",
            "java.util.TreeSet",
            "java.util.ArrayDeque",
            "java.util.Vector",
            "java.util.Stack"
    );

    private static final Map<String, String> COLLECTION_REPLACEMENTS = Map.of(
            "java.util.ArrayList", "VaultCollections.newList()",
            "java.util.LinkedList", "VaultCollections.newList()",
            "java.util.HashMap", "VaultCollections.newMap()",
            "java.util.LinkedHashMap", "VaultCollections.newMap()",
            "java.util.HashSet", "VaultCollections.newSet()",
            "java.util.LinkedHashSet", "VaultCollections.newSet()"
    );

    /** Fully qualified name of the Vault Java SDK collector factory that replaces {@code Collectors}. */
    private static final String VAULT_COLLECTORS_CLASS = "com.veeva.vault.sdk.api.core.VaultCollectors";

    private static final Map<String, String> COLLECTORS_REPLACEMENTS = Map.of(
            "toList", "VaultCollectors.toList()",
            "toSet", "VaultCollectors.toSet()"
    );

    /**
     * Builds a visitor that reports {@code Collectors} imports and calls and instantiations of standard collection classes, but only in projects with the Vault Java SDK on the
     * classpath.
     *
     * @param holder     the collector that receives the reported problems
     * @param isOnTheFly whether the inspection runs in the editor rather than in batch mode
     * @return the Java element visitor
     */
    @Override
    public @NotNull PsiElementVisitor buildVisitor(@NotNull ProblemsHolder holder, boolean isOnTheFly) {
        return new JavaElementVisitor() {

            /** Reports imports of {@code java.util.stream.Collectors}. */
            @Override
            public void visitImportStatement(@NotNull PsiImportStatement statement) {
                if (!VaultSdkUtils.isVaultSdkProject(statement)) return;
                if ("java.util.stream.Collectors".equals(statement.getQualifiedName())) {
                    holder.registerProblem(statement,
                            "Vault Java SDK: java.util.stream.Collectors is not permitted; use VaultCollectors instead");
                }
            }

            /** Reports calls on {@code Collectors}, offering the {@code VaultCollectors} fix for {@code toList} and {@code toSet}. */
            @Override
            public void visitMethodCallExpression(@NotNull PsiMethodCallExpression expression) {
                if (!VaultSdkUtils.isVaultSdkProject(expression)) return;
                String methodName = expression.getMethodExpression().getReferenceName();
                if (methodName == null) return;
                PsiMethod method = expression.resolveMethod();
                if (method == null) return;
                PsiClass containingClass = method.getContainingClass();
                if (containingClass == null
                        || !"java.util.stream.Collectors".equals(containingClass.getQualifiedName())) return;

                String replacement = COLLECTORS_REPLACEMENTS.get(methodName);
                if (replacement != null) {
                    holder.registerProblem(expression,
                            "Vault Java SDK: Collectors." + methodName + "() is not permitted; use " + replacement,
                            new ReplaceCollectorQualifierFix(replacement));
                } else {
                    holder.registerProblem(expression,
                            "Vault Java SDK: Collectors." + methodName + "() is not permitted; use VaultCollectors instead");
                }
            }

            /** Reports {@code new} expressions that instantiate a standard collection class, naming the {@code VaultCollections} replacement. */
            @Override
            public void visitNewExpression(@NotNull PsiNewExpression expression) {
                if (!VaultSdkUtils.isVaultSdkProject(expression)) return;
                PsiJavaCodeReferenceElement classReference = expression.getClassOrAnonymousClassReference();
                if (classReference == null) return;
                PsiElement resolved = classReference.resolve();
                if (!(resolved instanceof PsiClass psiClass)) return;
                String qualifiedName = psiClass.getQualifiedName();
                if (qualifiedName == null || !FORBIDDEN_COLLECTION_CLASSES.contains(qualifiedName)) return;

                String replacement = COLLECTION_REPLACEMENTS.get(qualifiedName);
                String message = replacement != null
                        ? "Vault Java SDK: new " + psiClass.getName() + "() is not permitted; use " + replacement
                        : "Vault Java SDK: new " + psiClass.getName() + "() is not permitted; use VaultCollections instead";
                holder.registerProblem(expression, message);
            }
        };
    }

    /**
     * Quick-fix that rewrites a {@code Collectors} call as the matching {@code VaultCollectors}
     * call, e.g. {@code Collectors.toList()} or a statically imported {@code toList()} becomes
     * {@code VaultCollectors.toList()}, importing {@code VaultCollectors} when needed.
     */
    private static class ReplaceCollectorQualifierFix implements LocalQuickFix {

        private final String replacement;

        /**
         * @param replacement the {@code VaultCollectors} expression used in the quick-fix label
         */
        ReplaceCollectorQualifierFix(String replacement) {
            this.replacement = replacement;
        }

        /** Returns the quick-fix label naming the {@code VaultCollectors} replacement. */
        @Override
        public @NotNull String getName() {
            return "Replace with " + replacement;
        }

        /** Returns the family name that groups all Vault Java SDK fixes. */
        @Override
        public @NotNull String getFamilyName() {
            return "Vault Java SDK";
        }

        /**
         * Replaces the flagged call, qualified or statically imported, with a call on the fully
         * qualified {@code VaultCollectors} class that keeps any explicit type arguments and the
         * argument list, then shortens the class reference so an import is added.
         *
         * @param project    the current project
         * @param descriptor the problem descriptor identifying the flagged call expression
         */
        @Override
        public void applyFix(@NotNull Project project, @NotNull ProblemDescriptor descriptor) {
            PsiElement element = descriptor.getPsiElement();
            if (!(element instanceof PsiMethodCallExpression callExpression)) return;
            PsiReferenceExpression methodExpression = callExpression.getMethodExpression();
            String methodName = methodExpression.getReferenceName();
            if (methodName == null) return;
            PsiReferenceParameterList typeArguments = methodExpression.getParameterList();
            String typeArgumentText = typeArguments != null ? typeArguments.getText() : "";
            String replacementText = VAULT_COLLECTORS_CLASS + "." + typeArgumentText + methodName
                    + callExpression.getArgumentList().getText();
            PsiExpression replacementCall = JavaPsiFacade.getElementFactory(project)
                    .createExpressionFromText(replacementText, callExpression);
            PsiElement replaced = callExpression.replace(replacementCall);
            JavaCodeStyleManager.getInstance(project).shortenClassReferences(replaced);
        }
    }
}
