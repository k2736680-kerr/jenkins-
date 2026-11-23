package martech.ops;

import hudson.Extension;
import hudson.model.Action;
import hudson.model.Run;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collection;
import java.util.Collections;
import jenkins.model.TransientActionFactory;

@Extension
public class OpsReportFactory extends TransientActionFactory<Run> {
    @Override
    public Class<Run> type() {
        return Run.class;
    }

    @Override
    public Collection<? extends Action> createFor(Run target) {
        File report = new File(target.getRootDir(), "archive/ops-output.txt");
        if (report.isFile()) {
            String title = "结果";
            File titleFile = new File(target.getRootDir(), "archive/ops-title.txt");
            try {
                if (titleFile.isFile()) {
                    title = Files.readString(titleFile.toPath(), StandardCharsets.UTF_8).trim();
                }
            } catch (Exception ignored) {
            }
            if (title.isEmpty()) {
                title = "结果";
            }
            return Collections.singletonList(new OpsReportAction(target, title));
        }
        // Pipeline / deploy builds: still expose a left-nav 日志 page with console text.
        return Collections.singletonList(new OpsReportAction(target, "日志"));
    }
}
