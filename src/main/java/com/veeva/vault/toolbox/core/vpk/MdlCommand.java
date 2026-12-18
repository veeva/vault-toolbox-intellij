package com.veeva.vault.toolbox.core.vpk;

/**
 * One MDL command split out of a {@code .mdl} file by {@link MdlCommandSplitter}.
 *
 * <p>{@code verb}, {@code type}, and {@code name} are {@code null} when the command's header could
 * not be parsed; {@code text} is always populated with the (trimmed) source fragment so callers can
 * still report where the problem is.
 *
 * @param verb the command verb, upper-cased ({@code CREATE}, {@code RECREATE}, {@code ALTER},
 *             {@code DROP}, or {@code RENAME}), or {@code null} if the header could not be parsed
 * @param type the component type as written in the MDL (for example {@code Objecttype}), or
 *             {@code null} if the header could not be parsed
 * @param name the component name, which may contain dots (for example {@code person__sys.student__c}),
 *             or {@code null} if the header could not be parsed
 * @param text the full trimmed text of this command, including its trailing {@code ;} when present
 */
public record MdlCommand(String verb, String type, String name, String text) {
}
