import hudson.ExtensionList
import hudson.util.PluginServletFilter
import io.jenkins.plugins.localization.support.LocalizationContributor
import jenkins.model.Jenkins
import org.jvnet.localizer.ResourceBundleHolder

import jakarta.servlet.Filter
import jakarta.servlet.FilterChain
import jakarta.servlet.FilterConfig
import jakarta.servlet.ServletException
import jakarta.servlet.ServletRequest
import jakarta.servlet.ServletResponse
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import jakarta.servlet.http.HttpServletResponseWrapper

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStreamWriter
import java.io.PrintWriter
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

class ManageJenkinsTranslation extends LocalizationContributor {
    private final File resources

    ManageJenkinsTranslation(File resources) {
        this.resources = resources
    }

    private URL fileUrl(String name) {
        def f = new File(resources, name)
        return f.isFile() ? f.toURI().toURL() : null
    }

    @Override
    URL getResource(String path) {
        def files = [
            'hudson/model/ManageJenkinsAction/index_zh_CN.properties'                 : 'manage-jenkins_zh_CN.properties',
            'hudson/model/Messages_zh_CN.properties'                                  : 'hudson-messages_zh_CN.properties',
            'jenkins/model/Messages_zh_CN.properties'                                 : 'jenkins-messages_zh_CN.properties',
            'jenkins/model/Jenkins/login_zh_CN.properties'                            : 'jenkins-login_zh_CN.properties',
            'hudson/security/Messages_zh_CN.properties'                               : 'hudson-security_zh_CN.properties',
            'jenkins/appearance/Messages_zh_CN.properties'                            : 'jenkins-appearance_zh_CN.properties',
            'jenkins/agents/Messages_zh_CN.properties'                                : 'jenkins-agents_zh_CN.properties',
            'com/cloudbees/plugins/credentials/Messages_zh_CN.properties'             : 'credentials_zh_CN.properties',
            'com/michelin/cio/hudson/plugins/rolestrategy/Messages_zh_CN.properties'  : 'role-strategy_zh_CN.properties',
            'org/jenkinsci/plugins/scriptsecurity/scripts/Messages_zh_CN.properties'  : 'script-security_zh_CN.properties',
        ]
        def file = files[path]
        return file != null ? fileUrl(file) : null
    }

    @Override
    URL getPluginResource(String path, hudson.PluginWrapper plugin) {
        def hit = getResource(path)
        if (hit != null) {
            return hit
        }
        if (plugin != null && plugin.shortName == 'workflow-job' && path == 'org/jenkinsci/plugins/workflow/job/WorkflowJob/sidepanel_zh_CN.properties') {
            return fileUrl('workflow-job/sidepanel_zh_CN.properties')
        }
        return null
    }
}

class ManageZhInjectFilter implements Filter {
    private static final String MARKER = 'martech-manage-zh-inline'

    private static final LinkedHashMap REPLACEMENTS = new LinkedHashMap()
    static {
        REPLACEMENTS.put('In-process Script Approval', '进程内脚本审批')
        REPLACEMENTS.put('About Jenkins', '关于 Jenkins')
        REPLACEMENTS.put('Manage Old Data', '管理旧数据')
        REPLACEMENTS.put('System Configuration', '系统配置')
        REPLACEMENTS.put('Status Information', '状态信息')
        REPLACEMENTS.put('Tools and Actions', '工具和操作')
        REPLACEMENTS.put('Troubleshooting', '故障排查')
        REPLACEMENTS.put('Uncategorized', '未分类')
        REPLACEMENTS.put('Credential Providers', '凭据提供者')
        REPLACEMENTS.put('Role Management', '角色管理')
        REPLACEMENTS.put('Configure the look and feel of Jenkins.', '配置 Jenkins 的外观与风格。')
        REPLACEMENTS.put('Configure the look and feel of Jenkins', '配置 Jenkins 的外观与风格。')
        REPLACEMENTS.put('Add, remove, and configure cloud instances to provision agents on-demand.', '添加、删除并配置云实例，按需提供代理节点。')
        REPLACEMENTS.put('Secure Jenkins; define who is allowed to access/use the system.', '保护 Jenkins；定义谁可以访问/使用系统。')
        REPLACEMENTS.put('Configure the credential providers and types', '配置凭据提供者与类型')
        REPLACEMENTS.put('Configure credentials ', '配置凭据')
        REPLACEMENTS.put('Configure credentials', '配置凭据')
        REPLACEMENTS.put('Handle permissions by creating roles and assigning them to users/groups', '通过创建角色并分配给用户/组来管理权限')
        REPLACEMENTS.put('Allows a Jenkins administrator to review proposed scripts (written e.g. in Groovy) which run inside the Jenkins process and so could bypass security restrictions.', '允许 Jenkins 管理员审查拟在 Jenkins 进程内运行的脚本（例如 Groovy），此类脚本可能绕过安全限制。')
        REPLACEMENTS.put('scripts pending approval.', '个脚本待审批。')
        REPLACEMENTS.put('script pending approval.', '个脚本待审批。')
        REPLACEMENTS.put('signatures pending approval.', '个签名待审批。')
        REPLACEMENTS.put('signature pending approval.', '个签名待审批。')
        REPLACEMENTS.put('classpath entries pending approval.', '个类路径条目待审批。')
        REPLACEMENTS.put('classpath entry pending approval.', '个类路径条目待审批。')
        REPLACEMENTS.put('dangerous signatures', '个危险签名')
        REPLACEMENTS.put('previously approved which ought not have been.', '此前已批准但本不应批准。')
        REPLACEMENTS.put('Appearance', '外观')
        REPLACEMENTS.put('Credentials', '凭据')
        REPLACEMENTS.put('Clouds', '云')
        REPLACEMENTS.put('Security', '安全')
        REPLACEMENTS.put('Plugins', '插件')
        REPLACEMENTS.put('Other', '其他')
    }

    private static final String STYLE_AND_SCRIPT = '''
<style id="martech-manage-zh-inline-css">
a[href*="scriptApproval"],
a[href*="scriptApproval"] .jenkins-management-apps__title,
a[href*="scriptApproval"] dt,
a[href*="scriptApproval"] h3 {
  color: #d32f2f !important;
  font-weight: 700 !important;
}
a[href*="scriptApproval"] {
  outline: 2px solid #d32f2f !important;
  outline-offset: 4px !important;
  background: rgba(211,47,47,0.10) !important;
  border-radius: 8px !important;
}
a[href*="scriptApproval"] .jenkins-management-apps__description,
a[href*="scriptApproval"] dd,
a[href*="scriptApproval"] p,
a[href*="scriptApproval"] font[color="red"] {
  color: #b71c1c !important;
}
</style>
'''

    @Override void init(FilterConfig filterConfig) {}
    @Override void destroy() {}

    @Override
    void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        if (!(request instanceof HttpServletRequest) || !(response instanceof HttpServletResponse)) {
            chain.doFilter(request, response)
            return
        }
        HttpServletRequest req = (HttpServletRequest) request
        HttpServletResponse rsp = (HttpServletResponse) response
        if (!'GET'.equalsIgnoreCase(req.getMethod())) {
            chain.doFilter(request, response)
            return
        }
        String uri = req.getRequestURI() ?: ''
        int q = uri.indexOf('?')
        if (q >= 0) {
            uri = uri.substring(0, q)
        }
        if (!(uri == '/manage' || uri == '/manage/' || uri.endsWith('/manage') || uri.endsWith('/manage/'))) {
            chain.doFilter(request, response)
            return
        }
        def buf = new ManageZhBuffer(rsp)
        chain.doFilter(request, buf)
        byte[] bytes = buf.getBytes()
        String contentType = buf.contentType
        if (contentType == null || !contentType.contains('text/html') || bytes.length == 0) {
            if (bytes.length > 0 && !rsp.isCommitted()) {
                rsp.getOutputStream().write(bytes)
            }
            return
        }
        Charset cs = StandardCharsets.UTF_8
        if (contentType.contains('charset=')) {
            try {
                cs = Charset.forName(contentType.substring(contentType.indexOf('charset=') + 8).trim())
            } catch (ignored) {
            }
        }
        String html = new String(bytes, cs)
        if (!html.contains(MARKER)) {
            REPLACEMENTS.each { from, to ->
                html = html.replace(from as String, to as String)
            }
            if (html.contains('</head>')) {
                html = html.replace('</head>', STYLE_AND_SCRIPT + '<!--' + MARKER + '--></head>')
            } else {
                html = html + '<!--' + MARKER + '-->'
            }
            bytes = html.getBytes(cs)
            rsp.setContentLength(bytes.length)
        }
        if (!rsp.isCommitted()) {
            rsp.getOutputStream().write(bytes)
        }
    }
}

class ManageZhBuffer extends HttpServletResponseWrapper {
    private final ByteArrayOutputStream buffer = new ByteArrayOutputStream()
    private PrintWriter writer
    String contentType

    ManageZhBuffer(HttpServletResponse response) {
        super(response)
    }

    @Override
    void setContentType(String type) {
        this.contentType = type
        super.setContentType(type)
    }

    @Override
    String getContentType() {
        return contentType != null ? contentType : super.getContentType()
    }

    @Override
    PrintWriter getWriter() {
        if (writer == null) {
            writer = new PrintWriter(new OutputStreamWriter(buffer, StandardCharsets.UTF_8))
        }
        return writer
    }

    @Override
    jakarta.servlet.ServletOutputStream getOutputStream() {
        return new jakarta.servlet.ServletOutputStream() {
            @Override boolean isReady() { return true }
            @Override void setWriteListener(jakarta.servlet.WriteListener writeListener) {}
            @Override void write(int b) { buffer.write(b) }
            @Override void write(byte[] b, int off, int len) { buffer.write(b, off, len) }
        }
    }

    byte[] getBytes() {
        if (writer != null) {
            writer.flush()
        }
        return buffer.toByteArray()
    }
}

def resources = new File(Jenkins.get().rootDir, 'init.groovy.d/localization')
if (!new File(resources, 'manage-jenkins_zh_CN.properties').isFile()) {
    throw new IllegalStateException('Missing Manage Jenkins zh_CN resource bundle')
}

ExtensionList.lookup(LocalizationContributor).removeAll { it.class.name.contains('ManageJenkinsTranslation') }
ExtensionList.lookup(LocalizationContributor).add(new ManageJenkinsTranslation(resources))
try {
    ResourceBundleHolder.clearCache()
} catch (Throwable ignored) {
}

if (System.getProperty('martech.manageZhFilter') != '1') {
    PluginServletFilter.addFilter(new ManageZhInjectFilter())
    System.setProperty('martech.manageZhFilter', '1')
}

println 'zh-cn-admin-ui: LocalizationContributor + inline manage-zh filter ready'
