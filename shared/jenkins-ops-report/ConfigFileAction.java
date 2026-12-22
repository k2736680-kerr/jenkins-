package martech.ops;

import com.cloudbees.jenkins.plugins.sshcredentials.SSHUserPrivateKey;
import com.cloudbees.plugins.credentials.CredentialsProvider;
import hudson.model.Action;
import hudson.model.Item;
import hudson.model.Job;
import hudson.model.User;
import hudson.security.ACL;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import jenkins.model.Jenkins;
import net.sf.json.JSONObject;
import org.kohsuke.stapler.QueryParameter;
import org.kohsuke.stapler.StaplerRequest2;
import org.kohsuke.stapler.StaplerResponse2;
import org.kohsuke.stapler.interceptor.RequirePOST;

/**
 * 任务侧栏「配置文件」：
 *   测试服 — 项目用户（Build / TestRelease）可查看 / 下载 / 修改；
 *   正式服 — 仅项目管理员（ProdRelease）或 admin。
 * 目标机信息来自共享库每次构建写的 JOB_DIR/ops-targets.json；用发布用的 SSH 凭据连接。
 * 改动前在目标机 STACK_DIR/.archive/config/ 留备份，写入后 compose up -d --force-recreate 并检查容器。
 * 每次查看、下载、修改记一行到 JOB_DIR/ops-config-audit.log（不记内容，只记 sha256）。
 */
public class ConfigFileAction implements Action {
    private static final Pattern SAFE_PATH = Pattern.compile("^[A-Za-z0-9/_.-]+$");
    private static final Pattern SAFE_NAME = Pattern.compile("^[A-Za-z0-9_.-]+$");
    private static final Pattern SAFE_HOST = Pattern.compile("^[A-Za-z0-9.-]+$");
    private static final int MAX_BYTES = 512 * 1024;
    /** readScript 在文件不存在时输出的标记。 */
    static final String NO_FILE = "__OPS_CONFIG_NO_FILE__";

    private final transient Job<?, ?> job;

    public ConfigFileAction(Job<?, ?> job) {
        this.job = job;
    }

    public Job<?, ?> getJob() {
        return job;
    }

    @Override
    public String getIconFileName() {
        return canAccessAny() && !getTargets().isEmpty() ? "symbol-document-text" : null;
    }

    @Override
    public String getDisplayName() {
        return "配置文件";
    }

    @Override
    public String getUrlName() {
        return "config-file";
    }

    /** 兼容旧 jelly：能进页面（至少能管测试服或正式服之一）。 */
    public boolean canManage() {
        return canAccessAny();
    }

    public boolean canAccessAny() {
        Map<String, Map<String, String>> t = getTargets();
        if (t.containsKey("test") && canManageEnv("test")) {
            return true;
        }
        if (t.containsKey("prod") && canManageEnv("prod")) {
            return true;
        }
        // 还没有 targets 时：有构建权也能进页面看提示
        return job.hasPermission(Item.BUILD) || OpsPermissions.canProdRelease(Jenkins.getAuthentication2(), job);
    }

    public boolean canManageEnv(String env) {
        if ("prod".equals(env)) {
            return OpsPermissions.canProdRelease(Jenkins.getAuthentication2(), job);
        }
        if ("test".equals(env)) {
            return job.hasPermission(Item.BUILD)
                    || OpsPermissions.canRelease(Jenkins.getAuthentication2(), job);
        }
        return false;
    }

    /** 页面默认打开的环境：优先测试服（有权限时）。 */
    public String getDefaultEnv() {
        Map<String, Map<String, String>> t = getTargets();
        if (t.containsKey("test") && canManageEnv("test")) {
            return "test";
        }
        if (t.containsKey("prod") && canManageEnv("prod")) {
            return "prod";
        }
        return "";
    }

    private void check(String env) {
        if (!canManageEnv(env)) {
            if ("prod".equals(env)) {
                throw new hudson.security.AccessDeniedException3(
                        Jenkins.getAuthentication2(), OpsPermissions.PROD_RELEASE);
            }
            throw new hudson.security.AccessDeniedException3(
                    Jenkins.getAuthentication2(), Item.BUILD);
        }
    }

    /** env 名 → 目标。只含 test / prod。 */
    public Map<String, Map<String, String>> getTargets() {
        Map<String, Map<String, String>> out = new LinkedHashMap<>();
        File f = new File(job.getRootDir(), "ops-targets.json");
        if (!f.isFile()) {
            return out;
        }
        try {
            JSONObject root = JSONObject.fromObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            JSONObject envs = root.optJSONObject("envs");
            String file = root.optString("configFile", ".env");
            String project = root.optString("project", job.getName());
            for (String name : new String[] {"test", "prod"}) {
                JSONObject e = envs == null ? null : envs.optJSONObject(name);
                if (e == null || e.isNullObject()) {
                    continue;
                }
                Map<String, String> t = new LinkedHashMap<>();
                t.put("label", "test".equals(name) ? "测试服" : "正式服");
                t.put("host", e.optString("host"));
                t.put("port", e.optString("port", "22"));
                t.put("user", e.optString("user", "deploy"));
                t.put("credential", e.optString("credential"));
                t.put("stackDir", e.optString("stackDir"));
                t.put("file", file);
                t.put("project", project);
                String path = e.optString("configPath", "");
                t.put("path", path.isEmpty() ? e.optString("stackDir") + "/" + file : path);
                t.put("appLogDir", root.optString("appLogDir", "/var/www/html/storage/logs"));
                if (valid(t)) {
                    out.put(name, t);
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static boolean valid(Map<String, String> t) {
        return SAFE_HOST.matcher(t.get("host")).matches()
                && t.get("port").matches("^[0-9]{1,5}$")
                && SAFE_NAME.matcher(t.get("user")).matches()
                && !t.get("credential").isEmpty()
                && SAFE_PATH.matcher(t.get("stackDir")).matches()
                && SAFE_NAME.matcher(t.get("file")).matches()
                && SAFE_PATH.matcher(t.get("path")).matches() && !t.get("path").contains("..")
                && SAFE_NAME.matcher(t.get("project")).matches()
                && (t.get("appLogDir").isEmpty() || SAFE_PATH.matcher(t.get("appLogDir")).matches());
    }

    Map<String, String> target(String env) {
        Map<String, String> t = getTargets().get(env == null ? "" : env);
        if (t == null) {
            throw new IllegalArgumentException("没有这个环境：" + env);
        }
        return t;
    }

    /** 页面用：读取当前内容。出错时返回以 # 开头的说明。 */
    public String read(String env) {
        check(env);
        try {
            Map<String, String> t = target(env);
            Result r = ssh(t, readScript(t));
            if (r.code != 0) {
                return "# 读取失败（退出码 " + r.code + "）：\n# " + r.out.replace("\n", "\n# ");
            }
            if (NO_FILE.equals(r.out.trim())) {
                return "";
            }
            audit(env, "查看", "", sha(r.out), "ok");
            return r.out;
        } catch (Exception e) {
            return "# 读取失败：" + e.getMessage();
        }
    }

    /**
     * 页面用：读取当前内容和状态。state = ok / missing / error。
     * missing：目标机还没有这个文件（第一次配置），编辑框给空内容，保存时会新建。
     * error：读不到（SSH、权限等），页面不显示保存按钮，免得把报错文字写进配置。
     */
    public Map<String, String> readState(String env) {
        check(env);
        Map<String, String> out = new LinkedHashMap<>();
        try {
            Map<String, String> t = target(env);
            Result r = ssh(t, readScript(t));
            if (r.code != 0) {
                out.put("state", "error");
                out.put("text", "");
                out.put("error", "退出码 " + r.code + "：" + r.out);
                return out;
            }
            if (NO_FILE.equals(r.out.trim())) {
                out.put("state", "missing");
                out.put("text", "");
                return out;
            }
            audit(env, "查看", "", sha(r.out), "ok");
            out.put("state", "ok");
            out.put("text", r.out);
        } catch (Exception e) {
            out.put("state", "error");
            out.put("text", "");
            out.put("error", String.valueOf(e.getMessage()));
        }
        return out;
    }

    public void doDownload(StaplerRequest2 req, StaplerResponse2 rsp, @QueryParameter("env") String env) throws IOException {
        check(env);
        Map<String, String> t = target(env);
        Result r;
        try {
            r = ssh(t, readScript(t));
        } catch (Exception e) {
            rsp.sendError(500, e.getMessage());
            return;
        }
        if (r.code != 0) {
            rsp.sendError(500, r.out);
            return;
        }
        if (NO_FILE.equals(r.out.trim())) {
            rsp.sendError(404, "目标机上还没有这个配置文件");
            return;
        }
        audit(env, "下载", "", sha(r.out), "ok");
        byte[] body = r.out.getBytes(StandardCharsets.UTF_8);
        rsp.setContentType("application/octet-stream");
        rsp.setHeader("Content-Disposition",
                "attachment; filename=\"" + t.get("project") + "-" + env + "-" + t.get("file").replaceFirst("^\\.", "") + "\"");
        rsp.setContentLength(body.length);
        rsp.getOutputStream().write(body);
    }

    @RequirePOST
    public void doSave(StaplerRequest2 req, StaplerResponse2 rsp,
                       @QueryParameter("env") String env,
                       @QueryParameter("content") String content,
                       @QueryParameter("note") String note,
                       @QueryParameter("confirm") String confirm) throws Exception {
        check(env);
        Map<String, String> t = target(env);
        String text = content == null ? "" : content.replace("\r\n", "\n").replace("\r", "\n");
        String why = note == null ? "" : note.trim().replace("\n", " ").replace("\r", " ");
        String msg;
        String out = "";
        boolean ok = false;
        if (text.trim().isEmpty()) {
            msg = "内容是空的，没有写入。";
        } else if (text.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            msg = "内容超过 512KB，没有写入。";
        } else if (why.isEmpty()) {
            msg = "请填写修改说明，没有写入。";
        } else if (!"yes".equals(confirm)) {
            msg = "没有勾选确认，没有写入。";
        } else {
            if (!text.endsWith("\n")) {
                text = text + "\n";
            }
            Result r = ssh(t, writeScript(t, text));
            out = r.out;
            ok = r.code == 0 && out.contains("CONFIG_SAVE_OK");
            boolean first = out.contains("CONFIG_SAVE_OK_NO_STACK");
            msg = !ok ? t.get("label") + "保存失败，见下方输出。"
                    : first ? t.get("label") + "配置已保存。这个环境还没部署过，没有重启；去侧栏「发布」部署即可。"
                    : t.get("label") + "配置已写入，容器已重建并检查通过。";
            audit(env, "修改", why, sha(text), ok ? "ok" : "fail:" + r.code);
        }
        req.setAttribute("env", env);
        req.setAttribute("ok", ok);
        req.setAttribute("message", msg);
        req.setAttribute("output", out);
        req.getView(this, "result.jelly").forward(req, rsp);
    }

    public List<String> getAudit() {
        List<AuditRow> rows = getAuditRows();
        List<String> out = new ArrayList<>(rows.size());
        for (AuditRow r : rows) {
            out.add(r.raw);
        }
        return out;
    }

    /** 最近记录表格行（新→旧，最多 20 条）。 */
    public List<AuditRow> getAuditRows() {
        File f = new File(job.getRootDir(), "ops-config-audit.log");
        if (!f.isFile()) {
            return Collections.emptyList();
        }
        try {
            List<String> lines = Files.readAllLines(f.toPath(), StandardCharsets.UTF_8);
            List<String> slice = new ArrayList<>(lines.subList(Math.max(0, lines.size() - 20), lines.size()));
            Collections.reverse(slice);
            List<AuditRow> out = new ArrayList<>(slice.size());
            for (String line : slice) {
                if (line == null || line.isBlank()) {
                    continue;
                }
                out.add(AuditRow.parse(line.trim()));
            }
            return out;
        } catch (IOException e) {
            return Collections.emptyList();
        }
    }

    public static final class AuditRow {
        public final String raw;
        public final String time;
        public final String env;
        public final String op;
        public final String who;
        public final String result;
        public final String sha;
        public final String note;

        AuditRow(String raw, String time, String env, String op, String who, String result, String sha, String note) {
            this.raw = raw;
            this.time = time;
            this.env = env;
            this.op = op;
            this.who = who;
            this.result = result;
            this.sha = sha;
            this.note = note;
        }

        static AuditRow parse(String line) {
            String[] p = line.split(" \\| ", -1);
            String time = p.length > 0 ? p[0] : "";
            String env = p.length > 1 ? p[1] : "";
            String op = p.length > 2 ? p[2] : "";
            String who = p.length > 3 ? p[3] : "";
            String result = p.length > 4 ? p[4] : "";
            String sha = "";
            String note = "";
            if (p.length > 5) {
                String s = p[5];
                sha = s.startsWith("sha256=") ? s.substring("sha256=".length()) : s;
            }
            if (p.length > 6) {
                note = p[6];
            }
            return new AuditRow(line, time, env, op, who, result, sha, note);
        }

        public String getRaw() { return raw; }
        public String getTime() { return time; }
        public String getEnv() { return env; }
        public String getOp() { return op; }
        public String getWho() { return who; }
        public String getResult() { return result; }
        public String getSha() { return sha; }
        public String getNote() { return note; }
    }

    synchronized void audit(String env, String op, String note, String sha, String result) {
        try {
            User u = User.current();
            String who = u == null ? "?" : (u.getFullName() + "(" + u.getId() + ")");
            String line = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date())
                    + " | " + env + " | " + op + " | " + who + " | " + result + " | sha256=" + sha
                    + (note.isEmpty() ? "" : " | " + note) + "\n";
            Files.write(new File(job.getRootDir(), "ops-config-audit.log").toPath(),
                    line.getBytes(StandardCharsets.UTF_8),
                    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
        } catch (IOException ignored) {
        }
    }

    static String sha(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 6; i++) {
                sb.append(String.format("%02x", d[i]));
            }
            return sb.toString();
        } catch (Exception e) {
            return "?";
        }
    }

    // —— 远端脚本 ——

    private static String readScript(Map<String, String> t) {
        return "set -euo pipefail\n"
                + "F='" + t.get("path") + "'\n"
                + "if [ ! -e \"$F\" ]; then echo '" + NO_FILE + "'; exit 0; fi\n"
                + "[ -f \"$F\" ] || { echo \"$F 不是普通文件\" >&2; exit 3; }\n"
                + "cat \"$F\"\n";
    }

    private static String endpointCheckScript() {
        return """
check_endpoints_in_file() {
  local f="$1" want_name="$2" key val url host rc=0
  [ -f "$f" ] || return 0
  command -v curl >/dev/null 2>&1 || return 0
  local is_yaml=0
  case "$want_name" in *.yaml|*.yml) is_yaml=1 ;; esac

  while IFS='|' read -r key val; do
    [ -n "$key" ] || continue
    [ -n "$val" ] || continue
    case "$val" in
      true|false|TRUE|FALSE|null|~|*'${'*|*'__'*) continue ;;
    esac
    url=""
    case "$val" in
      http://*|https://*|HTTP://*|HTTPS://*) url="$val" ;;
      *.*)
        if printf '%s' "$val" | grep -qE '^[A-Za-z0-9.-]+(:[0-9]+)?$'; then
          url="https://${val}"
        fi
        ;;
    esac
    [ -n "$url" ] || continue
    host="${url#*://}"
    host="${host%%/*}"
    host="${host##*@}"
    host="${host%%:*}"
    case "$host" in
      ''|localhost|127.0.0.1|0.0.0.0|host.docker.internal) continue ;;
      *.*) ;;
      *) continue ;;
    esac

    rc=0
    curl -sS --connect-timeout 4 --max-time 6 -o /dev/null "$url" >/dev/null 2>&1 || rc=$?
    if [ "$rc" -ne 0 ]; then
      rm -f "$f"
      case "$host" in
        *.ivolces.com|*-internal.aliyuncs.com|*-vpc.aliyuncs.com|100.64.*)
          echo "[config][ERROR] ${key}=${val} 为不可达的云内网 Endpoint（请改用公网域名，如去掉 ivolces / -internal），未写入" >&2
          ;;
        *)
          echo "[config][ERROR] ${key}=${val} 无法连通（curl exit=${rc}，请检查域名或网络），未写入" >&2
          ;;
      esac
      return 5
    fi
  done <<EOF
$(awk -v is_yaml="$is_yaml" '
function trim(s) { gsub(/^[ \\t\\r]+|[ \\t\\r]+$/, "", s); return s }
function unquote(s,   q, idx) {
  s = trim(s)
  q = substr(s, 1, 1)
  if (q == "\\"" || q == "\\x27") {
    s = substr(s, 2)
    idx = index(s, q)
    if (idx > 0) return trim(substr(s, 1, idx - 1))
    return trim(s)
  }
  sub(/[ \\t]+#.*$/, "", s)
  return trim(s)
}
/^[ \\t]*#/ || /^[ \\t]*$/ { next }
{
  line = $0
  sub(/\\r$/, "", line)
  if (is_yaml == 1) {
    if (match(line, /^[ \\t]*([A-Za-z0-9_]*_)?[Ee][Nn][Dd][Pp][Oo][Ii][Nn][Tt][ \\t]*:[ \\t]*(.*)$/)) {
      pos = index(line, ":")
      k = trim(substr(line, 1, pos - 1))
      v = unquote(substr(line, pos + 1))
    } else {
      next
    }
  } else {
    sub(/^[ \\t]*export[ \\t]+/, "", line)
    pos = index(line, "=")
    if (pos <= 1) next
    k = trim(substr(line, 1, pos - 1))
    v = unquote(substr(line, pos + 1))
    if (k !~ /^[A-Za-z0-9_]+$/) next
  }
  kl = tolower(k)
  if (kl != "endpoint" && kl !~ /_endpoint$/) next
  if (kl ~ /_use_path_style_endpoint$/ || kl ~ /^otel_/ || kl ~ /_(private|internal)_endpoint$/) next
  if (v != "") print k "|" v
}
' "$f")
EOF
}
""";
    }

    private static String writeScript(Map<String, String> t, String text) {
        String b64 = Base64.getMimeEncoder(76, "\n".getBytes(StandardCharsets.US_ASCII))
                .encodeToString(text.getBytes(StandardCharsets.UTF_8));
        return "set -euo pipefail\numask 077\n"
                + "S='" + t.get("stackDir") + "'\nF='" + t.get("path") + "'\nN='" + t.get("file") + "'\nP='" + t.get("project") + "'\n"
                + "log() { echo \"[config] $*\"; }\n"
                + "if ! docker info >/dev/null 2>&1; then rt=/run/user/$(id -u); "
                + "[ -S \"$rt/docker.sock\" ] && export XDG_RUNTIME_DIR=$rt DOCKER_HOST=unix://$rt/docker.sock; fi\n"
                + "compose() { if docker compose version >/dev/null 2>&1; then docker compose --project-name \"$P\" \"$@\"; "
                + "else docker-compose --project-name \"$P\" \"$@\"; fi; }\n"
                + endpointCheckScript()
                + "mkdir -p \"$S\" \"$(dirname \"$F\")\"\n"
                + "cd \"$S\"\n"
                + "mkdir -p .archive/config\n"
                + "base64 -d > \".archive/config/.$N.new\" <<'B64'\n" + b64 + "\nB64\n"
                + "check_endpoints_in_file \".archive/config/.$N.new\" \"$N\"\n"
                + "ts=$(date +%Y%m%d-%H%M%S)\n"
                + "if [ -f \"$F\" ]; then cp -p \"$F\" \".archive/config/$N.$ts\"; log \"备份 $S/.archive/config/$N.$ts\"; fi\n"
                + "if [ -f \"$F\" ]; then cat \".archive/config/.$N.new\" > \"$F\"; rm -f \".archive/config/.$N.new\"; else mv \".archive/config/.$N.new\" \"$F\"; fi\n"
                + "log \"已写入 $F\"\n"
                + "{ ls -1t .archive/config/\"$N\".* 2>/dev/null || true; } | tail -n +31 | xargs -r rm -f\n"
                + "if [ ! -f docker-compose.yaml ]; then log \"$S 还没有 docker-compose.yaml（这个环境还没部署过），只保存，不重启\"; "
                + "ls -l \"$F\"; echo CONFIG_SAVE_OK_NO_STACK; exit 0; fi\n"
                + "compose up -d --force-recreate 2>&1\n"
                + "for i in $(seq 1 24); do sleep 5; "
                + "bad=$(compose ps -a --format '{{.Name}}|{{.State}}|{{.Health}}' | awk -F'|' '$2!=\"running\" || $3==\"unhealthy\" || $3==\"starting\"' | wc -l); "
                + "[ \"$bad\" = 0 ] && break; done\n"
                + "compose ps -a --format '{{.Name}}  {{.State}}  {{.Health}}  {{.Status}}'\n"
                + "[ \"$bad\" = 0 ] || { echo '[config][ERROR] 120 秒内容器没有全部恢复。上一版在 .archive/config/' >&2; exit 4; }\n"
                + "echo CONFIG_SAVE_OK\n";
    }

    static final class Result {
        final int code;
        final String out;

        Result(int code, String out) {
            this.code = code;
            this.out = out;
        }
    }

    Result ssh(Map<String, String> t, String script) throws Exception {
        return ssh(t, script, "bash -s");
    }

    /** remoteCmd 由调用方拼好，参数必须已校验为安全字符。 */
    Result ssh(Map<String, String> t, String script, String remoteCmd) throws Exception {
        SSHUserPrivateKey cred = null;
        for (SSHUserPrivateKey c : CredentialsProvider.lookupCredentialsInItem(
                SSHUserPrivateKey.class, job, ACL.SYSTEM2, Collections.emptyList())) {
            if (t.get("credential").equals(c.getId())) {
                cred = c;
                break;
            }
        }
        if (cred == null || cred.getPrivateKeys().isEmpty()) {
            throw new IllegalStateException("找不到 SSH 凭据 " + t.get("credential"));
        }
        File dir = new File(AppLogsFetcher.opsDir(), "config-file");
        dir.mkdirs();
        File key = File.createTempFile("cfgkey", "", dir);
        File known = new File(dir, "known_hosts");
        try {
            Files.setPosixFilePermissions(key.toPath(), PosixFilePermissions.fromString("rw-------"));
            Files.write(key.toPath(), (cred.getPrivateKeys().get(0).trim() + "\n").getBytes(StandardCharsets.UTF_8));
            List<String> cmd = new ArrayList<>();
            Collections.addAll(cmd, "ssh", "-i", key.getAbsolutePath(), "-p", t.get("port"),
                    "-o", "IdentitiesOnly=yes", "-o", "BatchMode=yes", "-o", "LogLevel=ERROR", "-o", "ConnectTimeout=15",
                    "-o", "StrictHostKeyChecking=accept-new", "-o", "UserKnownHostsFile=" + known.getAbsolutePath(),
                    t.get("user") + "@" + t.get("host"), remoteCmd);
            File err = File.createTempFile("cfgerr", "", dir);
            ProcessBuilder pb = new ProcessBuilder(cmd).redirectError(err);
            Process p = pb.start();
            try (OutputStream os = p.getOutputStream()) {
                os.write(script.getBytes(StandardCharsets.UTF_8));
            }
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            try (InputStream is = p.getInputStream()) {
                is.transferTo(buf);
            }
            if (!p.waitFor(200, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return new Result(124, "超时");
            }
            String out = buf.toString(StandardCharsets.UTF_8);
            String errText = new String(Files.readAllBytes(err.toPath()), StandardCharsets.UTF_8).trim();
            Files.deleteIfExists(err.toPath());
            int code = p.exitValue();
            if (code != 0 && !errText.isEmpty()) {
                out = out + (out.endsWith("\n") || out.isEmpty() ? "" : "\n") + errText + "\n";
            }
            return new Result(code, out);
        } finally {
            Files.deleteIfExists(key.toPath());
        }
    }
}
