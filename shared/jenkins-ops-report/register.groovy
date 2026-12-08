import jenkins.model.Jenkins
import hudson.model.ParameterDefinition
import hudson.model.EnvironmentContributor
import hudson.model.PageDecorator
import hudson.model.listeners.SaveableListener
import jenkins.model.TransientActionFactory

try {
    def loader = Jenkins.instance.pluginManager.uberClassLoader
    def perm = loader.loadClass('martech.ops.OpsPermissions')
    perm.getMethod('register').invoke(null)

    def actionClazz = loader.loadClass('martech.ops.OpsActionParameterDefinition')
    if (Jenkins.instance.getDescriptor(actionClazz) == null) {
        def descClazz = loader.loadClass('martech.ops.OpsActionParameterDefinition$DescriptorImpl')
        ParameterDefinition.all().add(descClazz.getDeclaredConstructor().newInstance())
    }

    def factoryClazz = loader.loadClass('martech.ops.OpsReportFactory')
    def factories = Jenkins.instance.getExtensionList(TransientActionFactory.class)
    if (!factories.any { it.getClass().name == 'martech.ops.OpsReportFactory' }) {
        factories.add(factoryClazz.getDeclaredConstructor().newInstance())
    }
    def projectAccessClazz = loader.loadClass('martech.ops.ProjectAccessFactory')
    if (!factories.any { it.getClass().name == 'martech.ops.ProjectAccessFactory' }) {
        factories.add(projectAccessClazz.getDeclaredConstructor().newInstance())
    }
    def projectListenerClazz = loader.loadClass('martech.ops.ProjectAccessListener')
    def listeners = Jenkins.instance.getExtensionList(SaveableListener.class)
    if (!listeners.any { it.getClass().name == 'martech.ops.ProjectAccessListener' }) {
        listeners.add(projectListenerClazz.getDeclaredConstructor().newInstance())
    }

    def envClazz = loader.loadClass('martech.ops.ReleaseEnvironment')
    def envs = Jenkins.instance.getExtensionList(EnvironmentContributor.class)
    if (!envs.any { it.getClass().name == 'martech.ops.ReleaseEnvironment' }) {
        envs.add(envClazz.getDeclaredConstructor().newInstance())
    }

    def redirectClazz = loader.loadClass('martech.ops.StageLogRedirector')
    def redirects = Jenkins.instance.getExtensionList(PageDecorator.class)
    if (!redirects.any { it.getClass().name == 'martech.ops.StageLogRedirector' }) {
        redirects.add(redirectClazz.getDeclaredConstructor().newInstance())
    }

    try {
        loader.loadClass('martech.ops.StageViewPatcher').getMethod('apply').invoke(null)
    } catch (Throwable ignored) {
    }

    def scriptsClazz = loader.loadClass('martech.ops.OpsPageScripts')
    def roots = Jenkins.instance.getExtensionList(hudson.model.RootAction.class)
    if (!roots.any { it.getClass().name == 'martech.ops.OpsPageScripts' }) {
        roots.add(scriptsClazz.getDeclaredConstructor().newInstance())
    }

    try {
        loader.loadClass('martech.ops.OpsHtmlInjectFilter').getMethod('install').invoke(null)
    } catch (Throwable ignored) {
    }
    try {
        loader.loadClass('martech.ops.PublishRedirectFilter').getMethod('install').invoke(null)
    } catch (Throwable ignored) {
    }

    println 'martech ops report ready'
} catch (Throwable t) {
    println 'martech ops report failed ' + t
}
