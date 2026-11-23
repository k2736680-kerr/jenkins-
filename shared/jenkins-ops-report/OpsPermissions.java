package martech.ops;

import hudson.init.InitMilestone;
import hudson.init.Initializer;
import hudson.model.Item;
import hudson.security.Permission;
import hudson.security.PermissionScope;
import jenkins.model.Jenkins;
import org.jvnet.localizer.Localizable;
import org.jvnet.localizer.ResourceBundleHolder;
import org.kohsuke.stapler.Stapler;
import org.kohsuke.stapler.StaplerRequest2;
import org.springframework.security.core.Authentication;

public final class OpsPermissions {
    private static final ResourceBundleHolder HOLDER = ResourceBundleHolder.get(OpsPermissions.class);

    public static final Permission TEST_RELEASE = new Permission(
            Item.PERMISSIONS,
            "TestRelease",
            new Localizable(HOLDER, "TestRelease.Description"),
            Jenkins.ADMINISTER,
            PermissionScope.ITEM);

    /** 正式环境发布。不随项目成员的测试发布权限一起授予。 */
    public static final Permission PROD_RELEASE = new Permission(
            Item.PERMISSIONS,
            "ProdRelease",
            new Localizable(HOLDER, "ProdRelease.Description"),
            Jenkins.ADMINISTER,
            PermissionScope.ITEM);

    private OpsPermissions() {
    }

    @Initializer(before = InitMilestone.JOB_LOADED)
    public static void register() {
        TEST_RELEASE.getId();
        PROD_RELEASE.getId();
    }

    /** Resolve the job from the current Stapler request (build form / config). */
    public static Item currentJob() {
        StaplerRequest2 req = Stapler.getCurrentRequest2();
        if (req == null) {
            return null;
        }
        return req.findAncestorObject(Item.class);
    }

    public static boolean canRelease(Authentication auth) {
        return canRelease(auth, currentJob());
    }

    /**
     * Per-project release check. Admin (Jenkins.ADMINISTER) always can;
     * others need Item.TestRelease on that job only.
     */
    public static boolean canRelease(Authentication auth, Item job) {
        if (auth == null || job == null) {
            return false;
        }
        String name = auth.getName();
        if (name == null || name.isEmpty() || "anonymous".equalsIgnoreCase(name) || "SYSTEM".equals(name)) {
            return false;
        }
        if (Jenkins.get().hasPermission2(auth, Jenkins.ADMINISTER)) {
            return true;
        }
        return job.hasPermission2(auth, TEST_RELEASE);
    }

    /** 正式发布。管理员始终可以；其他人必须单独拥有 ProdRelease，测试发布权限不算。 */
    public static boolean canProdRelease(Authentication auth, Item job) {
        if (auth == null || job == null) {
            return false;
        }
        String name = auth.getName();
        if (name == null || name.isEmpty() || "anonymous".equalsIgnoreCase(name) || "SYSTEM".equals(name)) {
            return false;
        }
        if (Jenkins.get().hasPermission2(auth, Jenkins.ADMINISTER)) {
            return true;
        }
        return job.hasPermission2(auth, PROD_RELEASE);
    }
}
