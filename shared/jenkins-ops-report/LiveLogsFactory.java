package martech.ops;

import hudson.Extension;
import hudson.model.Action;
import hudson.model.Job;
import java.util.Collection;
import java.util.Collections;
import jenkins.model.TransientActionFactory;

@Extension
public class LiveLogsFactory extends TransientActionFactory<Job> {
    @Override
    public Class<Job> type() {
        return Job.class;
    }

    @Override
    public Collection<? extends Action> createFor(Job target) {
        // 2026-12-02 起由「运维」页面统一提供查看日志，这里不再挂（martech 以前的「实时日志」）。
        if (target != null) {
            return Collections.emptyList();
        }
        String name = target.getName();
        if (name == null) {
            return Collections.emptyList();
        }
        if (!name.contains("martechmng-be")) {
            return Collections.emptyList();
        }
        return Collections.singletonList(new LiveLogsAction(target));
    }
}
