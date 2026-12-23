package dev.crucible.learning.application;

import dev.crucible.learning.domain.EmailOutboxEntity;
import dev.crucible.learning.domain.EmailOutboxStatus;
import dev.crucible.learning.infrastructure.persistence.EmailOutboxRepository;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;

/**
 * Tác vụ định kỳ đọc bảng {@code email_outbox}, kết xuất mẫu theo {@code locale} của người nhận
 * và gửi qua SMTP / Mailpit (L15, P05, AC-P2.4, BR-M3.24, CR-MOD-M3 mục 8).
 */
@Component
public class EmailOutboxSenderTask {

    private static final Logger log = LoggerFactory.getLogger(EmailOutboxSenderTask.class);
    private static final int BATCH_SIZE = 50;

    private final EmailOutboxRepository emailOutboxRepository;
    private final NotificationTemplateRenderer templateRenderer;
    private final JavaMailSender mailSender;
    private final TransactionTemplate transactionTemplate;
    private final String mailFrom;
    private final int maxRetries;

    public EmailOutboxSenderTask(EmailOutboxRepository emailOutboxRepository,
                                 NotificationTemplateRenderer templateRenderer,
                                 JavaMailSender mailSender,
                                 TransactionTemplate transactionTemplate,
                                 @Value("${crucible.notifications.mail-from:noreply@crucible.local}") String mailFrom,
                                 @Value("${crucible.notifications.max-email-retries:5}") int maxRetries) {
        this.emailOutboxRepository = emailOutboxRepository;
        this.templateRenderer = templateRenderer;
        this.mailSender = mailSender;
        this.transactionTemplate = transactionTemplate;
        this.mailFrom = mailFrom;
        this.maxRetries = Math.max(1, maxRetries);
    }

    @Scheduled(
            fixedDelayString = "${crucible.notifications.email-send-interval:5s}",
            initialDelayString = "${crucible.notifications.email-send-interval:5s}"
    )
    @SchedulerLock(name = "learning_email_outbox_sender", lockAtMostFor = "PT2M", lockAtLeastFor = "PT2S")
    public void runScheduled() {
        processPendingEmails();
    }

    public int processPendingEmails() {
        List<EmailOutboxEntity> pending = emailOutboxRepository.findByStatusOrderByCreatedAtAsc(
                EmailOutboxStatus.PENDING, PageRequest.of(0, BATCH_SIZE)
        );
        int sentCount = 0;
        for (EmailOutboxEntity email : pending) {
            if (sendSingleEmail(email)) {
                sentCount++;
            }
        }
        return sentCount;
    }

    private boolean sendSingleEmail(EmailOutboxEntity email) {
        try {
            NotificationTemplateRenderer.RenderedMessage rendered = templateRenderer.renderByKey(
                    email.getTemplateKey(),
                    email.getLocale(),
                    email.getVariables()
            );
            SimpleMailMessage message = new SimpleMailMessage();
            message.setFrom(mailFrom);
            message.setTo(email.getRecipientEmail());
            message.setSubject(rendered.title());
            message.setText(rendered.body());

            mailSender.send(message);

            transactionTemplate.executeWithoutResult(status -> emailOutboxRepository.findById(email.getId()).ifPresent(e -> {
                e.setStatus(EmailOutboxStatus.SENT);
                e.setSentAt(Instant.now());
                e.setLastError(null);
                emailOutboxRepository.save(e);
            }));
            return true;
        } catch (MailException | IllegalArgumentException ex) {
            log.warn("Failed to send outbox email id={} template={} locale={}: {}",
                    email.getId(), email.getTemplateKey(), email.getLocale(), ex.getMessage());
            transactionTemplate.executeWithoutResult(status -> emailOutboxRepository.findById(email.getId()).ifPresent(e -> {
                int nextRetry = e.getRetryCount() + 1;
                e.setRetryCount(nextRetry);
                e.setLastError(ex.getMessage());
                if (nextRetry >= maxRetries) {
                    e.setStatus(EmailOutboxStatus.FAILED);
                }
                emailOutboxRepository.save(e);
            }));
            return false;
        }
    }
}
