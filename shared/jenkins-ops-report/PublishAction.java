package martech.ops;

import com.cloudbees.jenkins.plugins.sshcredentials.SSHUserPrivateKey;
import com.cloudbees.plugins.credentials.CredentialsProvider;
import com.cloudbees.plugins.credentials.common.StandardUsernamePasswordCredentials;
import hudson.model.Action;
import hudson.model.Cause;
import hudson.model.CauseAction;
import hudson.model.Item;
import hudson.model.Job;
import hudson.model.ParameterDefinition;
import hudson.model.ParameterValue;
import hudson.model.ParametersAction;
import hudson.model.ParametersDefinitionProperty;
import hudson.model.StringParameterValue;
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
 * 测服可选任意非主分支；正式服分支锁死主分支，流程仍是先测后正。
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

    public Map<String, String> getPublishMeta() {
        Map<String, String> out = new LinkedHashMap<>();
        out.put("repo", "");
        out.put("credentialsId", "");
        out.put("testBranch", "test");
        out.put("prodBranch", "main");
        out.put("enableProd", "true");
        File f = new File(job.getRootDir(), "ops-targets.json");
        if (!f.isFile()) {
            return out;
        }
        try {
            JSONObject root = JSONObject.fromObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            JSONObject p = root.optJSONObject("publish");
            if (p == null || p.isNullObject()) {
                return out;
            }
            out.put("repo", p.optString("repo", ""));
            out.put("credentialsId", p.optString("credentialsId", ""));
            out.put("testBranch", p.optString("testBranch", "test"));
            out.put("prodBranch", p.optString("prodBranch", "main"));
            out.put("enableProd", Boolean.toString(p.optBoolean("enableProd", true)));
        } catch (Exception ignored) {
        }
        return out;
    }

    public boolean isEnableProd() {
        return !"false".equalsIgnoreCase(getPublishMeta().get("enableProd"));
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
        String e = env == null ? "test" : env.trim();
        List<String> branches;
        if ("prod".equals(e)) {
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
                      @QueryParameter("branch") String branch) throws Exception {
        job.checkPermission(Item.BUILD);
        String e = env == null ? "" : env.trim();
        if (!"test".equals(e) && !"prod".equals(e)) {
            throw new IllegalArgumentException("请选择测试服或正式服");
        }
        if ("prod".equals(e)) {
            if (!isEnableProd()) {
                throw new IllegalArgumentException("这个项目还没开正式服");
            }
            // 项目用户也可发起正式轨道（先测后正）；卡点仍是流水线里的「发布正式服」（ProdRelease）
            branch = getProdBranch();
        } else {
            if (branch == null || branch.trim().isEmpty()) {
                throw new IllegalArgumentException("请选择分支");
            }
            branch = branch.trim();
            if (branch.equals(getProdBranch())) {
                throw new IllegalArgumentException("测试服不能选主分支 " + getProdBranch());
            }
            if (!SAFE_BRANCH.matcher(branch).matches() || branch.contains("..")) {
                throw new IllegalArgumentException("分支名不合法");
            }
        }

        if (!(job instanceof ParameterizedJobMixIn.ParameterizedJob)) {
            throw new IllegalStateException("任务不支持带参数构建");
        }

        List<ParameterValue> values = new ArrayList<>();
        values.add(new StringParameterValue("ENV", e));
        values.add(new StringParameterValue("BRANCH", branch));
        // 保留任务上已有的其它参数默认值（如 FORCE_BUILD=false）
        ParametersDefinitionProperty pdp = job.getProperty(ParametersDefinitionProperty.class);
        if (pdp != null) {
            for (ParameterDefinition def : pdp.getParameterDefinitions()) {
                String name = def.getName();
                if ("ENV".equals(name) || "BRANCH".equals(name)) {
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
