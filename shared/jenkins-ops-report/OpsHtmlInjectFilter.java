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
import jakarta.servlet.http.HttpServletResponseWrapper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/**
 * 全站 HTML 注入过滤器：
 * 1. 所有常规 text/html GET 页面注入 /userContent/martech-zh-global.js（解决 PageDecorator 在部分布局或未生效时全站失配问题）。
 * 2. 任务首页/目录页及发布/运维/配置文件页额外注入 martech-stage-align.js 与 /martech-ops/script。
 * 严格跳过 AJAX、wfapi、流式控制台日志与静态资源。幂等。
 */
public final class OpsHtmlInjectFilter implements Filter {
    private static final String ZH_MARKER = "martech-zh-global.js";
    private static final String OPS_MARKER = "/martech-ops/script";
    private static final String ZH_TAG =
            "<script src=\"%s/userContent/martech-zh-global.js?v=4\"></script>";
    private static final String OPS_TAG =
            "<script src=\"%s/userContent/martech-stage-align.js?v=7\"></script>"
                    + "<script src=\"%s/martech-ops/script\"></script>";
    private static volatile boolean installed;

    public static synchronized void install() throws ServletException {
        if (installed) {
            return;
        }
        PluginServletFilter.addFilter(new OpsHtmlInjectFilter());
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
        if (!"GET".equalsIgnoreCase(req.getMethod())) {
            chain.doFilter(request, response);
            return;
        }
        if ("XMLHttpRequest".equalsIgnoreCase(req.getHeader("X-Requested-With"))) {
            chain.doFilter(request, response);
            return;
        }
        String uri = req.getRequestURI() == null ? "" : req.getRequestURI();
        int q = uri.indexOf('?');
        if (q >= 0) {
            uri = uri.substring(0, q);
        }
        boolean jobIndex = isJobIndexPage(uri);
        if (!jobIndex && shouldSkipGlobal(uri)) {
            chain.doFilter(request, response);
            return;
        }
        BufferingResponse buf = new BufferingResponse(rsp);
        chain.doFilter(request, buf);
        byte[] bytes = buf.getBytes();
        if (bytes.length == 0) {
            return;
        }
        String contentType = buf.getContentType();
        if (contentType == null || !contentType.toLowerCase(java.util.Locale.ROOT).contains("text/html")) {
            if (!rsp.isCommitted()) {
                rsp.getOutputStream().write(bytes);
            }
            return;
        }
        Charset cs = resolveCharset(contentType, buf.getCharacterEncoding());
        String html = new String(bytes, cs);
        int headEnd = html.indexOf("</head>");
        if (headEnd >= 0) {
            String head = html.substring(0, headEnd);
            String root = req.getContextPath() == null ? "" : req.getContextPath();
            StringBuilder inject = new StringBuilder();
            if (!head.contains(ZH_MARKER)) {
                inject.append(ZH_TAG.replace("%s", root));
            }
            if (jobIndex && !head.contains(OPS_MARKER)) {
                inject.append(OPS_TAG.replace("%s", root));
            }
            if (inject.length() > 0) {
                html = html.substring(0, headEnd) + inject + html.substring(headEnd);
                bytes = html.getBytes(cs);
                rsp.setContentLength(bytes.length);
            } else if (buf.capturedContentLength >= 0) {
                rsp.setContentLengthLong(buf.capturedContentLength);
            }
        } else if (buf.capturedContentLength >= 0) {
            rsp.setContentLengthLong(buf.capturedContentLength);
        }
        if (!rsp.isCommitted()) {
            rsp.getOutputStream().write(bytes);
        }
    }

    private static Charset resolveCharset(String contentType, String fallbackEncoding) {
        if (contentType != null) {
            String lower = contentType.toLowerCase(java.util.Locale.ROOT);
            int idx = lower.indexOf("charset=");
            if (idx >= 0) {
                String raw = contentType.substring(idx + 8).trim();
                int semi = raw.indexOf(';');
                if (semi >= 0) {
                    raw = raw.substring(0, semi).trim();
                }
                raw = raw.replace("\"", "").replace("'", "").trim();
                if (!raw.isEmpty()) {
                    try {
                        return Charset.forName(raw);
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        if (fallbackEncoding != null && !fallbackEncoding.isEmpty()) {
            try {
                return Charset.forName(fallbackEncoding);
            } catch (Exception ignored) {
            }
        }
        return StandardCharsets.UTF_8;
    }

    /** 跳过静态资源、API、AJAX 片段、流式或大体积原始日志，只拦截完整 HTML 页面。 */
    static boolean shouldSkipGlobal(String uri) {
        if (uri == null || uri.isEmpty()) {
            return true;
        }
        if (uri.contains("/static/")
                || uri.contains("/adjuncts/")
                || uri.contains("/userContent/")
                || uri.contains("/plugin/")
                || uri.contains("/images/")
                || uri.contains("/assets/")
                || uri.contains("/theme/")
                || uri.contains("/wfapi")
                || uri.contains("/api/")
                || uri.contains("/ajax")
                || uri.contains("/crumbIssuer")
                || uri.contains("/descriptorByName")
                || uri.contains("/descriptor/")
                || uri.contains("/ws/")
                || uri.contains("/artifact/")
                || uri.contains("/consoleText")
                || uri.contains("/consoleFull")
                || uri.contains("/logText/")
                || uri.contains("/progressive")
                || uri.contains("/autoComplete")
                || uri.contains("/search/suggest")
                || uri.contains("/buildHistory/")
                || uri.contains("/executors")
                || uri.contains("/martech-ops/")
                || uri.contains("/login-dingtalk.png")
                || uri.endsWith(".js")
                || uri.endsWith(".css")
                || uri.endsWith(".png")
                || uri.endsWith(".svg")
                || uri.endsWith(".ico")
                || uri.endsWith(".json")
                || uri.endsWith(".xml")
                || uri.endsWith(".txt")) {
            return true;
        }
        // Form validation endpoints like /.../checkName
        int slash = uri.lastIndexOf('/');
        if (slash >= 0 && uri.substring(slash + 1).startsWith("check")) {
            return true;
        }
        return false;
    }

    /** Match /job/name or /job/name/ only (optional context path prefix). */
    static boolean isJobIndexPage(String uri) {
        if (uri == null || uri.isEmpty()) {
            return false;
        }
        int q = uri.indexOf('?');
        if (q >= 0) {
            uri = uri.substring(0, q);
        }
        if (uri.contains("/wfapi")
                || uri.contains("/api/")
                || uri.contains("/ajax")
                || uri.contains("/pipeline-syntax")
                || uri.contains("/descriptorByName")
                || uri.contains("/build")
                || uri.contains("/configure")
                || uri.contains("/ws/")
                || uri.contains("/artifact")
                || uri.contains("/console")
                || uri.contains("/ops-report")
                || uri.contains("/martech-ops")) {
            return false;
        }
        // 任务首页 + 发布/运维/配置文件页都要注侧栏精简脚本
        if (uri.matches("(?:.*/job/[^/]+)+/(publish|ops-panel|config-file)/?")) {
            return true;
        }
        // .../job/<name> or .../job/<name>/
        return uri.matches("(?:.*/job/[^/]+)+/?");
    }

    private static final class BufferingResponse extends HttpServletResponseWrapper {
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        private PrintWriter writer;
        private String contentType;
        long capturedContentLength = -1L;

        BufferingResponse(HttpServletResponse response) {
            super(response);
        }

        @Override
        public void setContentLength(int len) {
            this.capturedContentLength = len;
        }

        @Override
        public void setContentLengthLong(long len) {
            this.capturedContentLength = len;
        }

        @Override
        public void setHeader(String name, String value) {
            if ("Content-Length".equalsIgnoreCase(name)) {
                try {
                    this.capturedContentLength = Long.parseLong(value);
                } catch (NumberFormatException ignored) {
                }
                return;
            }
            super.setHeader(name, value);
        }

        @Override
        public void addHeader(String name, String value) {
            if ("Content-Length".equalsIgnoreCase(name)) {
                try {
                    this.capturedContentLength = Long.parseLong(value);
                } catch (NumberFormatException ignored) {
                }
                return;
            }
            super.addHeader(name, value);
        }

        @Override
        public void setContentType(String type) {
            this.contentType = type;
            super.setContentType(type);
        }

        @Override
        public String getContentType() {
            return contentType != null ? contentType : super.getContentType();
        }

        @Override
        public PrintWriter getWriter() {
            if (writer == null) {
                writer = new PrintWriter(new OutputStreamWriter(buffer, StandardCharsets.UTF_8));
            }
            return writer;
        }

        @Override
        public jakarta.servlet.ServletOutputStream getOutputStream() {
            return new jakarta.servlet.ServletOutputStream() {
                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setWriteListener(jakarta.servlet.WriteListener writeListener) {
                }

                @Override
                public void write(int b) {
                    buffer.write(b);
                }

                @Override
                public void write(byte[] b, int off, int len) {
                    buffer.write(b, off, len);
                }
            };
        }

        byte[] getBytes() {
            if (writer != null) {
                writer.flush();
            }
            return buffer.toByteArray();
        }
    }
}
