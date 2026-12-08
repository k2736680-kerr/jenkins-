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
 * Injects /martech-ops/script into HTML pages when PageDecorator header.jelly is skipped
 * (common with some Jenkins UI layouts). Idempotent.
 */
public final class OpsHtmlInjectFilter implements Filter {
    private static final String MARKER = "martech-stage-align.js";
    private static final String TAG =
            "<script src=\"%s/userContent/martech-stage-align.js\"></script>"
                    + "<script src=\"%s/martech-ops/script\"></script>";
    private static final String MANAGE_TAG =
            "<script src=\"%s/userContent/martech-stage-align.js\" charset=\"UTF-8\" defer></script>";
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
        String uri = req.getRequestURI() == null ? "" : req.getRequestURI();
        String root = req.getContextPath();
        boolean managePage = uri.equals(root + "/manage") || uri.equals(root + "/manage/");
        // Buffer the job index and Manage Jenkins pages. Skip wfapi / build pages / AJAX —
        // buffering those is a common cause of Stage View intermittently vanishing.
        if (!managePage && !isJobIndexPage(uri)) {
            chain.doFilter(request, response);
            return;
        }
        BufferingResponse buf = new BufferingResponse(rsp);
        chain.doFilter(request, buf);
        byte[] bytes = buf.getBytes();
        String contentType = buf.getContentType();
        if (contentType == null || !contentType.contains("text/html") || bytes.length == 0) {
            if (bytes.length > 0 && !rsp.isCommitted()) {
                rsp.getOutputStream().write(bytes);
            }
            return;
        }
        Charset cs = StandardCharsets.UTF_8;
        if (contentType.contains("charset=")) {
            try {
                cs = Charset.forName(contentType.substring(contentType.indexOf("charset=") + 8).trim());
            } catch (Exception ignored) {
            }
        }
        String html = new String(bytes, cs);
        if ((!managePage || buf.getStatus() == HttpServletResponse.SC_OK)
                && !html.contains(MARKER) && html.contains("</head>")) {
            String script = managePage ? MANAGE_TAG : TAG;
            html = html.replace("</head>", script.replace("%s", root) + "</head>");
            bytes = html.getBytes(cs);
            rsp.setContentLength(bytes.length);
        }
        if (!rsp.isCommitted()) {
            rsp.getOutputStream().write(bytes);
        }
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
        // .../job/<name> or .../job/<name>/
        return uri.matches(".*/job/[^/]+/?");
    }

    private static final class BufferingResponse extends HttpServletResponseWrapper {
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        private PrintWriter writer;
        private String contentType;

        BufferingResponse(HttpServletResponse response) {
            super(response);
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
