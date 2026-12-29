package dev.crucible.learning.application;

import dev.crucible.learning.domain.*;
import dev.crucible.learning.infrastructure.persistence.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Phát hiện bất đồng bộ 4 loại tín hiệu gian lận trong kỳ thi (L09, AC-L3.1, BR-M3.19):
 * - VARIANT_LEAK: nhập giá trị tham số biến thể của thí sinh khác trong cùng kỳ thi
 * - LARGE_PASTE: dòng lệnh có cờ pasted = true (> 200 ký tự)
 * - COMMAND_SIMILARITY: chuỗi >= 4 lệnh chuẩn hóa liên tiếp giống hệt thí sinh khác trong cùng kỳ thi
 * - DUAL_IP: phiên tương tác mở từ 2 địa chỉ IP khác nhau trong khoảng thời gian ngắn (<= 30 phút)
 */
@Service
public class CheatingDetectionService {

    private static final Logger log = LoggerFactory.getLogger(CheatingDetectionService.class);
    private static final int MIN_VARIANT_VALUE_LENGTH = 4;
    private static final int SIMILARITY_WINDOW_SIZE = 4;
    private static final Duration DUAL_IP_WINDOW = Duration.ofMinutes(30);

    private final LearningAttemptRepository learningAttemptRepository;
    private final CheatingSignalRepository cheatingSignalRepository;
    private final ExamTerminalConnectionRepository connectionRepository;
    private final ExamTerminalCommandRepository commandRepository;

    public CheatingDetectionService(LearningAttemptRepository learningAttemptRepository,
                                    CheatingSignalRepository cheatingSignalRepository,
                                    ExamTerminalConnectionRepository connectionRepository,
                                    ExamTerminalCommandRepository commandRepository) {
        this.learningAttemptRepository = learningAttemptRepository;
        this.cheatingSignalRepository = cheatingSignalRepository;
        this.connectionRepository = connectionRepository;
        this.commandRepository = commandRepository;
    }

    @Transactional
    public boolean onTerminalConnected(LearningAttemptEntity attempt, String mode, String clientIp, Instant connectedAt) {
        if (attempt.getContextType() != AttemptContextType.EXAM) {
            return false;
        }
        if (!"INTERACTIVE".equalsIgnoreCase(mode) || clientIp == null || clientIp.isBlank()) {
            return false;
        }
        String ip = clientIp.trim();
        Instant ts = connectedAt != null ? connectedAt : Instant.now();

        List<ExamTerminalConnectionEntity> previous = connectionRepository
                .findByAttemptIdOrderByConnectedAtDesc(attempt.getAttemptId());
        connectionRepository.save(new ExamTerminalConnectionEntity(
                attempt.getContextId(), attempt.getAttemptId(), attempt.getUserId(), ip, ts
        ));

        for (ExamTerminalConnectionEntity prev : previous) {
            if (!ip.equals(prev.getClientIp())
                    && Duration.between(prev.getConnectedAt(), ts).abs().compareTo(DUAL_IP_WINDOW) <= 0) {
                if (!cheatingSignalRepository.existsByExamIdAndUserIdAndSignalType(
                        attempt.getContextId(), attempt.getUserId(), CheatingSignalType.DUAL_IP)) {
                    Map<String, Object> evidence = new LinkedHashMap<>();
                    evidence.put("firstIp", prev.getClientIp());
                    evidence.put("secondIp", ip);
                    evidence.put("firstConnectedAt", prev.getConnectedAt().toString());
                    evidence.put("secondConnectedAt", ts.toString());
                    cheatingSignalRepository.save(new CheatingSignalEntity(
                            attempt.getContextId(), attempt.getUserId(), attempt.getAttemptId(),
                            CheatingSignalType.DUAL_IP, evidence, ts
                    ));
                    log.info("Detected DUAL_IP signal examId={} attemptId={}", attempt.getContextId(), attempt.getAttemptId());
                    return true;
                }
                break;
            }
        }
        return false;
    }

    @Transactional
    public boolean onTerminalInputLine(LearningAttemptEntity attempt, String line, boolean pasted, Instant enteredAt) {
        if (attempt.getContextType() != AttemptContextType.EXAM || line == null || line.isBlank()) {
            return false;
        }
        Instant ts = enteredAt != null ? enteredAt : Instant.now();
        UUID examId = attempt.getContextId();
        boolean detectedAny = false;

        // 1. LARGE_PASTE
        if (pasted) {
            Map<String, Object> evidence = new LinkedHashMap<>();
            evidence.put("lineLength", line.length());
            evidence.put("snippet", line.length() > 240 ? line.substring(0, 240) + "..." : line);
            evidence.put("enteredAt", ts.toString());
            cheatingSignalRepository.save(new CheatingSignalEntity(
                    examId, attempt.getUserId(), attempt.getAttemptId(),
                    CheatingSignalType.LARGE_PASTE, evidence, ts
            ));
            detectedAny = true;
        }

        // 2. VARIANT_LEAK (AC-L3.1, BR-M3.19)
        if (detectVariantLeak(attempt, line, ts)) {
            detectedAny = true;
        }

        // 3. COMMAND_SIMILARITY (cửa sổ trượt >= 4 lệnh chuẩn hóa liên tiếp giống hệt thí sinh khác)
        String normalized = normalizeCommand(line);
        if (!normalized.isBlank()) {
            commandRepository.save(new ExamTerminalCommandEntity(
                    examId, attempt.getAttemptId(), attempt.getUserId(), normalized, ts
            ));
            if (detectCommandSimilarity(attempt, ts)) {
                detectedAny = true;
            }
        }

        return detectedAny;
    }

    private boolean detectVariantLeak(LearningAttemptEntity attempt, String line, Instant ts) {
        UUID examId = attempt.getContextId();
        Set<String> ownValues = new HashSet<>();
        if (attempt.getVariantValues() != null) {
            for (String v : attempt.getVariantValues().values()) {
                if (v != null && !v.isBlank()) {
                    ownValues.add(v.trim());
                }
            }
        }

        List<LearningAttemptEntity> peers = learningAttemptRepository
                .findByContextTypeAndContextIdIn(AttemptContextType.EXAM, List.of(examId));

        for (LearningAttemptEntity peer : peers) {
            if (peer.getUserId().equals(attempt.getUserId()) || peer.getVariantValues() == null) {
                continue;
            }
            for (Map.Entry<String, String> entry : peer.getVariantValues().entrySet()) {
                String peerVal = entry.getValue() != null ? entry.getValue().trim() : "";
                if (peerVal.length() < MIN_VARIANT_VALUE_LENGTH || ownValues.contains(peerVal)) {
                    continue;
                }
                if (line.contains(peerVal)) {
                    Map<String, Object> evidence = new LinkedHashMap<>();
                    evidence.put("paramName", entry.getKey());
                    evidence.put("leakedValue", peerVal);
                    evidence.put("sourceUserId", peer.getUserId().toString());
                    evidence.put("line", line.length() > 240 ? line.substring(0, 240) + "..." : line);
                    cheatingSignalRepository.save(new CheatingSignalEntity(
                            examId, attempt.getUserId(), attempt.getAttemptId(),
                            CheatingSignalType.VARIANT_LEAK, evidence, ts
                    ));
                    log.info("Detected VARIANT_LEAK signal examId={} attemptId={} param={}",
                            examId, attempt.getAttemptId(), entry.getKey());
                    return true;
                }
            }
        }
        return false;
    }

    private boolean detectCommandSimilarity(LearningAttemptEntity attempt, Instant ts) {
        UUID examId = attempt.getContextId();
        if (cheatingSignalRepository.existsByExamIdAndUserIdAndSignalType(
                examId, attempt.getUserId(), CheatingSignalType.COMMAND_SIMILARITY)) {
            return false;
        }
        List<ExamTerminalCommandEntity> allCommands = commandRepository.findByExamIdOrderByIdAsc(examId);
        Map<UUID, List<String>> byUser = new LinkedHashMap<>();
        for (ExamTerminalCommandEntity cmd : allCommands) {
            byUser.computeIfAbsent(cmd.getUserId(), k -> new ArrayList<>()).add(cmd.getNormalizedLine());
        }
        List<String> ownCmds = byUser.getOrDefault(attempt.getUserId(), List.of());
        if (ownCmds.size() < SIMILARITY_WINDOW_SIZE) {
            return false;
        }
        List<String> recentWindow = ownCmds.subList(ownCmds.size() - SIMILARITY_WINDOW_SIZE, ownCmds.size());

        for (Map.Entry<UUID, List<String>> entry : byUser.entrySet()) {
            if (entry.getKey().equals(attempt.getUserId())) {
                continue;
            }
            List<String> peerCmds = entry.getValue();
            if (peerCmds.size() < SIMILARITY_WINDOW_SIZE) {
                continue;
            }
            if (Collections.indexOfSubList(peerCmds, recentWindow) >= 0) {
                Map<String, Object> evidence = new LinkedHashMap<>();
                evidence.put("matchedUserId", entry.getKey().toString());
                evidence.put("windowSize", SIMILARITY_WINDOW_SIZE);
                evidence.put("commands", List.copyOf(recentWindow));
                cheatingSignalRepository.save(new CheatingSignalEntity(
                        examId, attempt.getUserId(), attempt.getAttemptId(),
                        CheatingSignalType.COMMAND_SIMILARITY, evidence, ts
                ));
                log.info("Detected COMMAND_SIMILARITY signal examId={} attemptId={}", examId, attempt.getAttemptId());
                return true;
            }
        }
        return false;
    }

    static String normalizeCommand(String line) {
        return line == null ? "" : line.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }
}
