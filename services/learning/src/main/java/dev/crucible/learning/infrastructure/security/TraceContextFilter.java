package dev.crucible.learning.infrastructure.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Bộ lọc trích xuất trace-id từ header W3C Trace Context (traceparent) và gắn vào MDC trước bước xác thực
 * để mọi log và phản hồi lỗi (kể cả 401 UNAUTHENTICATED) đều mang đúng traceId (CR-DOC-02 mục 6.1).
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceContextFilter extends OncePerRequestFilter {

    private static final Pattern TRACEPARENT_PATTERN = Pattern.compile(
            "^([0-9a-fA-F]{2})-([0-9a-fA-F]{32})-([0-9a-fA-F]{16})-([0-9a-fA-F]{2})(?:-.*)?$"
    );
    private static final String ZERO_TRACE_ID = "00000000000000000000000000000000";
    private static final String ZERO_PARENT_ID = "0000000000000000";

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String traceId = resolveTraceId(request);
        MDC.put("traceId", traceId);
        MDC.put("trace_id", traceId);
        request.setAttribute("traceId", traceId);
        try {
            filterChain.doFilter(request, response);
        } finally {
            MDC.remove("traceId");
            MDC.remove("trace_id");
        }
    }

    public static String resolveTraceId(HttpServletRequest request) {
        if (request != null) {
            Object attr = request.getAttribute("traceId");
            if (attr instanceof String s && !s.isBlank()) {
                return s;
            }
            String extracted = extractFromTraceparent(request.getHeader("traceparent"));
            if (extracted != null) {
                return extracted;
            }
        }
        String mdcTrace = MDC.get("traceId");
        if (mdcTrace != null && !mdcTrace.isBlank()) {
            return mdcTrace;
        }
        mdcTrace = MDC.get("trace_id");
        if (mdcTrace != null && !mdcTrace.isBlank()) {
            return mdcTrace;
        }
        return UUID.randomUUID().toString().replace("-", "");
    }

    public static String extractFromTraceparent(String traceparent) {
        if (traceparent == null || traceparent.isBlank()) {
            return null;
        }
        Matcher matcher = TRACEPARENT_PATTERN.matcher(traceparent.trim());
        if (!matcher.matches()) {
            return null;
        }
        String version = matcher.group(1).toLowerCase();
        String traceId = matcher.group(2).toLowerCase();
        String parentId = matcher.group(3).toLowerCase();
        if ("ff".equals(version) || ZERO_TRACE_ID.equals(traceId) || ZERO_PARENT_ID.equals(parentId)) {
            return null;
        }
        return traceId;
    }
}
