package com.veeva.vault.toolbox.intellij.inspections;

import com.intellij.codeInspection.AbstractBaseJavaLocalInspectionTool;
import com.intellij.codeInspection.LocalQuickFix;
import com.intellij.codeInspection.ProblemDescriptor;
import com.intellij.codeInspection.ProblemsHolder;
import com.intellij.openapi.project.Project;
import com.intellij.psi.*;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.psi.util.PsiUtil;
import org.jetbrains.annotations.NotNull;

/**
 * Inspection that flags static mutable fields and {@code volatile} fields
 * in Vault Java SDK projects.
 * <p>
 * Static mutable fields can retain state across invocations in unpredictable ways
 * inside the Vault sandbox. {@code volatile} fields imply multi-threaded access,
 * which is not permitted.
 */
public class VaultSdkStaticStateInspection extends AbstractBaseJavaLocalInspectionTool {

    /**
     * Builds a visitor that reports static non-final fields and {@code volatile} fields, but only in projects with the Vault Java SDK on the
     * classpath.
     *
     * @param holder     the collector that receives the reported problems
     * @param isOnTheFly whether the inspection runs in the editor rather than in batch mode
     * @return the Java element visitor
     */
    @Override
    public @NotNull PsiElementVisitor buildVisitor(@NotNull ProblemsHolder holder, boolean isOnTheFly) {
        return new JavaElementVisitor() {
            /** Reports the field name of a static non-final field, offering the add-final fix when safe, and the {@code volatile} keyword of a volatile field. */
            @Override
            public void visitField(@NotNull PsiField field) {
                if (!VaultSdkUtils.isVaultSdkProject(field)) return;
                PsiModifierList modifiers = field.getModifierList();
                if (modifiers == null) return;
                if (modifiers.hasModifierProperty(PsiModifier.STATIC)
                        && !modifiers.hasModifierProperty(PsiModifier.FINAL)) {
                    holder.registerProblem(
                            field.getNameIdentifier(),
                            "Vault Java SDK: Static mutable fields are not permitted; use static final constants instead",
                            canBecomeFinal(field) ? new LocalQuickFix[]{new AddFinalModifierFix()} : LocalQuickFix.EMPTY_ARRAY
                    );
                }
                if (modifiers.hasModifierProperty(PsiModifier.VOLATILE)) {
                    for (PsiElement child : modifiers.getChildren()) {
                        if (child instanceof PsiKeyword && PsiKeyword.VOLATILE.equals(child.getText())) {
                            holder.registerProblem(child,
                                    "Vault Java SDK: volatile fields are not permitted (implies multi-threading)");
                            return;
                        }
                    }
                }
            }
        };
    }

    /**
     * Tells whether adding {@code final} to a static field would still compile: the field must
     * have an initializer, must not be {@code volatile}, and must not be written anywhere in its
     * file. Writes from other files are not checked, to keep the inspection cheap.
     *
     * @param field the flagged static field
     * @return {@code true} when the "Add 'final' modifier" fix is safe to offer
     */
    private static boolean canBecomeFinal(PsiField field) {
        if (!field.hasInitializer() || field.hasModifierProperty(PsiModifier.VOLATILE)) {
            return false;
        }
        return !isWrittenInFile(field);
    }

    /**
     * Tells whether the field's file assigns, increments, or decrements the field anywhere.
     *
     * @param field the field to look for
     * @return {@code true} when a reference to the field in its file is written to
     */
    private static boolean isWrittenInFile(PsiField field) {
        String fieldName = field.getName();
        for (PsiReferenceExpression reference
                : PsiTreeUtil.findChildrenOfType(field.getContainingFile(), PsiReferenceExpression.class)) {
            if (fieldName.equals(reference.getReferenceName())
                    && PsiUtil.isAccessedForWriting(reference)
                    && reference.isReferenceTo(field)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Quick-fix that adds the {@code final} modifier to a static field,
     * converting it from a mutable variable to a constant.
     */
    private static class AddFinalModifierFix implements LocalQuickFix {

        /** Returns the quick-fix label shown in the intention popup. */
        @Override
        public @NotNull String getName() {
            return "Add 'final' modifier";
        }

        /** Returns the family name that groups all Vault Java SDK fixes. */
        @Override
        public @NotNull String getFamilyName() {
            return "Vault Java SDK";
        }

        /**
         * Adds {@code final} to the modifier list of the field identified by the descriptor.
         *
         * @param project    the current project
         * @param descriptor the problem descriptor identifying the flagged field name identifier
         */
        @Override
        public void applyFix(@NotNull Project project, @NotNull ProblemDescriptor descriptor) {
            PsiElement element = descriptor.getPsiElement();
            if (!(element.getParent() instanceof PsiField field)) return;
            PsiModifierList modifiers = field.getModifierList();
            if (modifiers != null) {
                modifiers.setModifierProperty(PsiModifier.FINAL, true);
            }
        }
    }
}
