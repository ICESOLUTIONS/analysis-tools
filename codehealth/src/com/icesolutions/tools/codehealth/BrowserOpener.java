package com.icesolutions.tools.codehealth;

import java.awt.AWTError;
import java.awt.Desktop;
import java.awt.GraphicsEnvironment;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/** Opens a generated report in the user's default browser, without blocking or failing the run. */
final class BrowserOpener {

    /** Opens the file; returns null on success, or a short reason why it could not be opened. */
    interface Opener {
        String open(Path file);
    }

    /** Replaceable for tests. */
    static Opener opener = BrowserOpener::openInDefaultBrowser;

    private BrowserOpener() { }

    /** Reason to skip opening automatically (build servers, no display), or null if opening is fine. */
    static String skipReason() {
        if (System.getenv("CI") != null) {
            return "running on a CI server";
        }
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        boolean windowsOrMac = os.contains("win") || os.contains("mac");
        if (!windowsOrMac && System.getenv("DISPLAY") == null && System.getenv("WAYLAND_DISPLAY") == null) {
            return "no graphical display";
        }
        return null;
    }

    static String openInDefaultBrowser(Path file) {
        Path abs = file.toAbsolutePath().normalize();
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("win") || os.contains("mac")) {
            // Java's desktop integration is reliable here; the OS command is the fallback
            return openWithDesktop(abs) ? null : openWithCommand(abs, os);
        }
        // Linux/Unix: xdg-open follows the desktop's default-browser setting best
        String problem = openWithCommand(abs, os);
        return problem == null || openWithDesktop(abs) ? null : problem;
    }

    private static boolean openWithDesktop(Path abs) {
        try {
            if (GraphicsEnvironment.isHeadless() || !Desktop.isDesktopSupported()) {
                return false;
            }
            Desktop desktop = Desktop.getDesktop();
            if (desktop.isSupported(Desktop.Action.BROWSE)) {
                desktop.browse(abs.toUri());
                return true;
            }
            if (desktop.isSupported(Desktop.Action.OPEN)) {
                desktop.open(abs.toFile());
                return true;
            }
        } catch (Exception | AWTError | LinkageError e) {
            // e.g. no reachable display: fall back to the OS command
        }
        return false;
    }

    private static String openWithCommand(Path abs, String os) {
        List<String> command;
        if (os.contains("win")) {
            command = List.of("rundll32", "url.dll,FileProtocolHandler", abs.toString());
        } else if (os.contains("mac")) {
            command = List.of("open", abs.toString());
        } else {
            command = List.of("xdg-open", abs.toString());
        }
        try {
            new ProcessBuilder(command)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start(); // don't wait: the browser keeps running after we exit
            return null;
        } catch (IOException | RuntimeException e) {
            return "could not start '" + command.get(0) + "'";
        }
    }
}
