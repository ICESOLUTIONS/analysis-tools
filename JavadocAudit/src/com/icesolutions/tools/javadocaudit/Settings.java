package com.icesolutions.tools.javadocaudit;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** The command line, and the settings file that holds the same options. */
final class Settings {
    /** Read from the current folder, or else from the (first) folder that is checked. */
    static final String SETTINGS_FILE = "javadoc-audit.conf";

    static final String USAGE = """
            Usage: java -jar javadoc-audit.jar [options] <folder or file>...

            Finds suspicious, wrong and missing comments in the .java files of the folders
            and writes an HTML report (no compilation, no class path needed; needs a JDK 17+).

            Options:
              -o, --out <file>         report file (default: <project>-javadoc-audit.html in the folder that is checked)
                  --name <project>     the project's name in the report (default: from the folder's path)
                  --open               open the report in the browser
                  --visibility <v>     public, protected (default), package or private:
                                       which members must have javadoc
                  --exclude <glob>     leave out matching paths, e.g. "**/test/**" (repeatable)
                  --include-generated  also check generated code (skipped by default)
                  --tags <a,b>         custom javadoc tags that are fine, e.g. todo,ejb.bean; a * at the
                                       end allows every tag that starts so, e.g. ice.*
                  --disable <rules>    turn rules off, by name or title, comma-separated:
                                       NO_DESCRIPTION,COMMENTED_OUT_CODE or "Tags but no description"
                  --enable <rules>     turn rules back on that the settings file turns off
                  --encoding <cs>      read the files in this encoding (default: UTF-8, falling
                                       back to windows-1252 for files that aren't UTF-8)
                  --link <kind>        where file links in the report go: file (default), vscode,
                                       idea, or a template with {path} and {line}
                  --threads <n>        parser threads (default: processors, at most 8)
                  --config <file>      settings file to use (default: javadoc-audit.conf in the
                                       current folder, or else in the folder that is checked)
                  --no-config          don't read a settings file
                  --rules              list the rules and exit
              -h, --help               this text

            A settings file holds the same options, one per line, without the dashes:
              # Allowed for now
              disable NO_DESCRIPTION
              disable Tags without text
              tags ice.*
              exclude **/test/**
            Options on the command line come after the file, so they win.
            """;

    final List<Path> inputs = new ArrayList<>();
    Path out;
    /** The project's name as given, or null to take it from the path. */
    String name;
    boolean open;
    Decl.Visibility visibility = Decl.Visibility.PROTECTED;
    final List<String> excludeGlobs = new ArrayList<>();
    final List<PathMatcher> excludes = new ArrayList<>();
    boolean includeGenerated;
    final Set<String> tags = new HashSet<>();
    final Set<Rule> disabled = EnumSet.noneOf(Rule.class);
    Charset encoding;
    String link = "file";
    int threads = Math.max(1, Math.min(8, Runtime.getRuntime().availableProcessors()));
    boolean help, listRules;
    /** The settings file that was read, or null. */
    Path settingsFile;
    private Path config;
    private boolean noConfig;

    static Settings parse(String[] args) {
        return parse(args, Path.of("").toAbsolutePath());
    }

    /** The settings file (if any) first, then the command line. */
    static Settings parse(String[] args, Path currentFolder) {
        Settings cli = new Settings();
        cli.apply(List.of(args), null, true);
        Path file = cli.noConfig ? null : cli.config != null ? cli.config : find(currentFolder, cli.inputs);
        Settings s = cli;
        if (file != null) {
            if (!Files.isRegularFile(file)) throw new IllegalArgumentException("No settings file " + file);
            s = new Settings();
            s.settingsFile = file;
            s.readFile(file);
            s.apply(List.of(args), null, true);
        }
        if (s.inputs.isEmpty() && !s.help && !s.listRules) throw new IllegalArgumentException("Give a folder to check.");
        return s;
    }

    private static Path find(Path currentFolder, List<Path> inputs) {
        Path here = currentFolder.resolve(SETTINGS_FILE);
        if (Files.isRegularFile(here)) return here;
        if (!inputs.isEmpty()) {
            Path in = currentFolder.resolve(inputs.get(0));
            Path there = in.resolve(SETTINGS_FILE);
            if (Files.isDirectory(in) && Files.isRegularFile(there)) return there;
        }
        return null;
    }

    /** Lines like "disable NO_DESCRIPTION", "--threads 4" or "visibility = public"; # starts a comment. */
    private void readFile(Path file) {
        List<String> lines;
        try {
            lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalArgumentException("Could not read " + file + ": " + e.getMessage());
        }
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i).strip();
            if (line.isEmpty() || line.startsWith("#")) continue;
            int cut = 0;
            while (cut < line.length() && !Character.isWhitespace(line.charAt(cut)) && line.charAt(cut) != '='
                    && line.charAt(cut) != ':') {
                cut++;
            }
            String option = line.substring(0, cut);
            String value = line.substring(cut).strip();
            if (option.contains("/") || option.contains("\\")) {
                throw new IllegalArgumentException(file + " line " + (i + 1) + ": folders go on the command line, not in the settings file");
            }
            if (value.startsWith("=") || value.startsWith(":")) value = value.substring(1).strip();
            if (!option.startsWith("-")) option = "--" + option;
            List<String> tokens = new ArrayList<>(List.of(option));
            if (!value.isEmpty()) tokens.add(value);
            try {
                apply(tokens, file.getFileName() + " line " + (i + 1), false);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(file + " line " + (i + 1) + ": " + e.getMessage());
            }
        }
    }

    /** Applies options in order. From a file there are no folders, and an option's value is the rest of its line. */
    private void apply(List<String> args, String where, boolean commandLine) {
        for (int i = 0; i < args.size(); i++) {
            String a = args.get(i);
            switch (a) {
                case "-h", "--help", "-?" -> help = true;
                case "--rules" -> listRules = true;
                case "--open" -> open = true;
                case "--include-generated" -> includeGenerated = true;
                case "--no-config" -> noConfig = true;
                case "--config" -> config = Path.of(value(args, ++i, a));
                case "-o", "--out" -> out = Path.of(value(args, ++i, a));
                case "--name" -> name = value(args, ++i, a).strip();
                case "--visibility" -> {
                    String v = value(args, ++i, a).toUpperCase(Locale.ROOT);
                    try {
                        visibility = Decl.Visibility.valueOf(v);
                    } catch (IllegalArgumentException e) {
                        throw new IllegalArgumentException("--visibility must be public, protected, package or private");
                    }
                }
                case "--exclude" -> {
                    String g = value(args, ++i, a).replace('\\', '/');
                    excludeGlobs.add(g);
                    excludes.add(FileSystems.getDefault().getPathMatcher("glob:" + g));
                }
                case "--tags" -> {
                    for (String t : value(args, ++i, a).split(",")) {
                        String x = t.strip();
                        if (x.startsWith("@")) x = x.substring(1);
                        if (!x.isEmpty()) tags.add(x);
                    }
                }
                case "--disable" -> disabled.addAll(rules(value(args, ++i, a)));
                case "--enable" -> disabled.removeAll(rules(value(args, ++i, a)));
                case "--encoding" -> encoding = Charset.forName(value(args, ++i, a));
                case "--link" -> link = value(args, ++i, a);
                case "--threads" -> {
                    try {
                        threads = Math.max(1, Integer.parseInt(value(args, ++i, a)));
                    } catch (NumberFormatException e) {
                        throw new IllegalArgumentException("--threads needs a number");
                    }
                }
                default -> {
                    if (a.startsWith("-") && a.length() > 1) {
                        throw new IllegalArgumentException("Unknown option " + (commandLine ? a : a.substring(2)));
                    }
                    if (!commandLine) throw new IllegalArgumentException("Folders go on the command line, not in " + where);
                    inputs.add(Path.of(a));
                }
            }
        }
    }

    private static String value(List<String> args, int i, String option) {
        if (i >= args.size()) throw new IllegalArgumentException(option + " needs a value");
        return args.get(i);
    }

    /** Rules by name (NO_DESCRIPTION) or by title ("Tags but no description"), comma-separated. */
    static Set<Rule> rules(String list) {
        Set<Rule> out = EnumSet.noneOf(Rule.class);
        for (String part : list.split(",")) {
            String r = part.strip();
            if (r.length() >= 2 && (r.startsWith("\"") && r.endsWith("\"") || r.startsWith("'") && r.endsWith("'"))) {
                r = r.substring(1, r.length() - 1).strip();
            }
            if (r.isEmpty()) continue;
            Rule rule = rule(r);
            if (rule == null) throw new IllegalArgumentException("Unknown rule " + r + " (see --rules)");
            out.add(rule);
        }
        return out;
    }

    private static Rule rule(String name) {
        for (Rule rule : Rule.values()) {
            if (rule.name().equalsIgnoreCase(name.replace(' ', '_').replace('-', '_')) || rule.title.equalsIgnoreCase(name)) {
                return rule;
            }
        }
        return null;
    }

    /** Folder names that don't name a project: src/main/java, trunk, sources. */
    private static final Set<String> GENERIC_DIRS = Set.of("src", "source", "sources", "main", "java", "test", "tests",
            "code", "trunk", "head", "master", "workspace", "repo", "repos", "repository", "git", "svn", "checkout");

    /** The project's name: --name, or else taken from the folders that are checked. */
    String projectName() {
        if (name != null && !name.isEmpty()) return name;
        List<String> names = new ArrayList<>(new LinkedHashSet<>(inputs.stream().map(Settings::projectName).toList()));
        if (names.isEmpty()) return "project";
        if (names.size() <= 3) return String.join(" + ", names);
        return String.join(" + ", names.subList(0, 3)) + " + " + (names.size() - 3) + " more";
    }

    /**
     * The nearest folder up the path that isn't src, main, java, trunk and the like:
     * C:\work\shop\src\main\java is "shop", C:\svn\shop\branches\release-2 is "shop-release-2".
     */
    static String projectName(Path input) {
        Path p = input.toAbsolutePath().normalize();
        if (Files.isRegularFile(p) && p.getParent() != null) p = p.getParent();
        for (Path q = p; q != null && q.getFileName() != null; q = q.getParent()) {
            String n = q.getFileName().toString();
            if (GENERIC_DIRS.contains(n.toLowerCase(Locale.ROOT))) continue;
            Path parent = q.getParent();
            Path grand = parent == null ? null : parent.getParent();
            if (grand != null && grand.getFileName() != null) {
                String pn = parent.getFileName().toString().toLowerCase(Locale.ROOT);
                if (pn.equals("branches") || pn.equals("tags")) return grand.getFileName() + "-" + n;
            }
            return n;
        }
        return "project";
    }

    /** The report file: -o, or else &lt;project&gt;-javadoc-audit.html in the (first) folder that is checked. */
    Path report() {
        if (out != null) return out;
        String file = fileName(projectName()) + "-javadoc-audit.html";
        if (inputs.isEmpty()) return Path.of(file);
        Path in = inputs.get(0);
        Path folder = Files.isRegularFile(in) ? in.toAbsolutePath().getParent() : in;
        return folder == null ? Path.of(file) : folder.resolve(file);
    }

    /** A name made safe for a file name: letters, digits, dot, dash and underscore. */
    static String fileName(String name) {
        String s = name.replaceAll("[^\\p{L}\\p{N}._-]+", "-").replaceAll("^[-.]+|[-.]+$", "");
        return s.isEmpty() ? "project" : s;
    }

    /** A custom tag the user allows: listed, or matched by an entry ending in * (ice.* allows @ice.anything). */
    boolean allowsTag(String name) {
        if (tags.contains(name)) return true;
        for (String t : tags) {
            if (t.endsWith("*") && name.startsWith(t.substring(0, t.length() - 1))) return true;
        }
        return false;
    }

    /** What the settings change from the defaults, in words; empty when nothing. */
    List<String> describe() {
        List<String> out = new ArrayList<>();
        if (!disabled.isEmpty()) {
            List<String> titles = new ArrayList<>();
            for (Rule r : disabled) titles.add(r.title);
            out.add("Turned off: " + and(titles));
        }
        if (!excludeGlobs.isEmpty()) out.add("Left out: " + and(excludeGlobs));
        switch (visibility) {
            case PUBLIC -> out.add("Javadoc required on public members only");
            case PACKAGE -> out.add("Javadoc required on package-private members too");
            case PRIVATE -> out.add("Javadoc required on all members, private ones too");
            default -> { }
        }
        if (includeGenerated) out.add("Generated code is checked too");
        if (!tags.isEmpty()) {
            List<String> t = new ArrayList<>();
            for (String x : new java.util.TreeSet<>(tags)) t.add("@" + x);
            out.add("Allowed tags: " + and(t));
        }
        if (encoding != null) out.add("All files read as " + encoding.name());
        return out;
    }

    /** "a", "a and b", "a, b and c". */
    private static String and(List<String> items) {
        if (items.size() <= 1) return String.join("", items);
        return String.join(", ", items.subList(0, items.size() - 1)) + " and " + items.get(items.size() - 1);
    }

    /** The link template: {path} is the absolute path with / separators, {line} the line. */
    String linkTemplate() {
        return switch (link.toLowerCase(Locale.ROOT)) {
            case "file" -> "file";
            case "vscode" -> "vscode://file/{path}:{line}";
            case "idea", "intellij" -> "idea://open?file={path}&line={line}";
            default -> link;
        };
    }
}
