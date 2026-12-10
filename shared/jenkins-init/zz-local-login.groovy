import hudson.util.PluginServletFilter
import hudson.security.ACL
import jakarta.servlet.Filter
import jakarta.servlet.ServletOutputStream
import jakarta.servlet.WriteListener
import jakarta.servlet.FilterChain
import jakarta.servlet.ServletRequest
import jakarta.servlet.ServletResponse
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import jakarta.servlet.http.HttpServletResponseWrapper
import jenkins.model.Jenkins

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
    PrintWriter getWriter() {
        return writer
    }

    @Override
    ServletOutputStream getOutputStream() {
        return stream
    }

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

        if (path != '/login') {
            chain.doFilter(request, response)
            return
        }

        def captured = new LoginPageResponse(response)
        chain.doFilter(request, captured)
        captured.writer.flush()
        String body = captured.bytes.size() ? captured.bytes.toString(response.characterEncoding ?: 'UTF-8') : captured.body.toString()
        if (response.status == 200 && response.contentType?.startsWith('text/html')) {
            String button = '<a class="jenkins-button" href="' + request.contextPath +
                '/securityRealm/commenceLogin?dingtalk=1&from=%2F"><img src="' + request.contextPath +
                '/login-dingtalk.png" alt="" width="16" height="16">钉钉登录</a>'
            body = body.replace('</form><div class="footer">', '</form>' + button + '<div class="footer">')
        }
        if (body) {
            response.writer.write(body)
        }
    }
}

def jenkins = Jenkins.get()
def realm = jenkins.securityRealm
if (realm.class.name != 'org.jenkinsci.plugins.oic.OicSecurityRealm') {
    throw new IllegalStateException('Expected the OpenID Connect security realm')
}
realm.setLogoutFromOpenidProvider(false)
jenkins.save()
byte[] dingTalkLogo = new File(jenkins.rootDir, 'userContent/login_dingtalk_logo.png').bytes
PluginServletFilter.addFilter(new LocalLoginPageFilter(dingTalkLogo))
println 'Jenkins local logout and login page configured'
