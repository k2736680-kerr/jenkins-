package martech.ops;

import hudson.model.Action;
import hudson.model.Job;
import java.util.Collection;
import java.util.Collections;
import jenkins.model.TransientActionFactory;

/** 所有任务挂「配置文件」；没有权限或没有 ops-targets.json 时图标不显示。 */
public class ConfigFileFactory extends TransientActionFactory<Job> {
    @Override
    public Class<Job> type() {
        return Job.class;
    }

    @Override
    public Collection<? extends Action> createFor(Job target) {
        return Collections.singletonList(new ConfigFileAction(target));
    }
}
