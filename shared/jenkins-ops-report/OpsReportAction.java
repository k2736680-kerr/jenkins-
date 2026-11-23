package martech.ops;

import hudson.model.Action;
import hudson.model.Item;
import hudson.model.ParameterValue;
import hudson.model.ParametersAction;
import hudson.model.Run;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.kohsuke.stapler.QueryParameter;
import org.kohsuke.stapler.StaplerRequest2;
import org.kohsuke.stapler.StaplerResponse2;

public class OpsReportAction implements Action {
    private static final Pattern TIMESTAMP = Pattern.compile(
            "(\\d{4})-(\\d{2})-(\\d{2})T(\\d{2}):(\\d{2}):(\\d{2})(?:\\.\\d+)?Z?");
    private static final DateTimeFormatter SHOWN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final transient Run<?, ?> run;
    private final String title;

    public OpsReportAction(Run<?, ?> run, String title) {
        this.run = run;
        this.title = title;
    }

    @Override
    public String getIconFileName() {
        return "symbol-document-text";
    }

    @Override
    public String getDisplayName() {
        return title;
    }

    @Override
    public String getUrlName() {
        return "ops-report";
    }

    public Run<?, ?> getRun() {
        return run;
    }

    public String getTitle() {
        return title;
    }

    /** 日志查询页启用实时拉取；其它结果页只展示归档快照。 */
    public boolean isLiveLog() {
        return "日志查询".equals(title);
    }

    public int getDefaultLines() {
        try {
            ParametersAction pa = run.getAction(ParametersAction.class);
            if (pa != null) {
                ParameterValue pv = pa.getParameter("LINES");
                if (pv != null && "500".equals(String.valueOf(pv.getValue()))) {
                    return 500;
                }
            }
        } catch (Exception ignored) {
        }
        return 100;
    }

    public String getBody() {
        try {
            File ops = new File(run.getRootDir(), "archive/ops-output.txt");
            String raw;
            if (ops.isFile()) {
                raw = Files.readString(ops.toPath(), StandardCharsets.UTF_8);
            } else if (isLiveLog()) {
                // Prefer a fast placeholder; browser will poll /tail immediately.
                return "(正在拉取最新日志…)\n";
            } else {
                raw = readConsoleLog();
            }
            if (raw == null || raw.isBlank()) {
                return "(没有可读日志。请打开左侧 Console Output。)\n";
            }
            String body = sanitizeLog(raw).trim();
            return body.isEmpty() ? "(没有可读日志。请打开左侧 Console Output。)\n" : body;
        } catch (Exception e) {
            return "读取日志失败: " + e.getClass().getSimpleName() + ": " + e.getMessage()
                    + "\n请打开左侧 Console Output。\n";
        }
    }

    /** Live tail for 日志查询 builds — same SSH path as job「实时日志」. */
    public void doTail(StaplerRequest2 req, StaplerResponse2 rsp, @QueryParameter("lines") String lines)
            throws IOException {
        run.checkPermission(Item.READ);
        rsp.setStatus(200);
        rsp.setContentType("text/plain;charset=UTF-8");
        rsp.setHeader("Cache-Control", "no-store");
        try {
            if (!isLiveLog()) {
                rsp.getWriter().write(getBody());
                return;
            }
            rsp.getWriter().write(AppLogsFetcher.fetch(LiveLogsAction.parseLines(lines)));
        } catch (Exception e) {
            rsp.getWriter().write("拉取失败: " + e.getClass().getSimpleName() + ": " + e.getMessage() + "\n");
        }
    }

    static String sanitizeLog(String raw) {
        raw = Pattern.compile("\\u001B\\[8mha:////.*?\\u001B\\[0m", Pattern.DOTALL)
                .matcher(raw)
                .replaceAll("");
        raw = raw.replaceAll("\\u001B\\[[0-9;]*[A-Za-z]", "");
        Matcher matcher = TIMESTAMP.matcher(raw);
        StringBuffer out = new StringBuffer();
        while (matcher.find()) {
            LocalDateTime utc = LocalDateTime.of(
                    Integer.parseInt(matcher.group(1)),
                    Integer.parseInt(matcher.group(2)),
                    Integer.parseInt(matcher.group(3)),
                    Integer.parseInt(matcher.group(4)),
                    Integer.parseInt(matcher.group(5)),
                    Integer.parseInt(matcher.group(6)));
            String shown = utc.atZone(ZoneOffset.UTC).withZoneSameInstant(ZoneId.of("Asia/Shanghai")).format(SHOWN);
            matcher.appendReplacement(out, Matcher.quoteReplacement(shown));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private String readConsoleLog() throws Exception {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        run.getLogText().writeLogTo(0, bos);
        String fromText = bos.toString(StandardCharsets.UTF_8);
        if (fromText != null && !fromText.isBlank()) {
            return fromText;
        }
        return String.join("\n", run.getLog(8000));
    }
}
