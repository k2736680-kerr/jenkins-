package martech.ops;

import hudson.Extension;
import hudson.model.Job;
import hudson.model.Saveable;
import hudson.model.listeners.SaveableListener;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * When admin configures job authorization and grants a user Item.READ,
 * auto-complete the developer pack (Build/Cancel/TestRelease).
 */
@Extension
public class ProjectAccessListener extends SaveableListener {
    private static final Logger LOG = Logger.getLogger(ProjectAccessListener.class.getName());
    private static final ThreadLocal<Boolean> REENTRY = ThreadLocal.withInitial(() -> Boolean.FALSE);

    @Override
    public void onChange(Saveable o, hudson.XmlFile file) {
        if (!(o instanceof Job) || Boolean.TRUE.equals(REENTRY.get())) {
            return;
        }
        Job<?, ?> job = (Job<?, ?>) o;
        REENTRY.set(Boolean.TRUE);
        try {
            ProjectMembers.expandIncompleteDevelopers(job);
        } catch (Exception e) {
            LOG.log(Level.WARNING, "expandIncompleteDevelopers failed for " + job.getFullName(), e);
        } finally {
            REENTRY.set(Boolean.FALSE);
        }
    }
}
