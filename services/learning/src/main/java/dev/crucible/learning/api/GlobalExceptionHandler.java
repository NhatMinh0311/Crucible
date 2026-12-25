package dev.crucible.learning.api;

import dev.crucible.learning.infrastructure.security.TraceContextFilter;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(ProblemException.class)
    public ResponseEntity<Object> handleProblem(ProblemException ex, WebRequest request) {
        return buildProblemResponse(
                ex.getStatus(), ex.getCode(), ex.getDetail(), resolveTraceId(request), ex.getExtensions()
        );
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Object> handleTypeMismatch(MethodArgumentTypeMismatchException ex, WebRequest request) {
        String detail = "Tham số '" + ex.getName() + "' không đúng định dạng";
        return buildProblemResponse(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", detail, resolveTraceId(request));
    }

    @ExceptionHandler(MultipartException.class)
    public ResponseEntity<Object> handleMultipartException(MultipartException ex, WebRequest request) {
        String traceId = resolveTraceId(request);
        if (ex instanceof MaxUploadSizeExceededException || isPayloadTooLarge(ex)) {
            return buildProblemResponse(HttpStatus.PAYLOAD_TOO_LARGE, "PAYLOAD_TOO_LARGE",
                    "Kích thước tệp tải lên vượt quá giới hạn cho phép (2 MB)", traceId);
        }
        return buildProblemResponse(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED",
                "Yêu cầu tải tệp không hợp lệ hoặc thiếu phần 'file'", traceId);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<Object> handleDataIntegrityViolation(DataIntegrityViolationException ex, WebRequest request) {
        String traceId = resolveTraceId(request);
        String msg = collectExceptionMessages(ex).toLowerCase(Locale.ROOT);
        if (msg.contains("uk_classes_code")) {
            return buildProblemResponse(HttpStatus.CONFLICT, "CLASS_CODE_ALREADY_EXISTS", "Mã lớp học đã tồn tại", traceId);
        }
        if (msg.contains("uk_class_member_email_lower")
                || msg.contains("uk_class_member_student_id")
                || msg.contains("uk_class_member_user")) {
            return buildProblemResponse(HttpStatus.CONFLICT, "MEMBER_ALREADY_EXISTS",
                    "Thành viên với email hoặc mã số sinh viên đã có trong lớp", traceId);
        }
        if (msg.contains("uk_learning_attempts_number")) {
            return buildProblemResponse(HttpStatus.CONFLICT, "ATTEMPT_STATE_CONFLICT",
                    "Yêu cầu tạo lượt làm bài bị xung đột đồng thời, vui lòng thử lại", traceId);
        }
        log.error("Data integrity violation [traceId={}]: {}", traceId, ex.getMessage(), ex);
        return buildProblemResponse(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL", "Lỗi nội bộ", traceId);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Object> handleUnexpected(Exception ex, WebRequest request) {
        String traceId = resolveTraceId(request);
        log.error("Unhandled exception [traceId={}]: {}", traceId, ex.getMessage(), ex);
        return buildProblemResponse(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL", "Lỗi nội bộ", traceId);
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
                                                                  HttpHeaders headers,
                                                                  HttpStatusCode status,
                                                                  WebRequest request) {
        String message = ex.getBindingResult().getAllErrors().isEmpty()
                ? "Lỗi dữ liệu đầu vào"
                : ex.getBindingResult().getAllErrors().getFirst().getDefaultMessage();
        return buildProblemResponse(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", message, resolveTraceId(request));
    }

    @Override
    protected ResponseEntity<Object> handleMaxUploadSizeExceededException(MaxUploadSizeExceededException ex,
                                                                          HttpHeaders headers,
                                                                          HttpStatusCode status,
                                                                          WebRequest request) {
        return buildProblemResponse(HttpStatus.PAYLOAD_TOO_LARGE, "PAYLOAD_TOO_LARGE",
                "Kích thước tệp tải lên vượt quá giới hạn cho phép (2 MB)", resolveTraceId(request));
    }

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception ex,
                                                             Object body,
                                                             HttpHeaders headers,
                                                             HttpStatusCode statusCode,
                                                             WebRequest request) {
        HttpStatus status = HttpStatus.resolve(statusCode.value());
        if (status == null) {
            status = HttpStatus.INTERNAL_SERVER_ERROR;
        }
        String code = mapStatusToCode(status);
        String detail = ex != null && ex.getMessage() != null && status.is4xxClientError()
                ? defaultDetailForStatus(status)
                : "Lỗi nội bộ";
        return buildProblemResponse(status, code, detail, resolveTraceId(request));
    }

    private ResponseEntity<Object> buildProblemResponse(HttpStatus status, String code, String detail, String traceId) {
        return buildProblemResponse(status, code, detail, traceId, Map.of());
    }

    private ResponseEntity<Object> buildProblemResponse(HttpStatus status,
                                                        String code,
                                                        String detail,
                                                        String traceId,
                                                        Map<String, Object> extensions) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "about:blank");
        body.put("title", status.getReasonPhrase());
        body.put("status", status.value());
        body.put("code", code);
        body.put("detail", detail);
        body.put("traceId", traceId);
        if (extensions != null && !extensions.isEmpty()) {
            extensions.forEach((k, v) -> {
                if (v != null && !body.containsKey(k)) {
                    body.put(k, v);
                }
            });
        }
        return ResponseEntity.status(status)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_PROBLEM_JSON_VALUE)
                .body(body);
    }

    private static String mapStatusToCode(HttpStatus status) {
        return switch (status) {
            case BAD_REQUEST -> "VALIDATION_FAILED";
            case UNAUTHORIZED -> "UNAUTHENTICATED";
            case FORBIDDEN -> "FORBIDDEN";
            case NOT_FOUND -> "NOT_FOUND";
            case METHOD_NOT_ALLOWED -> "METHOD_NOT_ALLOWED";
            case PAYLOAD_TOO_LARGE -> "PAYLOAD_TOO_LARGE";
            case UNPROCESSABLE_CONTENT -> "VALIDATION_FAILED";
            case TOO_MANY_REQUESTS -> "RATE_LIMITED";
            default -> "INTERNAL";
        };
    }

    private static String defaultDetailForStatus(HttpStatus status) {
        return switch (status) {
            case BAD_REQUEST -> "Yêu cầu sai cú pháp hoặc không đúng lược đồ";
            case UNAUTHORIZED -> "Thiếu hoặc sai token";
            case FORBIDDEN -> "Không có quyền thực hiện thao tác";
            case NOT_FOUND -> "Không tìm thấy đường dẫn hoặc tài nguyên";
            case METHOD_NOT_ALLOWED -> "Phương thức HTTP không được hỗ trợ ở đường dẫn này";
            case PAYLOAD_TOO_LARGE -> "Kích thước tệp tải lên vượt quá giới hạn cho phép (2 MB)";
            default -> status.getReasonPhrase();
        };
    }

    private static boolean isPayloadTooLarge(Throwable ex) {
        Throwable curr = ex;
        while (curr != null) {
            String msg = curr.getMessage();
            String cls = curr.getClass().getName();
            if (cls.contains("SizeLimitExceeded") || cls.contains("FileSizeLimitExceeded")
                    || (msg != null && msg.toLowerCase(Locale.ROOT).contains("maximum upload size"))) {
                return true;
            }
            curr = curr.getCause();
        }
        return false;
    }

    private static String collectExceptionMessages(Throwable ex) {
        StringBuilder sb = new StringBuilder();
        Throwable curr = ex;
        while (curr != null) {
            if (curr.getMessage() != null) {
                sb.append(curr.getMessage()).append(' ');
            }
            curr = curr.getCause();
        }
        return sb.toString();
    }

    private String resolveTraceId(WebRequest request) {
        if (request != null) {
            String traceparent = request.getHeader("traceparent");
            String extracted = TraceContextFilter.extractFromTraceparent(traceparent);
            if (extracted != null) {
                MDC.put("traceId", extracted);
                MDC.put("trace_id", extracted);
                return extracted;
            }
        }
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            HttpServletRequest servletRequest = attrs.getRequest();
            String traceId = TraceContextFilter.resolveTraceId(servletRequest);
            MDC.put("traceId", traceId);
            MDC.put("trace_id", traceId);
            return traceId;
        }
        String traceId = TraceContextFilter.resolveTraceId(null);
        MDC.put("traceId", traceId);
        MDC.put("trace_id", traceId);
        return traceId;
    }
}
