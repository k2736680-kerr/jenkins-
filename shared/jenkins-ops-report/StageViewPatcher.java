package martech.ops;

import hudson.init.InitMilestone;
import hudson.init.Initializer;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.logging.Level;
import java.util.logging.Logger;
import jenkins.model.Jenkins;

/**
 * Idempotent patch: Stage View "Logs" opens /ops-report/ instead of the popup.
 * Re-applies after pipeline-stage-view plugin upgrades (pattern missing again).
 */
public final class StageViewPatcher {
    private static final Logger LOGGER = Logger.getLogger(StageViewPatcher.class.getName());
    private static final String MARKER_V2 = "/* martech-ops-log-redirect-v2 */";
    /**
     * Replace the whole {@code t.on(h,function(){...})} Logs handler.
     * Live stageview ends the handler as {@code }})}  (not {@code });});}).
     */
    private static final String REDIRECT_ON =
            "t.on(h,function(){"
                    + MARKER_V2
                    + "var base=(window.location.pathname.match(/^(.*?\\/job\\/[^\\/]+\\/\\d+)/)||[])[1];"
                    + "if(!base){var H=n(\"a.log-link\",l).first().attr(\"href\")||\"\";"
                    + "var M=H.match(/^(.*?\\/job\\/[^\\/]+\\/\\d+)\\//);if(M)base=M[1];}"
                    + "if(base){window.location.href=base+\"/ops-report/\";return;}})";

    private StageViewPatcher() {
    }

    @Initializer(after = InitMilestone.PLUGINS_STARTED)
    public static void apply() {
        try {
            Path expanded = Path.of(
                    Jenkins.get().getRootDir().getAbsolutePath(),
                    "plugins",
                    "pipeline-stage-view",
                    "jsmodules",
                    "stageview.js");
            if (Files.isRegularFile(expanded)) {
                patchFile(expanded);
            } else {
                LOGGER.warning("stageview.js not found: " + expanded);
            }
        } catch (Exception e) {
            LOGGER.log(Level.WARNING, "stageview Logs redirect patch skipped", e);
        }
    }

    private static void patchFile(Path file) throws IOException {
        String text = Files.readString(file, StandardCharsets.UTF_8);
        if (text.contains(MARKER_V2)) {
            return;
        }
        Path bak = file.resolveSibling("stageview.js.martech.bak");
        if (!Files.exists(bak)) {
            Files.copy(file, bak, StandardCopyOption.REPLACE_EXISTING);
        }
        String patched = replaceHandler(text);
        if (patched.equals(text)) {
            LOGGER.warning("stageview.js Logs handler pattern not found: " + file);
            return;
        }
        Files.writeString(file, patched, StandardCharsets.UTF_8);
        LOGGER.info("patched stageview Logs -> ops-report v2: " + file);
    }

    static String replaceHandler(String text) {
        // Prefer the stage-logs controller handler that contains Stage Logs show().
        int anchor = text.indexOf("apply(\"stage-logs\"");
        if (anchor < 0) {
            anchor = text.indexOf("Stage Logs");
        }
        if (anchor < 0) {
            return text;
        }
        int from = text.lastIndexOf("t.on(h,function(){", anchor + 1);
        if (from < 0) {
            // Stage Logs string may appear before t.on in some builds; search forward.
            from = text.indexOf("t.on(h,function(){", Math.max(0, anchor - 200));
        }
        if (from < 0) {
            return text;
        }
        int end = findHandlerEnd(text, from);
        if (end < 0) {
            return text;
        }
        return text.substring(0, from) + REDIRECT_ON + text.substring(end);
    }

    /** {@code t.on(h,function(){ ... })}  — return index after the closing {@code )}. */
    private static int findHandlerEnd(String text, int from) {
        // from points at 't' of t.on(...)
        int i = text.indexOf("function(){", from);
        if (i < 0) {
            return -1;
        }
        i = text.indexOf('{', i); // body start
        int depth = 0;
        for (; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    // function body closed; expect ')' closing .on(
                    int j = i + 1;
                    while (j < text.length() && Character.isWhitespace(text.charAt(j))) {
                        j++;
                    }
                    if (j < text.length() && text.charAt(j) == ')') {
                        return j + 1;
                    }
                    return -1;
                }
            }
        }
        return -1;
    }
}
