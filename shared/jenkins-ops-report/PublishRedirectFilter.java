package martech.ops;

import hudson.util.PluginServletFilter;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.FilterConfig;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

/**
 * 把原生「带参数构建 /build」入口改成我们的发布页：GET /build → /publish/。
 * 侧栏只保留一个「发布」（customize-build-now 改名后的原生链接），不再多挂一行。
 * POST /build、/buildWithParameters 不动，兼容 API。
 */
public final class PublishRedirectFilter implements Filter {
    private static volatile boolean installed;

    public static synchronized void install() throws ServletException {
        if (installed) {
            return;
        }
        PluginServletFilter.addFilter(new PublishRedirectFilter());
        installed = true;
    }

    @Override
    public void init(FilterConfig filterConfig) {
    }

    @Override
    public void destroy() {
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        if (!(request instanceof HttpServletRequest) || !(response instanceof HttpServletResponse)) {
            chain.doFilter(request, response);
            return;
        }
        HttpServletRequest req = (HttpServletRequest) request;
        HttpServletResponse rsp = (HttpServletResponse) response;
        if (!"GET".equalsIgnoreCase(req.getMethod()) && !"HEAD".equalsIgnoreCase(req.getMethod())) {
            chain.doFilter(request, response);
            return;
        }
        String uri = req.getRequestURI() == null ? "" : req.getRequestURI();
        if (!isBuildForm(uri)) {
            chain.doFilter(request, response);
            return;
        }
        String target = publishUrl(uri);
        String qs = req.getQueryString();
        // 丢掉 delay=0sec 之类；发布页自己管参数
        if (qs != null && !qs.isEmpty() && qs.contains("ENV=")) {
            target = target + (target.contains("?") ? "&" : "?") + qs;
        }
        rsp.setStatus(HttpServletResponse.SC_FOUND);
        rsp.setHeader("Location", target);
    }

    /** .../job/name/build 或 .../buildWithParameters（可带尾斜杠） */
    static boolean isBuildForm(String uri) {
        if (uri == null || uri.isEmpty() || !uri.contains("/job/")) {
            return false;
        }
        int q = uri.indexOf('?');
        if (q >= 0) {
            uri = uri.substring(0, q);
        }
        while (uri.endsWith("/") && uri.length() > 1) {
            uri = uri.substring(0, uri.length() - 1);
        }
        return uri.endsWith("/build") || uri.endsWith("/buildWithParameters");
    }

    static String publishUrl(String uri) {
        int q = uri.indexOf('?');
        if (q >= 0) {
            uri = uri.substring(0, q);
        }
        while (uri.endsWith("/") && uri.length() > 1) {
            uri = uri.substring(0, uri.length() - 1);
        }
        if (uri.endsWith("/buildWithParameters")) {
            return uri.substring(0, uri.length() - "/buildWithParameters".length()) + "/publish/";
        }
        if (uri.endsWith("/build")) {
            return uri.substring(0, uri.length() - "/build".length()) + "/publish/";
        }
        return uri + "/publish/";
    }
}
