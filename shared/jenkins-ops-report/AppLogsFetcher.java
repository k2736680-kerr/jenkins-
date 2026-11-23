package martech.ops;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Fetch latest app container logs via the locked-down jenkins-ops SSH command.
 * Key lives at JENKINS_HOME/ops/ (copied from the test-host agent).
 */
public final class AppLogsFetcher {
    private static final String HOST = "10.0.30.155";
    private static final String USER = "jenkins-ops";

    private AppLogsFetcher() {
    }

    public static File opsDir() {
        String home = System.getenv("JENKINS_HOME");
        if (home == null || home.isBlank()) {
            home = "/var/jenkins_home";
        }
        return new File(home, "ops");
    }

    public static File keyFile() {
        return new File(opsDir(), "ops-key");
    }

    public static File knownHostsFile() {
        return new File(opsDir(), "ops-known_hosts");
    }

    public static boolean isReady() {
        File key = keyFile();
        return key.isFile() && key.length() > 0 && knownHostsFile().isFile();
    }

    /** lines must be 100 or 500. */
    public static String fetch(int lines) throws Exception {
        if (lines != 100 && lines != 500) {
            throw new IllegalArgumentException("only 100 or 500");
        }
        if (!isReady()) {
            return "(实时日志未就绪：Jenkins 控制器缺少 ops-key。请联系管理员同步密钥。)\n";
        }
        List<String> cmd = new ArrayList<>();
        cmd.add("ssh");
        cmd.add("-i");
        cmd.add(keyFile().getAbsolutePath());
        cmd.add("-o");
        cmd.add("IdentitiesOnly=yes");
        cmd.add("-o");
        cmd.add("StrictHostKeyChecking=yes");
        cmd.add("-o");
        cmd.add("UserKnownHostsFile=" + knownHostsFile().getAbsolutePath());
        cmd.add("-o");
        cmd.add("ConnectTimeout=8");
        cmd.add("-o");
        cmd.add("BatchMode=yes");
        cmd.add(USER + "@" + HOST);
        cmd.add("logs:" + lines);

        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        Process p = pb.start();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (InputStream in = p.getInputStream()) {
            in.transferTo(bos);
        }
        boolean finished = p.waitFor(20, TimeUnit.SECONDS);
        if (!finished) {
            p.destroyForcibly();
            return "(拉取超时，请稍后重试。)\n";
        }
        String out = bos.toString(StandardCharsets.UTF_8);
        if (p.exitValue() != 0) {
            return "(拉取失败 exit=" + p.exitValue() + ")\n" + out;
        }
        if (out == null || out.isBlank()) {
            return "(暂无日志输出。)\n";
        }
        return OpsReportAction.sanitizeLog(out);
    }
}
