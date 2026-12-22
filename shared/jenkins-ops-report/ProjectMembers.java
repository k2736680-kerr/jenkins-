package martech.ops;

import hudson.model.Item;
import hudson.model.Job;
import hudson.model.User;
import hudson.security.AuthorizationMatrixProperty;
import hudson.security.Permission;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import jenkins.model.Jenkins;
import org.jenkinsci.plugins.matrixauth.AuthorizationType;
import org.jenkinsci.plugins.matrixauth.PermissionEntry;
import org.jenkinsci.plugins.matrixauth.inheritance.InheritanceStrategy;
import org.jenkinsci.plugins.matrixauth.inheritance.NonInheritingStrategy;
import org.springframework.security.core.Authentication;

/**
 * Project member = 钉钉登录后的普通开发者权限包（可见 + 构建/取消 + 测试发布）。
 * 生产发布是单独的 ProdRelease，不在此包内。
 */
public final class ProjectMembers {
    private ProjectMembers() {
    }

    public static PermissionEntry userEntry(String userId) {
        return new PermissionEntry(AuthorizationType.USER, userId);
    }

    public static List<Permission> developerPermissions() {
        List<Permission> perms = new ArrayList<>();
        perms.add(Item.READ);
        perms.add(Item.BUILD);
        perms.add(Item.CANCEL);
        perms.add(OpsPermissions.TEST_RELEASE);
        return perms;
    }

    public static boolean isProtectedSid(String userId) {
        if (userId == null || userId.isEmpty()) {
            return true;
        }
        if ("admin".equals(userId) || "anonymous".equalsIgnoreCase(userId) || "SYSTEM".equals(userId)) {
            return true;
        }
        return false;
    }

    /** Grant the standard developer pack to a user on this job. */
    public static void grant(Job<?, ?> job, String userId) throws IOException {
        if (job == null || isProtectedSid(userId)) {
            return;
        }
        User u = User.getById(userId, false);
        if (u == null) {
            // create stub so matrix SID resolves after first DingTalk login mapping
            u = User.getById(userId, true);
        }
        AuthorizationMatrixProperty prop = ensureMatrix(job);
        PermissionEntry entry = userEntry(userId);
        for (Permission p : developerPermissions()) {
            prop.add(p, entry);
        }
        job.save();
    }

    /** Remove developer pack for a user (does not touch admin / other SIDs). */
    public static void revoke(Job<?, ?> job, String userId) throws IOException {
        if (job == null || isProtectedSid(userId)) {
            return;
        }
        AuthorizationMatrixProperty prop = job.getProperty(AuthorizationMatrixProperty.class);
        if (prop == null) {
            return;
        }
        PermissionEntry entry = userEntry(userId);
        Map<Permission, Set<PermissionEntry>> granted =
                new LinkedHashMap<>(prop.getGrantedPermissionEntries());
        boolean changed = false;
        for (Permission p : developerPermissions()) {
            Set<PermissionEntry> set = granted.get(p);
            if (set == null || set.isEmpty()) {
                continue;
            }
            Set<PermissionEntry> copy = new LinkedHashSet<>(set);
            if (copy.remove(entry) || removeLegacy(copy, userId)) {
                changed = true;
                if (copy.isEmpty()) {
                    granted.remove(p);
                } else {
                    granted.put(p, copy);
                }
            }
        }
        // also strip untyped/legacy USER: missing forms by rebuilding without this sid on those perms
        if (!changed) {
            return;
        }
        InheritanceStrategy strategy = prop.getInheritanceStrategy();
        if (strategy == null) {
            strategy = new NonInheritingStrategy();
        }
        job.removeProperty(AuthorizationMatrixProperty.class);
        job.addProperty(new AuthorizationMatrixProperty(granted, strategy));
        job.save();
    }

    private static boolean removeLegacy(Set<PermissionEntry> set, String userId) {
        boolean removed = false;
        List<PermissionEntry> doomed = new ArrayList<>();
        for (PermissionEntry pe : set) {
            if (pe != null && userId.equals(pe.getSid())) {
                doomed.add(pe);
            }
        }
        for (PermissionEntry pe : doomed) {
            if (set.remove(pe)) {
                removed = true;
            }
        }
        return removed;
    }

    /**
     * If a USER already has Item.READ on the job but is missing the rest of the developer pack,
     * fill it in. Never elevates groups (esp. authenticated) or grants Configure/Administer.
     */
    public static boolean expandIncompleteDevelopers(Job<?, ?> job) throws IOException {
        AuthorizationMatrixProperty prop = job.getProperty(AuthorizationMatrixProperty.class);
        if (prop == null) {
            return false;
        }
        Set<PermissionEntry> readers = prop.getGrantedPermissionEntries().get(Item.READ);
        if (readers == null || readers.isEmpty()) {
            return false;
        }
        boolean changed = false;
        for (PermissionEntry pe : new ArrayList<>(readers)) {
            if (pe == null || pe.getType() != AuthorizationType.USER) {
                continue;
            }
            String sid = pe.getSid();
            if (isProtectedSid(sid)) {
                continue;
            }
            // skip global admins — they already can do everything
            User u = User.getById(sid, false);
            if (u != null) {
                Authentication a = u.impersonate2();
                if (Jenkins.get().hasPermission2(a, Jenkins.ADMINISTER)) {
                    continue;
                }
            }
            for (Permission p : developerPermissions()) {
                Set<PermissionEntry> have = prop.getGrantedPermissionEntries().get(p);
                boolean ok = have != null && (have.contains(userEntry(sid)) || containsSid(have, sid));
                if (!ok) {
                    prop.add(p, userEntry(sid));
                    changed = true;
                }
            }
        }
        if (changed) {
            job.save();
        }
        return changed;
    }

    private static boolean containsSid(Set<PermissionEntry> have, String sid) {
        for (PermissionEntry pe : have) {
            if (pe != null && sid.equals(pe.getSid())) {
                return true;
            }
        }
        return false;
    }

    public static List<String> listMemberIds(Job<?, ?> job) {
        AuthorizationMatrixProperty prop = job.getProperty(AuthorizationMatrixProperty.class);
        if (prop == null) {
            return Collections.emptyList();
        }
        Set<String> ids = new TreeSet<>();
        Set<PermissionEntry> readers = prop.getGrantedPermissionEntries().get(Item.READ);
        if (readers != null) {
            for (PermissionEntry pe : readers) {
                if (pe != null && pe.getType() == AuthorizationType.USER && !isProtectedSid(pe.getSid())) {
                    ids.add(pe.getSid());
                }
            }
        }
        // also anyone with TestRelease
        Set<PermissionEntry> releasers = prop.getGrantedPermissionEntries().get(OpsPermissions.TEST_RELEASE);
        if (releasers != null) {
            for (PermissionEntry pe : releasers) {
                if (pe != null && pe.getType() == AuthorizationType.USER && !isProtectedSid(pe.getSid())) {
                    ids.add(pe.getSid());
                }
            }
        }
        return new ArrayList<>(ids);
    }

    public static String displayName(String userId) {
        User u = User.getById(userId, false);
        if (u == null) {
            return userId;
        }
        String n = u.getDisplayName();
        return n == null || n.isEmpty() ? userId : n;
    }

    private static AuthorizationMatrixProperty ensureMatrix(Job<?, ?> job) throws IOException {
        AuthorizationMatrixProperty prop = job.getProperty(AuthorizationMatrixProperty.class);
        if (prop == null) {
            prop = new AuthorizationMatrixProperty(new LinkedHashMap<>(), new NonInheritingStrategy());
            // admin always retained on new matrix
            prop.add(Item.READ, userEntry("admin"));
            prop.add(Item.BUILD, userEntry("admin"));
            prop.add(Item.CANCEL, userEntry("admin"));
            prop.add(OpsPermissions.TEST_RELEASE, userEntry("admin"));
            job.addProperty(prop);
        }
        return prop;
    }
}
