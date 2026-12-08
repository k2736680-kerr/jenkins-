package martech.ops;

import hudson.Plugin;
import hudson.model.EnvironmentContributor;
import hudson.model.PageDecorator;
import hudson.model.ParameterDefinition;
import hudson.model.listeners.SaveableListener;
import jenkins.model.Jenkins;
import jenkins.model.TransientActionFactory;

public class PluginImpl extends Plugin {
    @Override
    public void start() throws Exception {
        OpsPermissions.register();
    }

    @Override
    public void postInitialize() throws Exception {
        OpsPermissions.register();
        StageViewPatcher.apply();
        try {
            OpsHtmlInjectFilter.install();
        } catch (Exception e) {
            // non-fatal: stageview.js patch still covers Logs click
        }
        try {
            PublishRedirectFilter.install();
        } catch (Exception e) {
            // non-fatal: /build 仍可用旧参数页
        }
        if (Jenkins.get().getDescriptor(OpsActionParameterDefinition.class) == null) {
            ParameterDefinition.all().add(new OpsActionParameterDefinition.DescriptorImpl());
        }
        boolean hasFactory = false;
        boolean hasLiveLogs = false;
        for (TransientActionFactory<?> factory : Jenkins.get().getExtensionList(TransientActionFactory.class)) {
            if (factory instanceof OpsReportFactory) {
                hasFactory = true;
            }
            if (factory instanceof LiveLogsFactory) {
                hasLiveLogs = true;
            }
        }
        if (!hasFactory) {
            Jenkins.get().getExtensionList(TransientActionFactory.class).add(new OpsReportFactory());
        }
        if (!hasLiveLogs) {
            Jenkins.get().getExtensionList(TransientActionFactory.class).add(new LiveLogsFactory());
        }
        boolean hasConfigFile = false;
        for (TransientActionFactory<?> factory : Jenkins.get().getExtensionList(TransientActionFactory.class)) {
            if (factory instanceof ConfigFileFactory) {
                hasConfigFile = true;
                break;
            }
        }
        if (!hasConfigFile) {
            Jenkins.get().getExtensionList(TransientActionFactory.class).add(new ConfigFileFactory());
        }
        boolean hasProjectAccess = false;
        for (TransientActionFactory<?> factory : Jenkins.get().getExtensionList(TransientActionFactory.class)) {
            if (factory instanceof ProjectAccessFactory) {
                hasProjectAccess = true;
                break;
            }
        }
        if (!hasProjectAccess) {
            Jenkins.get().getExtensionList(TransientActionFactory.class).add(new ProjectAccessFactory());
        }
        boolean hasProjectListener = false;
        for (SaveableListener listener : Jenkins.get().getExtensionList(SaveableListener.class)) {
            if (listener instanceof ProjectAccessListener) {
                hasProjectListener = true;
                break;
            }
        }
        if (!hasProjectListener) {
            Jenkins.get().getExtensionList(SaveableListener.class).add(new ProjectAccessListener());
        }
        boolean hasEnv = false;
        for (EnvironmentContributor contributor : Jenkins.get().getExtensionList(EnvironmentContributor.class)) {
            if (contributor instanceof ReleaseEnvironment) {
                hasEnv = true;
                break;
            }
        }
        if (!hasEnv) {
            Jenkins.get().getExtensionList(EnvironmentContributor.class).add(new ReleaseEnvironment());
        }
        boolean hasRedirect = false;
        for (PageDecorator decorator : Jenkins.get().getExtensionList(PageDecorator.class)) {
            if (decorator instanceof StageLogRedirector) {
                hasRedirect = true;
                break;
            }
        }
        if (!hasRedirect) {
            Jenkins.get().getExtensionList(PageDecorator.class).add(new StageLogRedirector());
        }
        boolean hasScripts = false;
        for (hudson.model.RootAction action : Jenkins.get().getExtensionList(hudson.model.RootAction.class)) {
            if (action instanceof OpsPageScripts) {
                hasScripts = true;
                break;
            }
        }
        if (!hasScripts) {
            Jenkins.get().getExtensionList(hudson.model.RootAction.class).add(new OpsPageScripts());
        }
    }
}
