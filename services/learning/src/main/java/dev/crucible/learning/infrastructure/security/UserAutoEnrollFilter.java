package dev.crucible.learning.infrastructure.security;

import dev.crucible.learning.application.UserAutoEnrollService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Optional;
import java.util.UUID;

/**
 * Bộ lọc tự động liên kết user_id, locale, joined_at cho thành viên lớp học và đồng bộ locale
 * ngay khi người dùng đã xác thực gửi bất kỳ yêu cầu nào (BR-M3.05, BR-M3.24, AC-L1.5).
 */
@Component
public class UserAutoEnrollFilter extends OncePerRequestFilter {

    private final UserContext userContext;
    private final UserAutoEnrollService userAutoEnrollService;

    public UserAutoEnrollFilter(UserContext userContext, UserAutoEnrollService userAutoEnrollService) {
        this.userContext = userContext;
        this.userAutoEnrollService = userAutoEnrollService;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        Optional<UUID> userIdOpt = userContext.getUserId();
        if (userIdOpt.isPresent()) {
            String email = userContext.getEmail().orElse(null);
            userAutoEnrollService.autoEnrollByEmail(email, userIdOpt.get(), userContext.getLocale());
        }
        filterChain.doFilter(request, response);
    }
}
