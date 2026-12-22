#!groovy
/**
 * Windows 打包 Jenkins（10.0.10.204 / 10.0.10.205）钉钉登录脚本（不含密钥）。
 * 部署位置：D:\jenkinsData\init.groovy.d\security-oidc.groovy
 * 密钥文件（D:\jenkinsData\secrets\）：
 *   oidc-client-secret      本机对应 155 dingtalk-oidc 的 client 密钥
 *   admin-escape-password   本地应急账号 admin 的密码
 * client id 按机器区分：204 用 jenkins-204，205 用 jenkins-205（写在 oidc-client-id 文件里）。
 * 权限：只在当前不是 Matrix 时初始化；之后管理员在界面里调整的权限不会被覆盖。
 */
import hudson.security.ProjectMatrixAuthorizationStrategy
import hudson.util.Secret
import jenkins.model.Jenkins
import org.jenkinsci.plugins.matrixauth.AuthorizationType
import org.jenkinsci.plugins.matrixauth.PermissionEntry
import org.jenkinsci.plugins.oic.OicSecurityRealm
import org.jenkinsci.plugins.oic.OicServerManualConfiguration
import org.jenkinsci.plugins.oic.properties.EscapeHatch

def readFile = { String name ->
    def f = new File('D:/jenkinsData/secrets/' + name)
    return f.isFile() ? f.text.trim() : ''
}

def j = Jenkins.get()

def BASE = 'http://10.0.30.155:39323'
def CLIENT_ID = readFile('oidc-client-id')
def CLIENT_SECRET = readFile('oidc-client-secret')
def ESCAPE_PW = readFile('admin-escape-password')

if (!CLIENT_ID || !CLIENT_SECRET) {
    println 'win-oidc: client id/secret missing, skip'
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
    println 'win-oidc: token_auth_note ' + t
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
println 'win-oidc: OIDC realm configured'

try {
    def cis = jenkins.model.IdStrategy.CASE_INSENSITIVE
    ['userIdStrategy', 'groupIdStrategy'].each { fieldName ->
        def f = oic.class.getDeclaredField(fieldName)
        f.accessible = true
        f.set(oic, cis)
    }
} catch (Throwable t) {
    println 'win-oidc: id strategy ' + t
}

def U = { String sid -> new PermissionEntry(AuthorizationType.USER, sid) }
def G = { String sid -> new PermissionEntry(AuthorizationType.GROUP, sid) }

if (!(j.authorizationStrategy instanceof ProjectMatrixAuthorizationStrategy)) {
    def auth = new ProjectMatrixAuthorizationStrategy()
    // 本地账号（API token 调用沿用）+ 应急账号。
    // 204 上 mario、justin 的真实 ID 带哈希后缀，写在 secrets/extra-admin-ids（每行一个）里补充。
    ['admin', 'mario', 'resh', 'justin'].each { auth.add(Jenkins.ADMINISTER, U(it)) }
    readFile('extra-admin-ids').readLines().collect { it.trim() }.findAll { it }.each {
        auth.add(Jenkins.ADMINISTER, U(it))
    }
    // 钉钉登录后的用户 ID（unionId）：Mario、resh、kerr；军哥登录后再补
    ['jZZxdXgYKooii4iiKM4psSdAiEiE', 'V4lR6iiqe1S0C2gTQiPCIoKQiEiE', 'S3Ssp7qlZglQN5hfOIl1cQiEiE'].each {
        auth.add(Jenkins.ADMINISTER, U(it))
    }
    // 其他钉钉登录用户默认：读、构建、取消、看工作区、新建与修改任务（加新固件）。
    // 不给：删除、移动、管理、凭据、节点管理。要更多权限由管理员在界面里按人加。
    ['hudson.model.Hudson.Read', 'hudson.model.Item.Read', 'hudson.model.Item.Discover',
     'hudson.model.Item.Build', 'hudson.model.Item.Cancel', 'hudson.model.Item.Workspace',
     'hudson.model.Item.Create', 'hudson.model.Item.Configure', 'hudson.model.Run.Update',
     'hudson.model.Item.ExtendedRead', 'hudson.model.Run.Replay',
     'hudson.model.View.Read'].each { pid ->
        def perm = hudson.security.Permission.fromId(pid)
        if (perm != null) { auth.add(perm, G('authenticated')) }
    }
    j.authorizationStrategy = auth
    println 'win-oidc: matrix authorization initialized'
}

j.save()
println 'win-oidc: security bootstrap done'
