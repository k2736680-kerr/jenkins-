package martech.ops;

import hudson.model.Action;
import hudson.model.Item;
import hudson.model.Job;
import java.io.IOException;
import org.kohsuke.stapler.QueryParameter;
import org.kohsuke.stapler.StaplerRequest2;
import org.kohsuke.stapler.StaplerResponse2;

/**
 * Job sidebar: live tail of test-env app logs (100/500), no pipeline run required.
 */
public class LiveLogsAction implements Action {
    private final Job<?, ?> job;

    public LiveLogsAction(Job<?, ?> job) {
        this.job = job;
    }

    public Job<?, ?> getJob() {
        return job;
    }

    @Override
    public String getIconFileName() {
        return "symbol-terminal";
    }

    @Override
    public String getDisplayName() {
        return "实时日志";
    }

    @Override
    public String getUrlName() {
        return "live-logs";
    }

    /** GET /job/.../live-logs/tail?lines=100 */
    public void doTail(StaplerRequest2 req, StaplerResponse2 rsp, @QueryParameter("lines") String lines)
            throws IOException {
        job.checkPermission(Item.READ);
        rsp.setStatus(200);
        rsp.setContentType("text/plain;charset=UTF-8");
        rsp.setHeader("Cache-Control", "no-store");
        try {
            rsp.getWriter().write(AppLogsFetcher.fetch(parseLines(lines)));
        } catch (Exception e) {
            rsp.getWriter().write("拉取失败: " + e.getClass().getSimpleName() + ": " + e.getMessage() + "\n");
        }
    }

    static int parseLines(String lines) {
        if ("500".equals(lines)) {
            return 500;
        }
        return 100;
    }
}
