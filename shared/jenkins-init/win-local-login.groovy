import hudson.Util
import hudson.model.User
import hudson.security.ACL
import hudson.security.HudsonPrivateSecurityRealm
import hudson.security.SecurityRealm
import hudson.util.PluginServletFilter
import jakarta.servlet.Filter
import jakarta.servlet.FilterChain
import jakarta.servlet.ServletOutputStream
import jakarta.servlet.ServletRequest
import jakarta.servlet.ServletResponse
import jakarta.servlet.WriteListener
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import jakarta.servlet.http.HttpServletResponseWrapper
import jenkins.model.Jenkins
import jenkins.security.SecurityListener
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder

/**
 * Windows 打包 Jenkins（204/205）登录页：账号密码 + 钉钉登录。
 * 部署：D:\jenkinsData\init.groovy.d\zz-local-login.groovy（同时可用脚本控制台在线加载）。
 * 本地账号白名单：D:\jenkinsData\secrets\local-login-users（每行一个，缺省 mario / resh / justin）。
 * 白名单内的账号用 Jenkins 里保存的原密码哈希校验；其他用户名交给插件自带的应急账号（admin）。
 * 重复加载安全：先移除旧的同名过滤器。
 */
class LoginPageResponse extends HttpServletResponseWrapper {
    final ByteArrayOutputStream bytes = new ByteArrayOutputStream()
    final ServletOutputStream stream = new ServletOutputStream() {
        @Override
        void write(int value) { bytes.write(value) }

        @Override
        boolean isReady() { true }

        @Override
        void setWriteListener(WriteListener listener) {}
    }
    final StringWriter body = new StringWriter()
    final PrintWriter writer = new PrintWriter(body)

    LoginPageResponse(HttpServletResponse response) {
        super(response)
    }

    @Override
    PrintWriter getWriter() { return writer }

    @Override
    ServletOutputStream getOutputStream() { return stream }

    @Override
    void setContentLength(int length) {}

    @Override
    void setContentLengthLong(long length) {}
}

class LocalLoginPageFilter implements Filter {
    private final byte[] dingTalkLogo

    LocalLoginPageFilter(byte[] dingTalkLogo) {
        this.dingTalkLogo = dingTalkLogo
    }

    @Override
    void doFilter(ServletRequest request, ServletResponse response, FilterChain chain) {
        if (!(request instanceof HttpServletRequest) || request.method != 'GET') {
            chain.doFilter(request, response)
            return
        }

        String path = request.requestURI.substring(request.contextPath.length())
        if (path == '/login-dingtalk.png') {
            response.contentType = 'image/png'
            response.setContentLength(dingTalkLogo.length)
            response.outputStream.write(dingTalkLogo)
            return
        }

        if (path == '/' && ACL.isAnonymous2(Jenkins.getAuthentication2())) {
            response.sendRedirect(request.contextPath + '/login')
            return
        }

        if (path == '/OicLogout' || path == '/OicLogout/') {
            response.setHeader('Cache-Control', 'no-store')
            response.sendRedirect(request.contextPath + '/login')
            return
        }

        if (path == '/securityRealm/commenceLogin' && request.getParameter('dingtalk') != '1') {
            response.sendRedirect(request.contextPath + '/login')
            return
        }

        if (path != '/login' && path != '/loginError') {
            chain.doFilter(request, response)
            return
        }

        def captured = new LoginPageResponse(response)
        chain.doFilter(request, captured)
        captured.writer.flush()
        String body = captured.bytes.size() ? captured.bytes.toString(response.characterEncoding ?: 'UTF-8') : captured.body.toString()
        // /login 返回 200，/loginError（密码错误后的页面）返回 401，两个页面都要有钉钉按钮和本地账号提交地址
        if ((response.status == 200 || response.status == 401) && response.contentType?.startsWith('text/html')) {
            String button = '<a class="jenkins-button" href="' + request.contextPath +
                '/securityRealm/commenceLogin?dingtalk=1&from=%2F"><img src="' + request.contextPath +
                '/login-dingtalk.png" alt="" width="16" height="16">钉钉登录</a>'
            body = body.replace('</form><div class="footer">', '</form>' + button + '<div class="footer">')
            // 账号密码表单先交给本地账号校验，非白名单用户名再转给插件自带的应急登录
            body = body.replace('action="securityRealm/escapeHatch"', 'action="login-local"')
        }
        if (body) {
            response.writer.write(body)
        }
    }
}

class LocalPasswordLoginFilter implements Filter {
    private final File allowFile

    LocalPasswordLoginFilter(File allowFile) {
        this.allowFile = allowFile
    }

    private List<String> allowed() {
        if (allowFile.isFile()) {
            return allowFile.readLines('UTF-8').collect { it.trim().toLowerCase() }.findAll { it && !it.startsWith('#') }
        }
        return ['mario', 'resh', 'justin']
    }

    private User resolve(String name) {
        String n = (name ?: '').trim().toLowerCase()
        if (!n || !allowed().contains(n)) {
            return null
        }
        User u = User.getById(n, false)
        if (u == null) {
            // 204 上个别账号的 ID 带哈希后缀：name_<64位十六进制>
            def re = java.util.regex.Pattern.compile(java.util.regex.Pattern.quote(n) + '_[0-9a-f]{64}')
            u = User.getAll().find { re.matcher(it.id.toLowerCase()).matches() }
        }
        return u
    }

    @Override
    void doFilter(ServletRequest request, ServletResponse response, FilterChain chain) {
        if (!(request instanceof HttpServletRequest) || request.method != 'POST') {
            chain.doFilter(request, response)
            return
        }
        String path = request.requestURI.substring(request.contextPath.length())
        if (path != '/login-local') {
            chain.doFilter(request, response)
            return
        }

        String username = request.getParameter('j_username')
        String password = request.getParameter('j_password') ?: ''
        String from = request.getParameter('from')
        String target = (from && Util.isSafeToRedirectTo(from)) ? from : (request.contextPath + '/')

        User user = resolve(username)
        if (user == null) {
            // 不是白名单账号：307 保留方法和表单，交给插件的应急登录处理
            response.setStatus(307)
            response.setHeader('Location', request.contextPath + '/securityRealm/escapeHatch')
            return
        }

        def details = user.getProperty(HudsonPrivateSecurityRealm.Details)
        boolean ok = details != null && details.isPasswordCorrect(password)
        if (!ok) {
            Thread.sleep(800)
            response.sendRedirect(request.contextPath + '/loginError')
            return
        }

        if (request.getSession(false) != null) {
            request.changeSessionId()
        }
        def authorities = [SecurityRealm.AUTHENTICATED_AUTHORITY2, new SimpleGrantedAuthority('FACTOR_PASSWORD')]
        def principal = new org.springframework.security.core.userdetails.User(user.id, '', true, true, true, true, authorities)
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal, '', authorities))
        // Jenkins 会话需要带用户种子，否则下一次请求会被判为无效会话
        try {
            def seedProp = user.getProperty(jenkins.security.seed.UserSeedProperty)
            if (seedProp != null) {
                def keyField = jenkins.security.seed.UserSeedProperty.class.getDeclaredField('USER_SESSION_SEED')
                keyField.accessible = true
                request.getSession(true).setAttribute((String) keyField.get(null), seedProp.getSeed())
            }
        } catch (Throwable t) {
            System.err.println('local-login: seed ' + t)
        }
        try { SecurityListener.fireAuthenticated2(principal) } catch (Throwable ignored) {}
        response.sendRedirect(target)
    }
}

def jenkins = Jenkins.get()
def realm = jenkins.securityRealm
if (realm.class.name != 'org.jenkinsci.plugins.oic.OicSecurityRealm') {
    throw new IllegalStateException('Expected the OpenID Connect security realm')
}
realm.setLogoutFromOpenidProvider(false)
jenkins.save()

// 在线重复加载时先移除旧过滤器
def holder = PluginServletFilter.getInstance(jenkins.servletContext)
def listField = PluginServletFilter.class.getDeclaredField('list')
listField.accessible = true
def filterList = listField.get(holder)
filterList.findAll { it.class.simpleName in ['LocalLoginPageFilter', 'LocalPasswordLoginFilter'] }.each { filterList.remove(it) }

byte[] dingTalkLogo = new File(jenkins.rootDir, 'userContent/login_dingtalk_logo.png').bytes
PluginServletFilter.addFilter(new LocalPasswordLoginFilter(new File(jenkins.rootDir, 'secrets/local-login-users')))
PluginServletFilter.addFilter(new LocalLoginPageFilter(dingTalkLogo))
println 'Jenkins login page configured (dingtalk + local accounts)'
