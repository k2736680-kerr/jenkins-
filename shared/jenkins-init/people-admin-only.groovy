import hudson.model.Action
import hudson.model.AllView
import hudson.model.TransientViewActionFactory
import hudson.model.View
import io.jenkins.plugins.peopleview.AsynchPeopleAction
import io.jenkins.plugins.peopleview.PeopleAction
import io.jenkins.plugins.peopleview.TransientFactory
import jenkins.model.Jenkins

class AdminPeopleAction extends PeopleAction {
    AdminPeopleAction(Jenkins owner) { super(owner) }
    AdminPeopleAction(View view) { super(view) }

    @Override
    Object getTarget() {
        Jenkins.get().checkPermission(Jenkins.ADMINISTER)
        return super.getTarget()
    }
}

class AdminAsynchPeopleAction extends AsynchPeopleAction {
    AdminAsynchPeopleAction(Jenkins owner) { super(owner) }
    AdminAsynchPeopleAction(View view) { super(view) }

    @Override
    String getIconFileName() {
        return Jenkins.get().hasPermission(Jenkins.ADMINISTER) ? super.getIconFileName() : null
    }

    @Override
    String getDisplayName() {
        return '用户目录'
    }

    @Override
    Object getTarget() {
        Jenkins.get().checkPermission(Jenkins.ADMINISTER)
        return super.getTarget()
    }
}

class AdminPeopleViewFactory extends TransientViewActionFactory {
    @Override
    List<Action> createFor(View view) {
        Jenkins controller = Jenkins.get()
        if (view instanceof AllView && controller == view.getOwner()) {
            return [new AdminPeopleAction(controller), new AdminAsynchPeopleAction(controller)]
        }
        return [new AdminPeopleAction(view), new AdminAsynchPeopleAction(view)]
    }
}

def factories = TransientViewActionFactory.all()
def upstream = factories.find { it.getClass() == TransientFactory }
if (upstream == null) {
    throw new IllegalStateException('People View factory is missing')
}
factories.remove(upstream)
factories.add(new AdminPeopleViewFactory())
