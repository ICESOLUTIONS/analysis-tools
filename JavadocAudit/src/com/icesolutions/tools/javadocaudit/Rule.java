package com.icesolutions.tools.javadocaudit;

/** Every check the audit makes, with the texts the report shows for it. */
enum Rule {
    // Wrong or stale: the comment says something the code doesn't do
    PARAM_UNKNOWN(Category.WRONG, Severity.HIGH, "@param for a parameter that doesn't exist",
            "The parameter was renamed or removed, or the comment was copied from another method."),
    PARAMS_STALE(Category.WRONG, Severity.MEDIUM, "Parameter added without docs",
            "Some parameters have a @param and others don't. Usually a parameter was added later and the comment was never updated."),
    RETURN_ON_VOID(Category.WRONG, Severity.HIGH, "@return on a void method",
            "The method returns nothing, so the comment was copied or the method changed."),
    CONTRADICTS(Category.WRONG, Severity.HIGH, "Description contradicts the method",
            "A void method that \"Returns…\", a setter that \"Gets…\" or a getter that \"Sets…\": copied from a neighbour and not adapted."),
    DESCRIBES_OTHER(Category.WRONG, Severity.MEDIUM, "Describes another property or parameter",
            "The text names a different field or parameter, e.g. getFirstName() \"Returns the last name\", or @param from \"the target file\"."),
    NAMES_OTHER_CLASS(Category.WRONG, Severity.MEDIUM, "Names another class",
            "A class or constructor comment is about a different class of the code base: copied from that class."),
    THROWS_NOT_DECLARED(Category.WRONG, Severity.MEDIUM, "@throws for an exception that isn't thrown",
            "A checked exception is documented but not declared: the method changed or the comment was copied. Javadoc reports it as an error."),
    COPIED_DESCRIPTION(Category.WRONG, Severity.MEDIUM, "Copied description",
            "Word for word the same description on members with different names in one class, or copied from another class where it fits the other member's name and not this one's. Classes that share several descriptions are taken to be parallel classes and left alone."),
    BROKEN_LINK(Category.WRONG, Severity.MEDIUM, "Link to a member that doesn't exist",
            "{@link #…} or @see points at a member that isn't in the class or its superclasses: renamed or removed. Javadoc reports it as an error."),
    DUPLICATE_TAG(Category.WRONG, Severity.MEDIUM, "Same tag twice",
            "Two @param for the same parameter or two @return: copy-paste inside the comment."),

    // Broken markup: javadoc rejects it, or the text renders wrongly
    MALFORMED(Category.BROKEN, Severity.MEDIUM, "Malformed javadoc",
            "A bare < or &, an unterminated {@link, @link without braces, or generics such as List<String> written as text. Text vanishes from the generated HTML and javadoc fails."),
    TAG_TYPO(Category.BROKEN, Severity.MEDIUM, "Misspelled tag",
            "@parm, @returns, @Param: javadoc doesn't know the tag, so what it says is lost."),
    UNKNOWN_TAG(Category.BROKEN, Severity.LOW, "Unknown tag",
            "Tags javadoc doesn't know: old XDoclet tags, or an annotation at the start of a line in example code. Allow your own tags with --tags."),
    HTML_OUTDATED(Category.BROKEN, Severity.LOW, "Outdated HTML",
            "<p/>, <br/>, <tt>, <center>, <font>: javadoc on JDK 9 and later (HTML5) rejects them."),
    HTML_UNBALANCED(Category.BROKEN, Severity.LOW, "Unclosed or stray HTML tag",
            "An unclosed <b> or <pre> spills into the rest of the page, and a stray end tag is an error."),
    INHERITDOC_MISUSE(Category.BROKEN, Severity.LOW, "{@inheritDoc} with nothing to inherit",
            "Constructors, static methods, fields and methods that override nothing inherit no documentation, so the text comes out empty."),

    // Placeholders: looks documented, says nothing
    PLACEHOLDER(Category.PLACEHOLDER, Severity.MEDIUM, "IDE template text",
            "Text an IDE or template generated and nobody replaced: \"Insert the method's description here\", \"TODO Auto-generated method stub\", \"Description of the Parameter\", ${user}."),
    EMPTY_JAVADOC(Category.PLACEHOLDER, Severity.MEDIUM, "Empty javadoc",
            "/** */ without any text. Counted as missing in the coverage."),
    TRIVIAL(Category.PLACEHOLDER, Severity.LOW, "Only repeats the name",
            "\"Process order.\" on processOrder(): the comment adds nothing the name doesn't already say. Getters, setters and fields are left out."),
    EMPTY_TAG(Category.PLACEHOLDER, Severity.LOW, "Tags without text",
            "@param x, @return or @throws with nothing after them."),
    TODO(Category.PLACEHOLDER, Severity.LOW, "TODO in javadoc",
            "Unfinished work noted in the published documentation."),

    // Missing
    MISSING_JAVADOC(Category.MISSING, Severity.LOW, "No javadoc",
            "API (public and protected by default, see --visibility) without documentation. Methods that override something are left out: they inherit their documentation."),
    NO_DESCRIPTION(Category.MISSING, Severity.LOW, "Tags but no description",
            "The comment has @param or @return, but no text saying what the member does."),
    MISSING_PARAM(Category.MISSING, Severity.LOW, "No @param",
            "The method is described, but none of its parameters are."),
    MISSING_RETURN(Category.MISSING, Severity.LOW, "No @return",
            "A method that returns something, but the comment doesn't say what. Left out when the description starts with \"Returns\" or \"Gets\"."),
    MISSING_THROWS(Category.MISSING, Severity.LOW, "No @throws",
            "A declared exception isn't documented: when is it thrown?"),
    DEPRECATION(Category.MISSING, Severity.LOW, "Deprecated without explanation",
            "@Deprecated without a @deprecated tag saying why and what to use instead, or a @deprecated tag without the annotation."),
    MISSING_PACKAGE_DOC(Category.MISSING, Severity.LOW, "No package documentation",
            "The package has no package-info.java or package.html."),

    // Misplaced
    JAVADOC_IGNORED(Category.MISPLACED, Severity.MEDIUM, "Javadoc that javadoc ignores",
            "A /** comment after the annotations, or two /** comments in a row: javadoc only uses the one right before the declaration."),
    NOT_JAVADOC(Category.MISPLACED, Severity.MEDIUM, "Plain comment where javadoc belongs",
            "API without javadoc, but with a /* … */ or // comment right above it. Javadoc and the IDE don't show it: make it /**."),
    STRAY_JAVADOC(Category.MISPLACED, Severity.LOW, "/** used for an ordinary comment",
            "A /** comment inside a method body, as a file header, or before nothing javadoc documents. Use /* or //."),

    // Housekeeping
    SUMMARY_CUT(Category.HOUSEKEEPING, Severity.LOW, "Summary cut short",
            "Javadoc's summary ends at the first period followed by a space, so \"e.g. \", \"i.e. \" or \"f.eks. \" cuts it off mid-sentence in the overview tables."),
    SUMMARY_LONG(Category.HOUSEKEEPING, Severity.LOW, "No period ends the summary",
            "The first sentence has no period, so a whole long paragraph becomes the summary in the overview tables."),
    COMMENTED_OUT_CODE(Category.HOUSEKEEPING, Severity.LOW, "Commented-out code",
            "Dead code kept in comments. Version control remembers it."),
    VCS_KEYWORD(Category.HOUSEKEEPING, Severity.LOW, "CVS/SVN keyword",
            "$Id$, $Revision$, $Log$: frozen since the code moved to another version control system, so now wrong. Reported once per file."),
    CHANGE_LOG(Category.HOUSEKEEPING, Severity.LOW, "Change history in a comment",
            "Dated change entries kept by hand: that is what version control is for."),
    MOJIBAKE(Category.HOUSEKEEPING, Severity.MEDIUM, "Garbled characters",
            "Text that went through a wrong encoding: \"Ã¸\" for \"ø\", \"?\" for \"æ\", or the replacement character."),
    NOT_UTF8(Category.HOUSEKEEPING, Severity.LOW, "File isn't UTF-8",
            "The file was read as windows-1252. Javadoc and javac with -encoding UTF-8 garble its non-ASCII letters."),
    PARSE_ERROR(Category.HOUSEKEEPING, Severity.LOW, "File doesn't parse",
            "Syntax errors, e.g. \"enum\" used as a name in pre-Java-5 code. Findings in the file may be off.");

    /** How bad a finding is. */
    enum Severity {
        HIGH, MEDIUM, LOW;

        String label() {
            return name().charAt(0) + name().substring(1).toLowerCase();
        }
    }

    /** The groups the report shows the rules in. */
    enum Category {
        WRONG("Wrong or stale", "The comment says something the code doesn't do: copy-paste, or a change that never reached the comment."),
        BROKEN("Broken markup", "Javadoc (JDK 8 and later) rejects these, or the text renders wrongly."),
        PLACEHOLDER("Empty and placeholder", "Looks documented, but says nothing."),
        MISSING("Missing", "API without documentation."),
        MISPLACED("Misplaced", "Documentation javadoc never sees, or javadoc syntax used for ordinary comments."),
        HOUSEKEEPING("Housekeeping", "Old habits and leftovers.");

        final String title;
        final String why;

        Category(String title, String why) {
            this.title = title;
            this.why = why;
        }
    }

    final Category category;
    final Severity severity;
    final String title;
    final String why;

    Rule(Category category, Severity severity, String title, String why) {
        this.category = category;
        this.severity = severity;
        this.title = title;
        this.why = why;
    }
}
