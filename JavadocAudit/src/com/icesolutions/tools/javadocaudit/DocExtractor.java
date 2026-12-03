package com.icesolutions.tools.javadocaudit;

import com.sun.source.doctree.AuthorTree;
import com.sun.source.doctree.DeprecatedTree;
import com.sun.source.doctree.DocCommentTree;
import com.sun.source.doctree.DocTree;
import com.sun.source.doctree.EndElementTree;
import com.sun.source.doctree.EntityTree;
import com.sun.source.doctree.ErroneousTree;
import com.sun.source.doctree.IndexTree;
import com.sun.source.doctree.InheritDocTree;
import com.sun.source.doctree.LinkTree;
import com.sun.source.doctree.LiteralTree;
import com.sun.source.doctree.ParamTree;
import com.sun.source.doctree.ReferenceTree;
import com.sun.source.doctree.ReturnTree;
import com.sun.source.doctree.SeeTree;
import com.sun.source.doctree.SerialFieldTree;
import com.sun.source.doctree.SerialTree;
import com.sun.source.doctree.SinceTree;
import com.sun.source.doctree.StartElementTree;
import com.sun.source.doctree.SummaryTree;
import com.sun.source.doctree.SystemPropertyTree;
import com.sun.source.doctree.TextTree;
import com.sun.source.doctree.ThrowsTree;
import com.sun.source.doctree.UnknownBlockTagTree;
import com.sun.source.doctree.UnknownInlineTagTree;
import com.sun.source.doctree.ValueTree;
import com.sun.source.doctree.VersionTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.util.DocSourcePositions;
import com.sun.source.util.DocTreeScanner;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Turns javac's tree of one doc comment into a {@link Doc}. */
final class DocExtractor {
    /** Elements that don't break the text into separate words. */
    private static final Set<String> INLINE_HTML = Set.of(
            "a", "b", "i", "em", "strong", "code", "tt", "span", "sup", "sub", "u", "small", "big", "font", "var",
            "kbd", "samp", "cite", "abbr", "acronym", "s", "strike", "mark", "q", "dfn");

    private final Doc doc = new Doc();
    private final DocCommentTree dct;
    private final CompilationUnitTree cu;
    private final DocSourcePositions positions;
    private final SourceText src;
    private final int fallbackLine;

    private DocExtractor(DocCommentTree dct, CompilationUnitTree cu, DocSourcePositions positions, SourceText src,
            int line) {
        this.dct = dct;
        this.cu = cu;
        this.positions = positions;
        this.src = src;
        this.fallbackLine = line;
        doc.line = line;
    }

    static Doc extract(DocCommentTree dct, Comment comment, CompilationUnitTree cu, DocSourcePositions positions,
            SourceText src) {
        DocExtractor x = new DocExtractor(dct, cu, positions, src, comment.line);
        x.run();
        return x.doc;
    }

    private void run() {
        doc.firstSentence = render(dct.getFirstSentence());
        doc.rest = render(dct.getBody());
        doc.text = (doc.firstSentence + " " + doc.rest).strip();
        List<? extends DocTree> body = dct.getBody();
        if (!body.isEmpty() && body.get(0) instanceof TextTree t) {
            String b = t.getBody().strip();
            doc.restStartsLowercase = !b.isEmpty() && Character.isLowerCase(b.charAt(0));
        }
        walk(dct.getFullBody(), 0);
        int section = 1;
        for (DocTree tag : dct.getBlockTags()) {
            blockTag(tag);
            walk(List.of(tag), section++);
        }
    }

    private int line(DocTree t) {
        long p = positions.getStartPosition(cu, dct, t);
        return p < 0 ? fallbackLine : src.line((int) p);
    }

    private void blockTag(DocTree t) {
        int line = line(t);
        if (t instanceof ParamTree p) {
            doc.tags.add(new Doc.Tag("param", p.getName() == null ? "" : p.getName().getName().toString(),
                    p.isTypeParameter(), render(p.getDescription()), line));
        } else if (t instanceof ReturnTree r) {
            doc.tags.add(new Doc.Tag("return", "", false, render(r.getDescription()), line));
        } else if (t instanceof ThrowsTree th) {
            String name = th.getExceptionName() == null ? "" : Words.simpleName(th.getExceptionName().getSignature());
            String tag = th.getKind() == DocTree.Kind.EXCEPTION ? "exception" : "throws";
            doc.tags.add(new Doc.Tag(tag, name, false, render(th.getDescription()), line));
        } else if (t instanceof DeprecatedTree d) {
            doc.tags.add(new Doc.Tag("deprecated", "", false, render(d.getBody()), line));
        } else if (t instanceof SeeTree s) {
            String ref = "";
            for (DocTree r : s.getReference()) {
                if (r instanceof ReferenceTree rt) {
                    ref = rt.getSignature();
                    break;
                }
            }
            doc.tags.add(new Doc.Tag("see", ref, false, render(s.getReference()), line));
        } else if (t instanceof SinceTree s) {
            doc.tags.add(new Doc.Tag("since", "", false, render(s.getBody()), line));
        } else if (t instanceof AuthorTree a) {
            doc.tags.add(new Doc.Tag("author", "", false, render(a.getName()), line));
        } else if (t instanceof VersionTree v) {
            doc.tags.add(new Doc.Tag("version", "", false, render(v.getBody()), line));
        } else if (t instanceof SerialTree s) {
            doc.tags.add(new Doc.Tag("serial", "", false, render(s.getDescription()), line));
        } else if (t instanceof SerialFieldTree s) {
            doc.tags.add(new Doc.Tag("serialField", String.valueOf(s.getName()), false, render(s.getDescription()), line));
        } else if (!(t instanceof UnknownBlockTagTree) && t instanceof com.sun.source.doctree.BlockTagTree b) {
            // @hidden, @provides, @uses, @serialData, @spec and newer tags: known, nothing to check
            doc.tags.add(new Doc.Tag(b.getTagName(), "", false, "-", line));
        }
    }

    /** Collects HTML, references, problems and unknown tags of one section. */
    private void walk(List<? extends DocTree> trees, int section) {
        new DocTreeScanner<Void, Void>() {
            @Override
            public Void visitStartElement(StartElementTree n, Void p) {
                doc.html.add(new Doc.Html(section, false, n.getName().toString(), n.isSelfClosing(), line(n)));
                return super.visitStartElement(n, p);
            }

            @Override
            public Void visitEndElement(EndElementTree n, Void p) {
                doc.html.add(new Doc.Html(section, true, n.getName().toString(), false, line(n)));
                return super.visitEndElement(n, p);
            }

            @Override
            public Void visitErroneous(ErroneousTree n, Void p) {
                String msg = n.getDiagnostic() == null ? "error" : n.getDiagnostic().getMessage(Locale.ENGLISH);
                doc.problems.add(new Doc.Problem(msg, n.getBody(), line(n)));
                return null;
            }

            @Override
            public Void visitLink(LinkTree n, Void p) {
                ref(n.getKind() == DocTree.Kind.LINK ? "link" : "linkplain", n.getReference(), n);
                return super.visitLink(n, p);
            }

            @Override
            public Void visitValue(ValueTree n, Void p) {
                ref("value", n.getReference(), n);
                return super.visitValue(n, p);
            }

            @Override
            public Void visitSee(SeeTree n, Void p) {
                for (DocTree r : n.getReference()) {
                    if (r instanceof ReferenceTree rt) ref("see", rt, n);
                }
                return super.visitSee(n, p);
            }

            @Override
            public Void visitInheritDoc(InheritDocTree n, Void p) {
                doc.inheritDoc = true;
                return null;
            }

            @Override
            public Void visitReturn(ReturnTree n, Void p) {
                if (n.isInline()) doc.inlineReturn = true;
                return super.visitReturn(n, p);
            }

            @Override
            public Void visitUnknownBlockTag(UnknownBlockTagTree n, Void p) {
                doc.unknown.add(new Doc.Unknown(n.getTagName(), false, line(n)));
                return super.visitUnknownBlockTag(n, p);
            }

            @Override
            public Void visitUnknownInlineTag(UnknownInlineTagTree n, Void p) {
                doc.unknown.add(new Doc.Unknown(n.getTagName(), true, line(n)));
                return super.visitUnknownInlineTag(n, p);
            }
        }.scan(trees, null);
    }

    private void ref(String tag, ReferenceTree r, DocTree at) {
        if (r != null && r.getSignature() != null) doc.refs.add(new Doc.Ref(tag, r.getSignature(), line(at)));
    }

    /** Plain text of a list of doc trees, as a reader would see it. */
    static String render(List<? extends DocTree> trees) {
        StringBuilder sb = new StringBuilder();
        for (DocTree t : trees) render(t, sb);
        return Words.collapse(sb);
    }

    private static void render(DocTree t, StringBuilder sb) {
        if (t instanceof TextTree x) {
            sb.append(x.getBody());
        } else if (t instanceof LiteralTree x) {
            sb.append(x.getBody().getBody());
        } else if (t instanceof LinkTree x) {
            if (!x.getLabel().isEmpty()) {
                for (DocTree l : x.getLabel()) render(l, sb);
            } else {
                sb.append(refText(x.getReference()));
            }
        } else if (t instanceof EntityTree x) {
            sb.append(entity(x.getName().toString()));
        } else if (t instanceof ValueTree x) {
            sb.append(refText(x.getReference()));
        } else if (t instanceof ReturnTree x) {
            sb.append("Returns ");
            for (DocTree d : x.getDescription()) render(d, sb);
        } else if (t instanceof SummaryTree x) {
            for (DocTree d : x.getSummary()) render(d, sb);
        } else if (t instanceof IndexTree x) {
            render(x.getSearchTerm(), sb);
        } else if (t instanceof SystemPropertyTree x) {
            sb.append(x.getPropertyName());
        } else if (t instanceof StartElementTree x) {
            if (!INLINE_HTML.contains(x.getName().toString().toLowerCase(Locale.ROOT))) sb.append(' ');
        } else if (t instanceof EndElementTree x) {
            if (!INLINE_HTML.contains(x.getName().toString().toLowerCase(Locale.ROOT))) sb.append(' ');
        } else if (t instanceof ErroneousTree x) {
            sb.append(x.getBody());
        } else if (t instanceof UnknownInlineTagTree x) {
            for (DocTree d : x.getContent()) render(d, sb);
        } else if (t instanceof InheritDocTree) {
            sb.append("{@inheritDoc}");
        } else if (t instanceof ReferenceTree x) {
            sb.append(refText(x));
        }
    }

    /** #foo(int) as foo, Foo#bar as Foo.bar. */
    private static String refText(ReferenceTree r) {
        if (r == null || r.getSignature() == null) return "";
        String s = r.getSignature();
        int paren = s.indexOf('(');
        if (paren >= 0) s = s.substring(0, paren);
        if (s.startsWith("#")) return s.substring(1);
        return s.replace('#', '.');
    }

    private static String entity(String name) {
        switch (name) {
            case "lt": return "<";
            case "gt": return ">";
            case "amp": return "&";
            case "quot": return "\"";
            case "apos": return "'";
            case "nbsp": return " ";
            default:
                try {
                    if (name.startsWith("#x") || name.startsWith("#X")) {
                        return new String(Character.toChars(Integer.parseInt(name.substring(2), 16)));
                    }
                    if (name.startsWith("#")) return new String(Character.toChars(Integer.parseInt(name.substring(1))));
                } catch (IllegalArgumentException e) {
                    return "";
                }
                return "";
        }
    }
}
