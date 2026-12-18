package com.veeva.vault.toolbox.core.vpk;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Tests for {@link MdlCommandSplitter}, which splits MDL text into commands and parses each
 * command's verb, component type and component name.
 */
public class MdlCommandSplitterTest {

    /** A single command is returned whole, with its verb, type and name parsed. */
    @Test
    public void split_singleCommand_returnsOneCommand() {
        String mdl = "RECREATE Object sample__c (\n   label('Sample')\n);";

        List<MdlCommand> commands = MdlCommandSplitter.split(mdl);

        assertEquals(1, commands.size());
        MdlCommand command = commands.get(0);
        assertEquals("RECREATE", command.verb());
        assertEquals("Object", command.type());
        assertEquals("sample__c", command.name());
        assertEquals(mdl, command.text());
    }

    /** Commands separated by semicolons are returned in order, each with its own type and name. */
    @Test
    public void split_multipleCommands_returnsEachCommand() {
        String mdl = "RECREATE Object sample__c (label('Sample'));\n"
                + "RECREATE Picklist shape__c (label('Shape'));";

        List<MdlCommand> commands = MdlCommandSplitter.split(mdl);

        assertEquals(2, commands.size());
        assertEquals("Object", commands.get(0).type());
        assertEquals("sample__c", commands.get(0).name());
        assertEquals("Picklist", commands.get(1).type());
        assertEquals("shape__c", commands.get(1).name());
    }

    /** A semicolon inside a single-quoted string does not end the command. */
    @Test
    public void split_semicolonInsideQuotedString_notTreatedAsSplitPoint() {
        String mdl = "RECREATE Object sample__c (\n"
                + "   label('Sample; still one string')\n"
                + ");";

        List<MdlCommand> commands = MdlCommandSplitter.split(mdl);

        assertEquals(1, commands.size());
        assertTrue(commands.get(0).text().contains("Sample; still one string"));
    }

    /** A backslash-escaped quote does not close the string, so a later semicolon in it does not end the command. */
    @Test
    public void split_escapedBackslashQuoteInsideString_notTreatedAsClosingQuote() {
        String mdl = "RECREATE Object sample__c (\n"
                + "   label('It\\'s still; one string')\n"
                + ");";

        List<MdlCommand> commands = MdlCommandSplitter.split(mdl);

        assertEquals(1, commands.size());
        assertTrue(commands.get(0).text().contains("It\\'s still; one string"));
    }

    /** A doubled quote does not close the string, so a later semicolon in it does not end the command. */
    @Test
    public void split_doubledQuoteInsideString_notTreatedAsClosingQuote() {
        String mdl = "RECREATE Object sample__c (\n"
                + "   label('It''s still; one string')\n"
                + ");";

        List<MdlCommand> commands = MdlCommandSplitter.split(mdl);

        assertEquals(1, commands.size());
        assertTrue(commands.get(0).text().contains("It''s still; one string"));
    }

    /** A final command without a semicolon is still returned, with surrounding whitespace trimmed. */
    @Test
    public void split_trailingWhitespaceNoTrailingSemicolon_keepsFragment() {
        String mdl = "RECREATE Object sample__c (label('Sample'))   \n  ";

        List<MdlCommand> commands = MdlCommandSplitter.split(mdl);

        assertEquals(1, commands.size());
        assertEquals("Object", commands.get(0).type());
        assertEquals("sample__c", commands.get(0).name());
        assertEquals("RECREATE Object sample__c (label('Sample'))", commands.get(0).text());
    }

    /** A dotted component name such as {@code person__sys.student__c} is parsed as one name. */
    @Test
    public void split_dottedName_parsesWholeDottedNameAsName() {
        String mdl = "ALTER Objecttype person__sys.student__c (active(true));";

        List<MdlCommand> commands = MdlCommandSplitter.split(mdl);

        assertEquals(1, commands.size());
        assertEquals("ALTER", commands.get(0).verb());
        assertEquals("Objecttype", commands.get(0).type());
        assertEquals("person__sys.student__c", commands.get(0).name());
    }

    /** A fully qualified Java class name used as a component name is parsed as one name. */
    @Test
    public void split_dottedJavaClassName_parsesWholeDottedNameAsName() {
        String mdl = "CREATE Recordtrigger com.veeva.vault.custom.triggers.Hello (active(true));";

        List<MdlCommand> commands = MdlCommandSplitter.split(mdl);

        assertEquals(1, commands.size());
        assertEquals("CREATE", commands.get(0).verb());
        assertEquals("Recordtrigger", commands.get(0).type());
        assertEquals("com.veeva.vault.custom.triggers.Hello", commands.get(0).name());
    }

    /** For {@code RENAME ... TO ...}, the name is the current name, not the new one. */
    @Test
    public void split_rename_usesFirstNameAfterType() {
        String mdl = "RENAME Picklist old_name__c TO new_name__c;";

        List<MdlCommand> commands = MdlCommandSplitter.split(mdl);

        assertEquals(1, commands.size());
        assertEquals("RENAME", commands.get(0).verb());
        assertEquals("Picklist", commands.get(0).type());
        assertEquals("old_name__c", commands.get(0).name());
    }

    /** A {@code DROP} command's verb, type and name are parsed. */
    @Test
    public void split_drop_parsesHeader() {
        String mdl = "DROP Object sample__c;";

        List<MdlCommand> commands = MdlCommandSplitter.split(mdl);

        assertEquals(1, commands.size());
        assertEquals("DROP", commands.get(0).verb());
        assertEquals("Object", commands.get(0).type());
        assertEquals("sample__c", commands.get(0).name());
    }

    /** Text that is not an MDL command is returned as-is with a {@code null} verb, type and name. */
    @Test
    public void split_unparseableFragment_returnsNullVerbTypeName() {
        String mdl = "this is not valid mdl at all;";

        List<MdlCommand> commands = MdlCommandSplitter.split(mdl);

        assertEquals(1, commands.size());
        MdlCommand command = commands.get(0);
        assertNull(command.verb());
        assertNull(command.type());
        assertNull(command.name());
        assertEquals("this is not valid mdl at all;", command.text());
    }

    /** The {@code IF NOT EXISTS} and {@code IF EXISTS} operators are skipped, so the name is the component name. */
    @Test
    public void split_ifExistsOperators_parseComponentName() {
        List<MdlCommand> commands = MdlCommandSplitter.split(
                "RECREATE Picklist IF NOT EXISTS color__c (label('Color'));\n"
                        + "alter object if exists sample__c (label('Sample'));");

        assertEquals(2, commands.size());
        assertEquals("Picklist", commands.get(0).type());
        assertEquals("color__c", commands.get(0).name());
        assertEquals("ALTER", commands.get(1).verb());
        assertEquals("Object", commands.get(1).type());
        assertEquals("sample__c", commands.get(1).name());
    }

    /** A component named like the operator keyword is still read as the name. */
    @Test
    public void split_componentNamedIf_isNotMistakenForOperator() {
        MdlCommand command = MdlCommandSplitter.split("DROP Picklist if__c;").get(0);

        assertEquals("if__c", command.name());
    }

    /** The type name is returned in its documented form whatever case it was written in. */
    @Test
    public void split_typeName_isCanonicalCase() {
        assertEquals("Picklist", MdlCommandSplitter.split("DROP PICKLIST color__c;").get(0).type());
        assertEquals("Docfield", MdlCommandSplitter.split("DROP docfield size__c;").get(0).type());
    }

    /** A leading UTF-8 byte order mark is ignored and is not part of the command text. */
    @Test
    public void split_leadingByteOrderMark_isIgnored() {
        List<MdlCommand> commands = MdlCommandSplitter.split("\uFEFFDROP Picklist color__c;");

        assertEquals(1, commands.size());
        assertEquals("color__c", commands.get(0).name());
        assertEquals("DROP Picklist color__c;", commands.get(0).text());
    }
}
