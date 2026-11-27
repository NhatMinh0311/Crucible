package dev.crucible.learning.application;

import dev.crucible.learning.domain.ClassMemberEntity;
import dev.crucible.learning.infrastructure.persistence.ClassMemberRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
public class UserAutoEnrollService {

    private static final Logger log = LoggerFactory.getLogger(UserAutoEnrollService.class);
    private final ClassMemberRepository classMemberRepository;

    public UserAutoEnrollService(ClassMemberRepository classMemberRepository) {
        this.classMemberRepository = classMemberRepository;
    }

    /**
     * Tự động liên kết tài khoản người dùng đăng nhập vào các lớp có email trùng khớp (không gắn dòng thứ hai
     * nếu tài khoản đã có trong lớp), đồng thời đồng bộ locale khi người dùng đổi ngôn ngữ (AC-L1.5, BR-M3.05, BR-M3.24).
     */
    @Transactional
    public int autoEnrollByEmail(String email, UUID userId, String locale) {
        if (userId == null) {
            return 0;
        }
        String normalizedLocale = ClassMemberEntity.normalizeLocale(locale);
        int linkedCount = 0;
        if (email != null && !email.isBlank()) {
            String normalizedEmail = email.trim().toLowerCase();
            linkedCount = classMemberRepository.linkUserIdByEmail(normalizedEmail, userId, normalizedLocale, Instant.now());
            if (linkedCount > 0) {
                log.info("Auto-enrolled user {} to {} class(es)", userId, linkedCount);
            }
        }
        classMemberRepository.updateLocaleByUserId(userId, normalizedLocale);
        return linkedCount;
    }

    @Transactional
    public int autoEnrollByEmail(String email, UUID userId) {
        return autoEnrollByEmail(email, userId, "vi");
    }
}
