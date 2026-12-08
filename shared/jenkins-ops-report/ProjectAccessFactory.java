package martech.ops;

import hudson.Extension;
import hudson.model.Action;
import hudson.model.Job;
import java.util.Collection;
import java.util.Collections;
import jenkins.model.TransientActionFactory;

@Extension
public class ProjectAccessFactory extends TransientActionFactory<Job> {
    @Override
    public Class<Job> type() {
        return Job.class;
    }

    @Override
    public Collection<? extends Action> createFor(Job target) {
        // 2026-12-08：不再挂「项目成员」。加人走 Role Strategy（管理 Jenkins → 角色）。
        return Collections.emptyList();
    }
}
