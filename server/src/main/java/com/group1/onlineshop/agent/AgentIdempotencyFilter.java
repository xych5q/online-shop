package com.group1.onlineshop.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 商户级幂等缓存（T5）：只对 Agent+ 的 2xx POST 响应做缓存与重放。
 *
 * <p>4xx/5xx 不缓存，便于重试；同键不同请求体返回 409 request_not_idempotent；
 * 命中重放时带 Idempotent-Replayed: true。鉴权或版本不合法的请求直接放行给
 * {@link AgentAuthInterceptor} 返回 401/400，不进入幂等缓存。
 */
public class AgentIdempotencyFilter extends OncePerRequestFilter {

    private record Entry(String requestHash, int status, String contentType, byte[] body) {
    }

    private final String apiKey;
    private final String apiVersion;
    private final ObjectMapper objectMapper;
    private final Map<String, Entry> cache = new ConcurrentHashMap<>();
    private final Map<String, Object> keyLocks = new ConcurrentHashMap<>();

    public AgentIdempotencyFilter(
            @Value("${app.agent.api-key:}") String apiKey,
            @Value("${app.agent.api-version:2026-11-19}") String apiVersion,
            ObjectMapper objectMapper) {
        this.apiKey = apiKey;
        this.apiVersion = apiVersion;
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        if (!"POST".equalsIgnoreCase(request.getMethod()) || !AgentPaths.isProtected(path)) {
            return true;
        }
        String expected = "Bearer " + apiKey;
        if (apiKey == null || apiKey.isBlank() || !expected.equals(request.getHeader("Authorization"))) {
            return true;
        }
        if (!apiVersion.equals(request.getHeader("API-Version"))) {
            return true;
        }
        String key = request.getHeader("Idempotency-Key");
        return key == null || key.isBlank() || key.length() > 255;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String key = request.getHeader("Idempotency-Key");
        CachedBodyHttpServletRequest cachedRequest = new CachedBodyHttpServletRequest(request);
        String requestHash = sha256(cachedRequest.getBody());
        Object lock = keyLocks.computeIfAbsent(key, k -> new Object());

        synchronized (lock) {
            Entry existing = cache.get(key);
            if (existing != null) {
                if (!existing.requestHash().equals(requestHash)) {
                    writeConflict(response);
                    return;
                }
                writeReplay(response, existing);
                return;
            }

            CachedBodyHttpServletResponse cachedResponse = new CachedBodyHttpServletResponse(response);
            filterChain.doFilter(cachedRequest, cachedResponse);
            if (cachedResponse.getStatus() >= 200 && cachedResponse.getStatus() < 300) {
                cache.put(key, new Entry(requestHash, cachedResponse.getStatus(),
                        cachedResponse.getContentType(), cachedResponse.getBody()));
            }
        }
    }

    /** 清空缓存，供测试与演示重置使用。 */
    public void clear() {
        cache.clear();
        keyLocks.clear();
    }

    private void writeReplay(HttpServletResponse response, Entry entry) throws IOException {
        response.setStatus(entry.status());
        if (entry.contentType() != null) {
            response.setContentType(entry.contentType());
        }
        response.setHeader("Idempotent-Replayed", "true");
        response.setContentLength(entry.body().length);
        response.getOutputStream().write(entry.body());
        response.getOutputStream().flush();
    }

    private void writeConflict(HttpServletResponse response) throws IOException {
        response.setStatus(HttpStatus.CONFLICT.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        AgentErrorResponse error = AgentErrorResponse.of(
                "invalid_request", "request_not_idempotent",
                "同一 Idempotency-Key 的请求体与首次请求不一致", "$.headers.Idempotency-Key");
        objectMapper.writeValue(response.getOutputStream(), error);
        response.getOutputStream().flush();
    }

    private static String sha256(byte[] body) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(body);
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    /** 请求体可读多次：先读出全文供哈希计算，再把同一字节流交回后续控制器。 */
    private static final class CachedBodyHttpServletRequest extends HttpServletRequestWrapper {
        private final byte[] body;

        CachedBodyHttpServletRequest(HttpServletRequest request) throws IOException {
            super(request);
            this.body = request.getInputStream().readAllBytes();
        }

        byte[] getBody() {
            return body;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream in = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public boolean isFinished() {
                    return in.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener readListener) {
                }

                @Override
                public int read() {
                    return in.read();
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
        }

        @Override
        public int getContentLength() {
            return body.length;
        }

        @Override
        public long getContentLengthLong() {
            return body.length;
        }
    }

    /** 捕获 2xx 响应体用于重放，同时原样写回真实响应。 */
    private static final class CachedBodyHttpServletResponse extends HttpServletResponseWrapper {
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        private ServletOutputStream outputStream;
        private PrintWriter writer;

        CachedBodyHttpServletResponse(HttpServletResponse response) {
            super(response);
        }

        byte[] getBody() {
            if (writer != null) {
                writer.flush();
            }
            return buffer.toByteArray();
        }

        @Override
        public ServletOutputStream getOutputStream() throws IOException {
            if (outputStream == null) {
                ServletOutputStream delegate = super.getOutputStream();
                outputStream = new ServletOutputStream() {
                    @Override
                    public boolean isReady() {
                        return true;
                    }

                    @Override
                    public void setWriteListener(WriteListener writeListener) {
                    }

                    @Override
                    public void write(int b) throws IOException {
                        buffer.write(b);
                        delegate.write(b);
                    }
                };
            }
            return outputStream;
        }

        @Override
        public PrintWriter getWriter() throws IOException {
            if (writer == null) {
                writer = new PrintWriter(
                        new java.io.OutputStreamWriter(getOutputStream(), StandardCharsets.UTF_8), true);
            }
            return writer;
        }
    }
}
