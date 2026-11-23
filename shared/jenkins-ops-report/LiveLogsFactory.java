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
        // Only attach to the martech CI job (and any job that already uses ops actions).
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
