package com.icesolutions.tools.javadocaudit;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

/** The text of a source file and where its lines start. */
final class SourceText {
    static final Charset WINDOWS_1252 = Charset.forName("windows-1252");

    final String content;
    /** UTF-8 failed, so the file was read as windows-1252. */
    final boolean notUtf8;
    private final int[] lineStarts;

    SourceText(String content, boolean notUtf8) {
        if (!content.isEmpty() && content.charAt(0) == '﻿') content = content.substring(1);
        this.content = content;
        this.notUtf8 = notUtf8;
        int[] starts = new int[64];
        int n = 0;
        starts[n++] = 0;
        for (int i = 0; i < content.length(); i++) {
            char c = content.charAt(i);
            if (c == '\n' || (c == '\r' && (i + 1 >= content.length() || content.charAt(i + 1) != '\n'))) {
                if (n == starts.length) starts = Arrays.copyOf(starts, n * 2);
                starts[n++] = i + 1;
            }
        }
        this.lineStarts = Arrays.copyOf(starts, n);
    }

    /**
     * Reads a file. With no encoding given it tries UTF-8 and falls back to windows-1252, the usual
     * encoding of old Windows-made sources.
     */
    static SourceText read(Path file, Charset encoding) throws IOException {
        byte[] b = Files.readAllBytes(file);
        if (encoding != null) return new SourceText(new String(b, encoding), false);
        try {
            String s = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(b)).toString();
            return new SourceText(s, false);
        } catch (CharacterCodingException e) {
            return new SourceText(new String(b, WINDOWS_1252), true);
        }
    }

    /** The 1-based line of an offset. */
    int line(int pos) {
        int i = Arrays.binarySearch(lineStarts, Math.max(0, pos));
        return i >= 0 ? i + 1 : -i - 1;
    }

    /** Only whitespace between the two offsets. */
    boolean blank(int from, int to) {
        for (int i = Math.max(0, from); i < Math.min(to, content.length()); i++) {
            if (!Character.isWhitespace(content.charAt(i))) return false;
        }
        return true;
    }

    /** Line breaks between the two offsets. */
    int newlines(int from, int to) {
        int n = 0;
        for (int i = Math.max(0, from); i < Math.min(to, content.length()); i++) {
            if (content.charAt(i) == '\n') n++;
        }
        return n;
    }
}
