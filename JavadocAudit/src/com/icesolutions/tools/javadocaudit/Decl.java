package com.icesolutions.tools.javadocaudit;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** A declaration javadoc can document: a package, type, constructor, method, field or enum constant. */
final class Decl {
    enum Kind {
        PACKAGE, CLASS, INTERFACE, ENUM, RECORD, ANNOTATION, CONSTRUCTOR, METHOD, FIELD, ENUM_CONSTANT;

        boolean isType() {
            return this == CLASS || this == INTERFACE || this == ENUM || this == RECORD || this == ANNOTATION;
        }

        String word() {
            return switch (this) {
                case ENUM_CONSTANT -> "enum constant";
                case ANNOTATION -> "annotation type";
                default -> name().toLowerCase();
            };
        }
    }

    /** Ordered from most to least visible, so a larger ordinal is less visible. */
    enum Visibility { PUBLIC, PROTECTED, PACKAGE, PRIVATE }

    final Kind kind;
    final String name;
    /** The enclosing type, or null for a top-level type or a package. */
    final Decl owner;
    final SourceFile file;

    int start, end;
    /** End of the modifiers and annotations, or -1 when there are none. */
    int modsEnd = -1;
    /** Line of the name (after the annotations). */
    int line;
    /** In a method body or an anonymous class: not part of any API. */
    boolean local;
    boolean anonymous;
    final Set<String> modifiers = new LinkedHashSet<>();
    /** Simple names of the annotations. */
    final List<String> annotations = new ArrayList<>();
    /** Return type of a method, type of a field; null for others. */
    String type;
    final List<String> params = new ArrayList<>();
    final List<String> paramTypes = new ArrayList<>();
    final List<String> typeParams = new ArrayList<>();
    /** Simple names of the declared exceptions. */
    final List<String> throwsTypes = new ArrayList<>();
    /** Simple name of the superclass (types), or the type an anonymous class extends or implements. */
    String superclass;
    final List<String> interfaces = new ArrayList<>();
    final List<Decl> members = new ArrayList<>();
    final List<String> recordComponents = new ArrayList<>();
    /** One-line declaration as written, for the report. */
    String signature = "";

    Doc doc;
    Comment docComment;
    /** Plain comments right above the declaration (no blank line between). */
    List<Comment> above = List.of();
    /** Eclipse's "(non-Javadoc)" marker above it: an override written before @Override existed. */
    boolean nonJavadocMarker;

    /** TRUE when it overrides or implements a method, FALSE when it certainly doesn't, null when unknown. */
    Boolean override;
    /** The supertype outside the code base it may override a method of. */
    String overrideHint;

    Decl(Kind kind, String name, Decl owner, SourceFile file) {
        this.kind = kind;
        this.name = name;
        this.owner = owner;
        this.file = file;
    }

    boolean isMethodLike() {
        return kind == Kind.METHOD || kind == Kind.CONSTRUCTOR;
    }

    boolean isStatic() {
        return modifiers.contains("static");
    }

    /** The type that contains this member, or the type itself. */
    Decl type() {
        return kind.isType() ? this : owner;
    }

    Visibility visibility() {
        if (modifiers.contains("public")) return Visibility.PUBLIC;
        if (modifiers.contains("protected")) return Visibility.PROTECTED;
        if (modifiers.contains("private")) return Visibility.PRIVATE;
        if (kind == Kind.PACKAGE) return Visibility.PUBLIC;
        if (owner != null) {
            Kind o = owner.kind;
            if (o == Kind.INTERFACE || o == Kind.ANNOTATION) return Visibility.PUBLIC;
            if (kind == Kind.ENUM_CONSTANT) return Visibility.PUBLIC;
            if (o == Kind.ENUM && kind == Kind.CONSTRUCTOR) return Visibility.PRIVATE;
        }
        return Visibility.PACKAGE;
    }

    /** The visibility from outside: a public method of a private class is private. */
    Visibility effectiveVisibility() {
        if (local) return Visibility.PRIVATE;
        Visibility v = visibility();
        for (Decl o = owner; o != null; o = o.owner) {
            Visibility ov = o.visibility();
            if (ov.ordinal() > v.ordinal()) v = ov;
        }
        return v;
    }

    boolean isAccessor() {
        return isGetter() || isSetter();
    }

    boolean isGetter() {
        return kind == Kind.METHOD && params.isEmpty() && !"void".equals(type) && accessorProperty(name, false) != null;
    }

    boolean isSetter() {
        return kind == Kind.METHOD && params.size() == 1 && "void".equals(type) && name.length() > 3 && name.startsWith("set")
                && Character.isUpperCase(name.charAt(3));
    }

    /** The property of a getter (getName, isActive, hasItems) or setter (setName), or null. */
    static String accessorProperty(String name, boolean setter) {
        String[] prefixes = setter ? new String[] {"set"} : new String[] {"get", "is", "has"};
        for (String p : prefixes) {
            if (name.length() > p.length() && name.startsWith(p) && Character.isUpperCase(name.charAt(p.length()))) {
                return name.substring(p.length());
            }
        }
        return null;
    }

    /** The property name for getters, setters and fields, or null. */
    String property() {
        if (kind == Kind.FIELD) return Words.baseName(name);
        if (isSetter()) return name.substring(3);
        if (isGetter()) return accessorProperty(name, false);
        return null;
    }

    /** Type.member(ParamTypes), e.g. Customer.setName(String). */
    String label() {
        StringBuilder sb = new StringBuilder();
        if (kind == Kind.PACKAGE) return "package " + name;
        if (owner != null) sb.append(owner.label()).append('.');
        sb.append(name);
        if (isMethodLike()) {
            sb.append('(');
            for (int i = 0; i < paramTypes.size(); i++) {
                if (i > 0) sb.append(", ");
                sb.append(Words.simpleType(paramTypes.get(i)));
            }
            sb.append(')');
        }
        return sb.toString();
    }

    /** "public method", "protected field", for messages. */
    String describe() {
        String v = switch (visibility()) {
            case PUBLIC -> "Public";
            case PROTECTED -> "Protected";
            case PACKAGE -> "Package-private";
            case PRIVATE -> "Private";
        };
        return v + " " + kind.word();
    }
}
