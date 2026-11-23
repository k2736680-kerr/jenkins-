package martech.ops;

import hudson.Extension;
import hudson.cli.CLICommand;
import hudson.model.Failure;
import hudson.model.ParameterDefinition;
import hudson.model.ParameterValue;
import hudson.model.StringParameterValue;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import jenkins.model.Jenkins;
import net.sf.json.JSONObject;
import org.jenkinsci.Symbol;
import org.kohsuke.stapler.DataBoundConstructor;
import org.kohsuke.stapler.StaplerRequest;
import org.kohsuke.stapler.StaplerRequest2;

public class OpsActionParameterDefinition extends ParameterDefinition {
    // 流水线 = 代码 CD；服务重启/配置 = 运维（需 TestRelease）
    // 「配置」一个入口：下面再选环境 + 导出或上传发布
    // 健康检查 = 只读运维；已下线：部署、日志查询
    private static final List<String> RELEASE = Arrays.asList("流水线", "服务重启", "配置");
    private static final List<String> READ = Arrays.asList("健康检查");


    @DataBoundConstructor
    public OpsActionParameterDefinition() {
        super("ACTION", "按账号权限显示可选动作");
    }

    public List<String> getChoices() {
        List<String> choices = new ArrayList<>();
        if (OpsPermissions.canRelease(Jenkins.getAuthentication2())) {
            choices.addAll(RELEASE);
        }
        choices.addAll(READ);
        return choices;
    }

    @Override
    public ParameterValue getDefaultParameterValue() {
        return new StringParameterValue(getName(), "流水线");
    }

    @Override
    public ParameterValue createValue(StaplerRequest2 req, JSONObject jo) {
        return fromSubmitted(jo.optString("value"));
    }

    @Override
    public ParameterValue createValue(StaplerRequest req, JSONObject jo) {
        return fromSubmitted(jo.optString("value"));
    }

    @Override
    public ParameterValue createValue(StaplerRequest2 req) {
        return fromSubmitted(req.getParameter(getName()));
    }

    @Override
    public ParameterValue createValue(StaplerRequest req) {
        return fromSubmitted(req.getParameter(getName()));
    }

    @Override
    public ParameterValue createValue(CLICommand command, String value) throws IOException, InterruptedException {
        return fromSubmitted(value);
    }

    private ParameterValue fromSubmitted(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (!RELEASE.contains(value) && !READ.contains(value)) {
            throw new Failure("只允许选择固定动作");
        }
        if (RELEASE.contains(value) && !OpsPermissions.canRelease(Jenkins.getAuthentication2())) {
            throw new Failure("没有测试环境发布权限");
        }
        return new StringParameterValue(getName(), value);
    }

    @Extension
    @Symbol("opsAction")
    public static class DescriptorImpl extends ParameterDescriptor {
        public DescriptorImpl() {
            super(OpsActionParameterDefinition.class);
        }

        @Override
        public String getDisplayName() {
            return "动作";
        }

        @Override
        public String getValuePage() {
            return "/martech/ops/OpsActionParameterDefinition/index.jelly";
        }
    }
}
