package com.icesolutions.tools.codehealth;

import java.util.Locale;

/** Source languages supported by the analyser. */
public enum Language {
    JAVA("Java"),
    JAVASCRIPT("JavaScript");

    private final String displayName;

    Language(String displayName) {
        this.displayName = displayName;
    }

    public String displayName() {
        return displayName;
    }

    /** Returns the language for a file name, or {@code null} if the file is not supported. */
    public static Language fromFileName(String fileName) {
        String name = fileName.toLowerCase(Locale.ROOT);
        if (name.endsWith(".java")) {
            return JAVA;
        }
        if (name.endsWith(".js") || name.endsWith(".mjs") || name.endsWith(".cjs") || name.endsWith(".jsx")) {
            return JAVASCRIPT;
        }
        return null;
    }

    /** Minified bundles are generated code and would only produce noise. */
    public static boolean isMinified(String fileName) {
        String name = fileName.toLowerCase(Locale.ROOT);
        return name.endsWith(".min.js") || name.endsWith(".min.mjs") || name.endsWith(".bundle.js");
    }
}
