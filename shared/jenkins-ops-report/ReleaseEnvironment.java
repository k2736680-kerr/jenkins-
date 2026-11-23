package martech.ops;

import hudson.EnvVars;
import hudson.Extension;
import hudson.model.Cause;
import hudson.model.EnvironmentContributor;
import hudson.model.Item;
import hudson.model.Job;
import hudson.model.Run;
import hudson.model.TaskListener;
import hudson.model.User;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

@Extension
public class ReleaseEnvironment extends EnvironmentContributor {
    @Override
    public void buildEnvironmentFor(Run run, EnvVars envs, TaskListener listener) throws IOException, InterruptedException {
        String starterId = "";
        String starterName = "";
        Cause found = run.getCause(Cause.UserIdCause.class);
        if (found instanceof Cause.UserIdCause) {
            String userId = ((Cause.UserIdCause) found).getUserId();
            if (userId != null) {
                starterId = userId;
                starterName = userId;
                User user = User.getById(userId, false);
                if (user != null) {
                    String dn = user.getDisplayName();
                    if (dn != null && !dn.trim().isEmpty()) {
                        starterName = dn.trim();
                    }
                }
            }
        }
        // STARTER = 显示名（给人看）；STARTER_ID = 钉钉/账号 id（鉴权、防自批）
        envs.put("STARTER", starterName);
        envs.put("STARTER_ID", starterId);
        Job<?, ?> job = run.getParent();
        boolean can = false;
        if (!starterId.isEmpty()) {
            User user = User.getById(starterId, false);
            if (user != null) {
                can = OpsPermissions.canRelease(user.impersonate2(), job);
            }
        }
        envs.put("CAN_TEST_RELEASE", can ? "true" : "false");
        envs.put("TEST_RELEASERS", releasers(job, false));
        envs.put("PROD_RELEASERS", releasers(job, true));
    }

    private static String releasers(Item job, boolean prod) {
        List<String> ids = new ArrayList<>();
        for (User user : User.getAll()) {
            if (user == null || user.getId() == null || "SYSTEM".equals(user.getId())) {
                continue;
            }
            try {
                boolean ok = prod
                        ? OpsPermissions.canProdRelease(user.impersonate2(), job)
                        : OpsPermissions.canRelease(user.impersonate2(), job);
                if (ok) {
                    ids.add(user.getId());
                }
            } catch (RuntimeException ignored) {
            }
        }
        ids.sort(String::compareTo);
        if (ids.remove("admin")) {
            ids.add(0, "admin");
        }
        return String.join(",", ids);
    }
}
