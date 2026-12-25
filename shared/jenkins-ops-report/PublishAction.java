package martech.ops;

import com.cloudbees.jenkins.plugins.sshcredentials.SSHUserPrivateKey;
import com.cloudbees.plugins.credentials.CredentialsProvider;
import com.cloudbees.plugins.credentials.common.StandardUsernamePasswordCredentials;
import hudson.model.Action;
import hudson.model.BooleanParameterValue;
import hudson.model.Cause;
import hudson.model.CauseAction;
import hudson.model.Item;
import hudson.model.Job;
import hudson.model.ParameterDefinition;
import hudson.model.ParameterValue;
import hudson.model.ParametersAction;
import hudson.model.ParametersDefinitionProperty;
import hudson.model.StringParameterValue;
import hudson.model.TextParameterValue;
import hudson.security.ACL;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import jenkins.model.Jenkins;
import jenkins.model.ParameterizedJobMixIn;
import net.sf.json.JSONObject;
import org.kohsuke.stapler.HttpResponse;
import org.kohsuke.stapler.HttpResponses;
import org.kohsuke.stapler.QueryParameter;
import org.kohsuke.stapler.StaplerRequest2;
import org.kohsuke.stapler.StaplerResponse2;
import org.kohsuke.stapler.interceptor.RequirePOST;
import org.kohsuke.stapler.verb.GET;

/**
 * 真正的发布表单（环境 → 分支 → 发布）。
 * 侧栏不单独占一行：原生「发布」链接仍走 /build，由 PublishRedirectFilter 转到本页。
 * 测试环境可选任意非主分支；生产环境分支锁死主分支，流程是先部署测试环境、再发布审批、最后部署生产环境。
 */
public class PublishAction implements Action {
    private static final Pattern SAFE_BRANCH = Pattern.compile("^[A-Za-z0-9._/-]+$");
    private static final Pattern REF_LINE = Pattern.compile("^[0-9a-f]+\\s+refs/heads/(.+)$");

    private final transient Job<?, ?> job;

    public PublishAction(Job<?, ?> job) {
        this.job = job;
    }

    public Job<?, ?> getJob() {
        return job;
    }

    @Override
    public String getIconFileName() {
        // 不在侧栏再挂一个「发布」，避免和原生入口重复
        return null;
    }

    @Override
    public String getDisplayName() {
        return "发布";
    }

    @Override
    public String getUrlName() {
        return "publish";
    }

    public boolean canPublish() {
        return job.hasPermission(Item.BUILD);
    }

    public boolean canProd() {
        return OpsPermissions.canProdRelease(Jenkins.getAuthentication2(), job);
    }

    /** 高级选项（强制重新构建 / 只发备用服 / 演练）只给管理员和项目管理员。 */
    public boolean canAdvanced() {
        return canProd();
    }

    /** 任务上实际定义了哪些高级选项参数，页面按这个决定显示什么。 */
    public Map<String, String> getAdvancedParams() {
        Map<String, String> out = new LinkedHashMap<>();
        ParametersDefinitionProperty pdp = job.getProperty(ParametersDefinitionProperty.class);
        if (pdp == null) {
            return out;
        }
        for (ParameterDefinition def : pdp.getParameterDefinitions()) {
            String name = def.getName();
            if ("FORCE_BUILD".equals(name)) {
                out.put("forceBuild", "强制重新构建镜像（同一 Commit 也重新打包）");
            } else if ("BACKUP_ONLY".equals(name)) {
                out.put("backupOnly", "只发备用服（不动测试环境和生产环境）");
            } else if ("DRY_RUN".equals(name)) {
                out.put("dryRun", "演练（只检出、检查配置和 SSH，不构建、不部署、不审批）");
            }
        }
        return out;
    }

    private static boolean isTrue(String v) {
        return v != null && ("true".equalsIgnoreCase(v.trim()) || "on".equalsIgnoreCase(v.trim()));
    }

    public Map<String, String> getPublishMeta() {
        Map<String, String> out = new LinkedHashMap<>();
        out.put("repo", "");
        out.put("credentialsId", "");
        out.put("testBranch", "test");
        out.put("prodBranch", "main");
        out.put("enableProd", "true");
        out.put("enableTest", "true");
        File f = new File(job.getRootDir(), "ops-targets.json");
        if (!f.isFile()) {
            return out;
        }
        try {
            JSONObject root = JSONObject.fromObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            JSONObject envs = root.optJSONObject("envs");
            JSONObject testEnv = (envs != null && !envs.isNullObject()) ? envs.optJSONObject("test") : null;
            JSONObject prodEnv = (envs != null && !envs.isNullObject()) ? envs.optJSONObject("prod") : null;
            boolean hasTestEnv = testEnv != null && !testEnv.isNullObject();
            boolean hasProdEnv = prodEnv != null && !prodEnv.isNullObject();
            JSONObject p = root.optJSONObject("publish");
            if (p != null && !p.isNullObject()) {
                out.put("repo", p.optString("repo", ""));
                out.put("credentialsId", p.optString("credentialsId", ""));
                out.put("testBranch", p.optString("testBranch", "test"));
                out.put("prodBranch", p.optString("prodBranch", "main"));
                out.put("enableProd", Boolean.toString(p.optBoolean("enableProd", true)));
                if (p.has("enableTest")) {
                    out.put("enableTest", Boolean.toString(p.optBoolean("enableTest", true)));
                } else if (hasProdEnv && !hasTestEnv) {
                    out.put("enableTest", "false");
                }
            } else if (hasProdEnv && !hasTestEnv) {
                out.put("enableTest", "false");
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public boolean isEnableProd() {
        return !"false".equalsIgnoreCase(getPublishMeta().get("enableProd"));
    }

    public boolean isEnableTest() {
        return !"false".equalsIgnoreCase(getPublishMeta().get("enableTest"));
    }

    public String getProdBranch() {
        return getPublishMeta().get("prodBranch");
    }

    public String getTestBranch() {
        return getPublishMeta().get("testBranch");
    }

    public List<String> getTestBranches() {
        List<String> all = listRemoteBranches();
        String prod = getProdBranch();
        List<String> out = new ArrayList<>();
        for (String b : all) {
            if (!b.equals(prod)) {
                out.add(b);
            }
        }
        if (out.isEmpty()) {
            String tb = getTestBranch();
            if (!tb.equals(prod)) {
                out.add(tb);
            }
        }
        return out;
    }

    @GET
    public HttpResponse doBranches(@QueryParameter("env") String env) {
        job.checkPermission(Item.BUILD);
        String e = env == null ? (isEnableTest() ? "test" : "prod") : env.trim();
        List<String> branches;
        if ("prod".equals(e) || !isEnableTest()) {
            branches = Collections.singletonList(getProdBranch());
        } else {
            branches = getTestBranches();
        }
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < branches.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append('"').append(branches.get(i).replace("\\", "\\\\").replace("\"", "\\\"")).append('"');
        }
        sb.append(']');
        return HttpResponses.text(sb.toString());
    }

    @RequirePOST
    public void doRun(StaplerRequest2 req, StaplerResponse2 rsp,
                      @QueryParameter("env") String env,
                      @QueryParameter("branch") String branch,
                      @QueryParameter("releaseNote") String releaseNote,
                      @QueryParameter("forceBuild") String forceBuild,
                      @QueryParameter("backupOnly") String backupOnly,
                      @QueryParameter("dryRun") String dryRun) throws Exception {
        job.checkPermission(Item.BUILD);
        String e = env == null ? "" : env.trim();
        if (e.isEmpty() && !isEnableTest() && isEnableProd()) {
            e = "prod";
        }
        if (!"test".equals(e) && !"prod".equals(e)) {
            throw new IllegalArgumentException(isEnableTest() ? "请选择测试环境或生产环境" : "此项目仅支持生产环境");
        }
        if ("test".equals(e) && !isEnableTest()) {
            throw new IllegalArgumentException("此项目仅配置生产环境，不能选择测试环境");
        }
        String normalizedNote = "";
        if ("prod".equals(e)) {
            if (!isEnableProd()) {
                throw new IllegalArgumentException("这个项目还没开生产环境");
            }
            if (!isValidReleaseNote(releaseNote)) {
                throw new IllegalArgumentException("生产环境发布必须填写有效的「发布说明」（不得为空或仅包含空白字符）");
            }
            normalizedNote = releaseNote.trim();
            // 项目用户也可发起生产发布（先部署测试环境）；卡点仍是流水线里的发布审批（全局 admin / ProdRelease）
            branch = getProdBranch();
        } else {
            if (branch == null || branch.trim().isEmpty()) {
                throw new IllegalArgumentException("请选择分支");
            }
            branch = branch.trim();
            if (branch.equals(getProdBranch())) {
                throw new IllegalArgumentException("测试环境不能选主分支 " + getProdBranch());
            }
            if (!SAFE_BRANCH.matcher(branch).matches() || branch.contains("..")) {
                throw new IllegalArgumentException("分支名不合法");
            }
        }

        if (!(job instanceof ParameterizedJobMixIn.ParameterizedJob)) {
            throw new IllegalStateException("任务不支持带参数构建");
        }

        // 高级选项：只有管理员 / 项目管理员（ProdRelease）能用，且任务必须定义了对应参数
        Map<String, Boolean> advanced = new LinkedHashMap<>();
        advanced.put("FORCE_BUILD", isTrue(forceBuild));
        advanced.put("BACKUP_ONLY", isTrue(backupOnly));
        advanced.put("DRY_RUN", isTrue(dryRun));
        boolean wantAdvanced = advanced.containsValue(Boolean.TRUE);
        if (wantAdvanced && !canAdvanced()) {
            throw new IllegalArgumentException("高级选项只有管理员或项目管理员可以使用");
        }

        List<ParameterValue> values = new ArrayList<>();
        values.add(new StringParameterValue("ENV", e));
        values.add(new StringParameterValue("BRANCH", branch));
        values.add(new TextParameterValue("RELEASE_NOTE", normalizedNote));
        // 保留任务上已有的其它参数默认值（如 FORCE_BUILD=false）
        ParametersDefinitionProperty pdp = job.getProperty(ParametersDefinitionProperty.class);
        if (pdp != null) {
            for (ParameterDefinition def : pdp.getParameterDefinitions()) {
                String name = def.getName();
                if ("ENV".equals(name) || "BRANCH".equals(name) || "RELEASE_NOTE".equals(name)) {
                    continue;
                }
                if (advanced.containsKey(name)) {
                    values.add(new BooleanParameterValue(name, advanced.get(name)));
                    continue;
                }
                ParameterValue dv = def.getDefaultParameterValue();
                if (dv != null) {
                    values.add(dv);
                }
            }
        }

        ((ParameterizedJobMixIn.ParameterizedJob<?, ?>) job).scheduleBuild2(
                0,
                new CauseAction(new Cause.UserIdCause()),
                new ParametersAction(values));
        rsp.sendRedirect2(job.getAbsoluteUrl());
    }

    static boolean isValidReleaseNote(String raw) {
        if (raw == null) {
            return false;
        }
        String stripped = raw.replace('\u3000', ' ').trim();
        return !stripped.isEmpty();
    }

    /** 集中审计目录里本任务的文件（任务目录被清理后仍在）。文件名规则与共享库 prodApprovalGate 一致。 */
    static File centralAuditFile(Job<?, ?> job) {
        String dir = System.getenv("CD_AUDIT_DIR");
        if (dir == null || dir.trim().isEmpty()) {
            dir = new File(Jenkins.get().getRootDir(), "audit/prod-release").getPath();
        }
        String name = job.getFullName().replaceAll("[^0-9A-Za-z._-]", "_");
        return new File(dir, name + ".jsonl");
    }

    /** 读取最近 20 次生产发布审计记录（按构建号合并为一行，倒序展示）。优先读集中审计目录，没有再读任务目录。 */
    public List<Map<String, String>> getProdAuditRows() {
        File f = centralAuditFile(job);
        if (!f.isFile()) {
            f = new File(job.getRootDir(), "prod-release-audit.jsonl");
        }
        if (!f.isFile()) {
            return Collections.emptyList();
        }
        Map<String, Map<String, String>> byBuild = new LinkedHashMap<>();
        try {
            List<String> lines = Files.readAllLines(f.toPath(), StandardCharsets.UTF_8);
            for (String raw : lines) {
                String line = raw.trim();
                if (line.isEmpty()) {
                    continue;
                }
                try {
                    JSONObject o = JSONObject.fromObject(line);
                    String build = o.optString("buildNumber", "").trim();
                    String key = build.isEmpty() ? ("row-" + byBuild.size() + "-" + o.optString("timestamp", "")) : build;
                    Map<String, String> row = byBuild.get(key);
                    if (row == null) {
                        row = new LinkedHashMap<>();
                        row.put("build", build);
                        row.put("buildUrl", "");
                        row.put("time", "");
                        row.put("timeShort", "");
                        row.put("branch", "");
                        row.put("version", "");
                        row.put("requester", "");
                        row.put("note", "");
                        row.put("notePreview", "");
                        row.put("noteLong", "false");
                        row.put("approvalStatus", "");
                        row.put("approvalLabel", "");
                        row.put("approvalColor", "#666");
                        row.put("approvalBg", "#f1f3f5");
                        row.put("approver", "");
                        row.put("approvedAt", "");
                        row.put("approvedAtShort", "");
                        row.put("result", "");
                        row.put("resultLabel", "");
                        row.put("resultColor", "#666");
                        row.put("resultBg", "#f1f3f5");
                        row.put("reason", "");
                        row.put("waitText", "");
                    }
                    // 把最新写入的构建移到末尾，后面再反转实现倒序
                    byBuild.remove(key);
                    byBuild.put(key, row);

                    String ts = o.optString("timestamp", "").trim();
                    if (!ts.isEmpty()) {
                        row.put("time", ts);
                        row.put("timeShort", shortTime(ts));
                    }
                    putIfNonEmpty(row, "buildUrl", o.optString("buildUrl", ""));
                    putIfNonEmpty(row, "branch", o.optString("branch", ""));
                    putIfNonEmpty(row, "version", o.optString("version", ""));
                    putIfNonEmpty(row, "requester", o.optString("requesterName", ""));
                    putIfNonEmpty(row, "approver", o.optString("approverName", ""));
                    String appAt = o.optString("approvedAt", "").trim();
                    if (!appAt.isEmpty()) {
                        row.put("approvedAt", appAt);
                        row.put("approvedAtShort", shortTime(appAt));
                    }
                    putIfNonEmpty(row, "reason", o.optString("reason", ""));
                    String waitSec = o.optString("approvalWaitSec", "").trim();
                    if (!waitSec.isEmpty()) {
                        row.put("waitText", formatWait(waitSec));
                    }

                    String note = o.optString("releaseNote", "").replace('\u3000', ' ').trim();
                    if (!note.isEmpty()) {
                        row.put("note", note);
                        String single = note.replaceAll("\\s+", " ");
                        if (single.length() > 48) {
                            row.put("notePreview", single.substring(0, 48) + "…");
                            row.put("noteLong", "true");
                        } else {
                            row.put("notePreview", single);
                            row.put("noteLong", note.contains("\n") ? "true" : "false");
                        }
                    }

                    String st = o.optString("approvalStatus", "").trim();
                    String ev = o.optString("event", "").trim();
                    if (!st.isEmpty()) {
                        row.put("approvalStatus", st);
                    } else if (!ev.isEmpty() && !"RESULT".equals(ev)) {
                        row.put("approvalStatus", ev);
                    }
                    String res = o.optString("deployResult", "").trim();
                    if (!res.isEmpty()) {
                        row.put("result", res);
                    }
                } catch (Exception ignored) {
                }
            }
        } catch (Exception ignored) {
        }

        List<Map<String, String>> list = new ArrayList<>(byBuild.values());
        Collections.reverse(list);
        if (list.size() > 20) {
            list = list.subList(0, 20);
        }
        for (Map<String, String> row : list) {
            applyApprovalBadge(row);
            applyResultBadge(row);
            if (row.get("notePreview").isEmpty()) {
                row.put("notePreview", row.get("reason").isEmpty() ? "—" : row.get("reason"));
            }
        }
        return list;
    }

    private static String formatWait(String sec) {
        try {
            long s = Long.parseLong(sec.trim());
            if (s < 60) {
                return s + " 秒";
            }
            long m = s / 60;
            if (m < 60) {
                return m + " 分 " + (s % 60) + " 秒";
            }
            return (m / 60) + " 小时 " + (m % 60) + " 分";
        } catch (NumberFormatException ignored) {
            return "";
        }
    }

    private static void putIfNonEmpty(Map<String, String> map, String key, String val) {
        if (val != null) {
            String t = val.trim();
            if (!t.isEmpty()) {
                map.put(key, t);
            }
        }
    }

    private static String shortTime(String ts) {
        // "2026-12-19 14:29:28" -> "12-19 14:29"
        if (ts != null && ts.length() >= 16 && ts.charAt(4) == '-') {
            return ts.substring(5, 16);
        }
        return ts == null ? "" : ts;
    }

    private static void applyApprovalBadge(Map<String, String> row) {
        String st = row.get("approvalStatus");
        if ("APPROVED".equals(st)) {
            row.put("approvalLabel", "已通过");
            row.put("approvalColor", "#0b6b3a");
            row.put("approvalBg", "#e6f4ea");
        } else if ("PENDING".equals(st)) {
            row.put("approvalLabel", "待审批");
            row.put("approvalColor", "#8a5a00");
            row.put("approvalBg", "#fef7e0");
        } else if ("REJECTED".equals(st)) {
            row.put("approvalLabel", "已拒绝");
            row.put("approvalColor", "#b42318");
            row.put("approvalBg", "#fee4e2");
        } else if ("CANCELLED".equals(st)) {
            row.put("approvalLabel", "已取消");
            row.put("approvalColor", "#475467");
            row.put("approvalBg", "#f2f4f7");
        } else if ("TIMEOUT".equals(st)) {
            row.put("approvalLabel", "已超时");
            row.put("approvalColor", "#b54708");
            row.put("approvalBg", "#ffead5");
        } else if (st.startsWith("BLOCKED")) {
            row.put("approvalLabel", "已拦截");
            row.put("approvalColor", "#b42318");
            row.put("approvalBg", "#fee4e2");
        } else {
            row.put("approvalLabel", st.isEmpty() ? "—" : st);
        }
    }

    private static void applyResultBadge(Map<String, String> row) {
        String res = row.get("result");
        if ("SUCCESS".equals(res)) {
            row.put("resultLabel", "成功");
            row.put("resultColor", "#0b6b3a");
            row.put("resultBg", "#e6f4ea");
        } else if ("FAILURE".equals(res)) {
            row.put("resultLabel", "失败");
            row.put("resultColor", "#b42318");
            row.put("resultBg", "#fee4e2");
        } else if ("ABORTED".equals(res)) {
            row.put("resultLabel", "已取消");
            row.put("resultColor", "#b54708");
            row.put("resultBg", "#ffead5");
        } else if ("NOT_DEPLOYED".equals(res)) {
            row.put("resultLabel", "未部署");
            row.put("resultColor", "#495057");
            row.put("resultBg", "#f1f3f5");
        } else if ("PENDING".equals(res)) {
            row.put("resultLabel", "部署中");
            row.put("resultColor", "#175cd3");
            row.put("resultBg", "#eff8ff");
        } else {
            row.put("resultLabel", res.isEmpty() ? "—" : res);
        }
    }

    private List<String> listRemoteBranches() {
        Map<String, String> meta = getPublishMeta();
        String repo = meta.get("repo");
        String credId = meta.get("credentialsId");
        if (repo == null || repo.isEmpty()) {
            return Collections.emptyList();
        }
        try {
            return gitLsRemote(repo, credId);
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    private List<String> gitLsRemote(String repo, String credId) throws Exception {
        File dir = new File(AppLogsFetcher.opsDir(), "publish");
        dir.mkdirs();
        List<String> cmd = new ArrayList<>();
        Map<String, String> env = new LinkedHashMap<>(System.getenv());
        File key = null;
        File askpass = null;
        try {
            SSHUserPrivateKey ssh = findSsh(credId);
            StandardUsernamePasswordCredentials up = ssh == null ? findUserPass(credId) : null;
            String url = repo;
            if (ssh != null && !ssh.getPrivateKeys().isEmpty()) {
                key = File.createTempFile("pubkey", "", dir);
                Files.setPosixFilePermissions(key.toPath(), PosixFilePermissions.fromString("rw-------"));
                Files.write(key.toPath(), (ssh.getPrivateKeys().get(0).trim() + "\n").getBytes(StandardCharsets.UTF_8));
                env.put("GIT_SSH_COMMAND",
                        "ssh -i " + key.getAbsolutePath()
                                + " -o IdentitiesOnly=yes -o BatchMode=yes -o StrictHostKeyChecking=accept-new");
            } else if (up != null) {
                // https://user:token@host/...
                String user = up.getUsername();
                String pass = up.getPassword() == null ? "" : up.getPassword().getPlainText();
                if (url.startsWith("https://") && !url.contains("@")) {
                    url = "https://" + urlEncode(user) + ":" + urlEncode(pass) + "@" + url.substring("https://".length());
                }
            }
            Collections.addAll(cmd, "git", "ls-remote", "--heads", url);
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.environment().clear();
            pb.environment().putAll(env);
            pb.redirectErrorStream(true);
            Process p = pb.start();
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            try (InputStream is = p.getInputStream()) {
                is.transferTo(buf);
            }
            if (!p.waitFor(45, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return Collections.emptyList();
            }
            if (p.exitValue() != 0) {
                return Collections.emptyList();
            }
            List<String> out = new ArrayList<>();
            for (String line : buf.toString(StandardCharsets.UTF_8).split("\n")) {
                Matcher m = REF_LINE.matcher(line.trim());
                if (m.matches()) {
                    out.add(m.group(1));
                }
            }
            Collections.sort(out);
            return out;
        } finally {
            if (key != null) {
                Files.deleteIfExists(key.toPath());
            }
            if (askpass != null) {
                Files.deleteIfExists(askpass.toPath());
            }
        }
    }

    private SSHUserPrivateKey findSsh(String credId) {
        if (credId == null || credId.isEmpty()) {
            return null;
        }
        for (SSHUserPrivateKey c : CredentialsProvider.lookupCredentialsInItem(
                SSHUserPrivateKey.class, job, ACL.SYSTEM2, Collections.emptyList())) {
            if (credId.equals(c.getId())) {
                return c;
            }
        }
        return null;
    }

    private StandardUsernamePasswordCredentials findUserPass(String credId) {
        if (credId == null || credId.isEmpty()) {
            return null;
        }
        for (StandardUsernamePasswordCredentials c : CredentialsProvider.lookupCredentialsInItem(
                StandardUsernamePasswordCredentials.class, job, ACL.SYSTEM2, Collections.emptyList())) {
            if (credId.equals(c.getId())) {
                return c;
            }
        }
        return null;
    }

    private static String urlEncode(String s) {
        try {
            return java.net.URLEncoder.encode(s, StandardCharsets.UTF_8.name()).replace("+", "%20");
        } catch (Exception e) {
            return s;
        }
    }
}
