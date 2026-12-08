package martech.ops;

import hudson.model.Action;
import hudson.model.Job;
import hudson.model.User;
import hudson.util.FormValidation;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import jenkins.model.Jenkins;
import org.kohsuke.stapler.QueryParameter;
import org.kohsuke.stapler.StaplerRequest2;
import org.kohsuke.stapler.StaplerResponse2;
import org.kohsuke.stapler.interceptor.RequirePOST;
import org.kohsuke.stapler.verb.POST;

/**
 * Admin-only: assign DingTalk users to this project.
 * New users can log in but see no jobs until added here; added members get the
 * standard developer pack (Read/Build/Cancel/TestRelease). Prod remains admin-only.
 */
public class ProjectAccessAction implements Action {
    private final transient Job<?, ?> job;

    public ProjectAccessAction(Job<?, ?> job) {
        this.job = job;
    }

    @Override
    public String getIconFileName() {
        if (!canManage()) {
            return null;
        }
        return "symbol-people";
    }

    @Override
    public String getDisplayName() {
        return "项目成员";
    }

    @Override
    public String getUrlName() {
        return "project-members";
    }

    public Job<?, ?> getJob() {
        return job;
    }

    public boolean canManage() {
        return Jenkins.get().hasPermission(Jenkins.ADMINISTER);
    }

    public List<MemberRow> getMembers() {
        List<MemberRow> rows = new ArrayList<>();
        for (String id : ProjectMembers.listMemberIds(job)) {
            rows.add(new MemberRow(id, ProjectMembers.displayName(id)));
        }
        return rows;
    }

    /** Candidates: known Jenkins users not already members (excluding protected). */
    public List<MemberRow> getCandidates() {
        List<String> have = ProjectMembers.listMemberIds(job);
        List<MemberRow> rows = new ArrayList<>();
        for (User u : User.getAll()) {
            if (u == null || u.getId() == null) {
                continue;
            }
            String id = u.getId();
            if (ProjectMembers.isProtectedSid(id) || have.contains(id)) {
                continue;
            }
            try {
                if (Jenkins.get().hasPermission2(u.impersonate2(), Jenkins.ADMINISTER)) {
                    continue;
                }
            } catch (RuntimeException ignored) {
            }
            rows.add(new MemberRow(id, u.getDisplayName()));
        }
        rows.sort((a, b) -> a.display.compareToIgnoreCase(b.display));
        return rows;
    }

    @RequirePOST
    @POST
    public void doAdd(
            StaplerRequest2 req,
            StaplerResponse2 rsp,
            @QueryParameter("userId") String userId,
            @QueryParameter("manualId") String manualId)
            throws IOException {
        checkAdmin();
        String id = manualId == null ? "" : manualId.trim();
        if (id.isEmpty()) {
            id = userId == null ? "" : userId.trim();
        }
        if (id.isEmpty()) {
            rsp.sendError(400, "userId required");
            return;
        }
        ProjectMembers.grant(job, id);
        rsp.sendRedirect(".");
    }

    @RequirePOST
    @POST
    public void doRemove(StaplerRequest2 req, StaplerResponse2 rsp, @QueryParameter("userId") String userId)
            throws IOException {
        checkAdmin();
        String id = userId == null ? "" : userId.trim();
        if (id.isEmpty()) {
            rsp.sendError(400, "userId required");
            return;
        }
        ProjectMembers.revoke(job, id);
        rsp.sendRedirect(".");
    }

    public FormValidation doCheckUserId(@QueryParameter("value") String value) {
        if (!canManage()) {
            return FormValidation.ok();
        }
        if (value == null || value.trim().isEmpty()) {
            return FormValidation.error("填写用户 ID（钉钉 OIDC sid）或从列表选择");
        }
        return FormValidation.ok();
    }

    private void checkAdmin() {
        Jenkins.get().checkPermission(Jenkins.ADMINISTER);
    }

    public static final class MemberRow {
        public final String id;
        public final String display;

        public MemberRow(String id, String display) {
            this.id = id;
            this.display = display == null || display.isEmpty() ? id : display;
        }

        public String getId() {
            return id;
        }

        public String getDisplay() {
            return display;
        }
    }
}
