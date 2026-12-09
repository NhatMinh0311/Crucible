package dev.crucible.learning.domain;

/**
 * Toàn bộ các loại sự kiện thông báo và email của M3 theo CR-DOC-11 mục 8.2 và CR-MOD-M3 (BR-M3.24).
 */
public enum NotificationType {

    ASSIGNMENT_CREATED(true),
    ASSIGNMENT_DUE_SOON(false),
    ASSIGNMENT_EXTENSION_GRANTED(true),
    EXAM_SCHEDULED(true),
    EXAM_STARTING_SOON(true),
    EXAM_RESERVATION_SHORTFALL(true),
    EXAM_RESCHEDULE_SHORTFALL(true),
    EXAM_EXTRA_TIME_GRANTED(false),
    EXAM_GRADES_PUBLISHED(true),
    INCIDENT_REPORT_DECIDED(true),
    REGRADE_DECIDED(true),
    REGRADE_SUBMITTED(false),
    INCIDENT_PROPOSED(false),
    EXTRA_TIME_PROPOSED(false);

    private final boolean sendEmail;

    NotificationType(boolean sendEmail) {
        this.sendEmail = sendEmail;
    }

    public boolean isSendEmail() {
        return sendEmail;
    }

    public String titleKey() {
        return "notifications.templates." + name() + ".title";
    }

    public String bodyKey() {
        return "notifications.templates." + name() + ".body";
    }
}
