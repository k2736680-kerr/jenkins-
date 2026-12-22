package martech.ops;

import hudson.model.Action;
import hudson.model.Item;
import hudson.model.Job;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import jenkins.model.Jenkins;
import org.kohsuke.stapler.QueryParameter;
import org.kohsuke.stapler.StaplerRequest2;
import org.kohsuke.stapler.StaplerResponse2;
import org.kohsuke.stapler.interceptor.RequirePOST;

/**
 * 任务侧栏「运维」：测试环境 / 生产环境的查看日志、健康检查、重启，点按钮直接执行，不占构建参数。
 * 能构建本任务的人都能用；生产环境重启只有项目管理员（ProdRelease）或 admin，且要勾确认。
 * 目标机和 SSH 凭据同「配置文件」（ops-targets.json），远端执行内置的 ops.sh。
 */
public class OpsPanelAction implements Action {
    private static final List<String> OPS = Arrays.asList("logs", "health", "restart");
    private static final List<String> LINES = Arrays.asList("200", "500", "1000");

    private final transient Job<?, ?> job;
    private final transient ConfigFileAction cf;

    public OpsPanelAction(Job<?, ?> job) {
        this.job = job;
        this.cf = new ConfigFileAction(job);
    }

    public Job<?, ?> getJob() {
        return job;
    }

    @Override
    public String getIconFileName() {
        return canUse() && !getTargets().isEmpty() ? "symbol-terminal" : null;
    }

    @Override
    public String getDisplayName() {
        return "运维";
    }

    @Override
    public String getUrlName() {
        return "ops-panel";
    }

    public boolean canUse() {
        return job.hasPermission(Item.BUILD);
    }

    public boolean canProd() {
        return OpsPermissions.canProdRelease(Jenkins.getAuthentication2(), job);
    }

    public Map<String, Map<String, String>> getTargets() {
        return cf.getTargets();
    }

    public List<String> getLineChoices() {
        return LINES;
    }

    @RequirePOST
    public void doRun(StaplerRequest2 req, StaplerResponse2 rsp,
                      @QueryParameter("env") String env,
                      @QueryParameter("op") String op,
                      @QueryParameter("lines") String lines,
                      @QueryParameter("confirm") String confirm) throws Exception {
        job.checkPermission(Item.BUILD);
        Map<String, String> t = cf.target(env);
        if (!OPS.contains(op)) {
            throw new IllegalArgumentException("不认识的动作");
        }
        String n = LINES.contains(lines) ? lines : "200";
        String label = t.get("label") + "·" + ("logs".equals(op) ? "查看日志" : "health".equals(op) ? "健康检查" : "重启");
        String msg;
        String out = "";
        boolean ok = false;
        if ("prod".equals(env) && "restart".equals(op) && !canProd()) {
            msg = "生产环境重启只有项目管理员能做。";
        } else if ("restart".equals(op) && !"yes".equals(confirm)) {
            msg = "没有勾选确认，没有重启。";
        } else {
            String script;
            try (InputStream is = OpsPanelAction.class.getResourceAsStream("ops.sh")) {
                if (is == null) {
                    throw new IOException("插件里缺少 ops.sh");
                }
                script = new String(is.readAllBytes(), StandardCharsets.UTF_8);
            }
            String cmd = "bash -s -- '" + op + "' '" + t.get("project") + "' '" + t.get("stackDir") + "' '" + n
                    + "' '" + t.get("appLogDir") + "' 2>&1";
            ConfigFileAction.Result r = cf.ssh(t, script, cmd);
            out = r.out;
            ok = r.code == 0;
            msg = label + (ok ? " 完成。" : " 失败（退出码 " + r.code + "）。");
            if (!"logs".equals(op)) {
                cf.audit(env, label, "", "-", ok ? "ok" : "fail:" + r.code);
            }
        }
        req.setAttribute("env", env);
        req.setAttribute("ok", ok);
        req.setAttribute("message", msg);
        req.setAttribute("output", out);
        req.getView(this, "result.jelly").forward(req, rsp);
    }
}
