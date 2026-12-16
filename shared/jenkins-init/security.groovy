#!groovy
/**
 * Jenkins security bootstrap (secret-free template).
 * Secrets are read from files in /var/jenkins_home/secrets/ or environment variables;
 * never hardcode credentials in this file.
 */
import hudson.security.ProjectMatrixAuthorizationStrategy
import hudson.util.Secret
import jenkins.model.Jenkins
import jenkins.model.JenkinsLocationConfiguration
import org.jenkinsci.plugins.matrixauth.AuthorizationType
import org.jenkinsci.plugins.matrixauth.PermissionEntry
import org.jenkinsci.plugins.oic.OicSecurityRealm
import org.jenkinsci.plugins.oic.OicServerManualConfiguration
import org.jenkinsci.plugins.oic.properties.EscapeHatch

def readSecret = { String envName, String fileEnvName, String defaultPath ->
    def direct = System.getenv(envName)?.trim()
    if (direct) {
        return direct
    }
    def path = System.getenv(fileEnvName)?.trim() ?: defaultPath
    def f = new File(path)
    return f.isFile() ? f.text.trim() : ''
}

def j = Jenkins.get()

def rootWanted = System.getenv('JENKINS_PUBLIC_URL')?.trim() ?: 'https://jenkins.moyoung.com/'
def location = JenkinsLocationConfiguration.get()
if (location.getUrl() != rootWanted) {
    location.setUrl(rootWanted)
    location.save()
    println "jenkins-init: rootUrl -> ${rootWanted}"
}

def BASE = System.getenv('DINGTALK_OIDC_BASE_URL')?.trim() ?: 'http://10.0.30.155:39323'
def CLIENT_ID = System.getenv('DINGTALK_OIDC_CLIENT_ID')?.trim() ?: 'jenkins'
def CLIENT_SECRET = readSecret('DINGTALK_OIDC_CLIENT_SECRET', 'DINGTALK_OIDC_CLIENT_SECRET_FILE', '/var/jenkins_home/secrets/oidc-client-secret')
def ESCAPE_PW = readSecret('JENKINS_ADMIN_ESCAPE_PASSWORD', 'JENKINS_ADMIN_ESCAPE_PASSWORD_FILE', '/var/jenkins_home/secrets/admin-escape-password')

if (!CLIENT_SECRET) {
    println 'jenkins-init: DINGTALK_OIDC_CLIENT_SECRET missing, skip OIDC overwrite'
    return
}

def manual = new OicServerManualConfiguration(BASE, BASE + '/token', BASE + '/authorize')
manual.setJwksServerUrl(BASE + '/jwks')
manual.setUserInfoServerUrl(BASE + '/userinfo')
manual.setScopes('openid profile')
try {
    def m = manual.class.methods.find { it.name == 'setTokenAuthMethod' }
    if (m != null) {
        def pt = m.parameterTypes[0]
        m.invoke(manual, Enum.valueOf(pt, 'client_secret_post'))
    }
} catch (Throwable t) {
    println 'jenkins-init: token_auth_note ' + t
}

def oic = new OicSecurityRealm(
    CLIENT_ID,
    Secret.fromString(CLIENT_SECRET),
    manual,
    Boolean.FALSE,
    null,
    null
)
oic.setUserNameField('preferred_username')
oic.setFullNameFieldName('name')
oic.setEmailFieldName('')
oic.setGroupsFieldName('')
oic.setAllowTokenAccessWithoutOicSession(true)
oic.setRootURLFromRequest(true)
if (ESCAPE_PW) {
    def hatch = new EscapeHatch('admin', 'admin', Secret.fromString(ESCAPE_PW))
    oic.setProperties([hatch])
}
try {
    def m = oic.class.getDeclaredMethod('createProxyAwareResourceRetriver')
    m.accessible = true
    m.invoke(oic)
} catch (Throwable ignored) {
    try { oic.readResolve() } catch (Throwable ignored2) {}
}
j.securityRealm = oic
println 'jenkins-init: OIDC realm configured'

try {
    def cis = jenkins.model.IdStrategy.CASE_INSENSITIVE
    ['userIdStrategy', 'groupIdStrategy'].each { fieldName ->
        def f = oic.class.getDeclaredField(fieldName)
        f.accessible = true
        f.set(oic, cis)
    }
} catch (Throwable t) {
    println 'jenkins-init: id strategy ' + t
}

def U = { String sid -> new PermissionEntry(AuthorizationType.USER, sid) }
def G = { String sid -> new PermissionEntry(AuthorizationType.GROUP, sid) }

if (j.authorizationStrategy instanceof com.michelin.cio.hudson.plugins.rolestrategy.RoleBasedAuthorizationStrategy) {
    println 'jenkins-init: role strategy kept'
} else if (!(j.authorizationStrategy instanceof ProjectMatrixAuthorizationStrategy)) {
    def auth = new ProjectMatrixAuthorizationStrategy()
    auth.add(Jenkins.ADMINISTER, U('admin'))
    auth.add(Jenkins.READ, G('authenticated'))
    j.authorizationStrategy = auth
}

j.save()
println 'jenkins-init: security bootstrap done'
