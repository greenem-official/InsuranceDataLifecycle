package org.daylight.insurancecompany.service;

import lombok.RequiredArgsConstructor;
import org.daylight.insurancecompany.documents.AuditLog;
import org.daylight.insurancecompany.dto.AuditAction;
import org.daylight.insurancecompany.dto.LifecycleStatus;
import org.daylight.insurancecompany.dto.RetentionAction;
import org.daylight.insurancecompany.entity.Dataset;
import org.daylight.insurancecompany.entity.RetentionRule;
import org.daylight.insurancecompany.repositories.mongodb.AuditLogRepository;
import org.daylight.insurancecompany.repositories.postgresql.DatasetRepository;
import org.daylight.insurancecompany.repositories.postgresql.RetentionRuleRepository;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class RetentionService {
    private final DatasetRepository datasetRepository;
    private final RetentionRuleRepository retentionRuleRepository;
    private final AuditLogRepository auditLogRepository;

    @Scheduled(fixedDelayString = "${app.retention.check-interval-ms:3600000}",
            initialDelayString = "${app.retention.initial-delay-ms:60000}")
    @Transactional
    public void applyExpiredRules() {
        applyExpiredRules(Instant.now());
    }

    @Transactional
    public int applyExpiredRules(Instant now) {
        List<RetentionRule> rules = retentionRuleRepository.findAll();
        if (rules.isEmpty()) {
            return 0;
        }

        Map<String, RetentionRule> byCategory = new HashMap<>();
        for (RetentionRule rule : rules) {
            if (rule.getCategory() != null && rule.getDaysToKeep() != null && rule.getDaysToKeep() > 0) {
                byCategory.put(rule.getCategory().trim().toLowerCase(), rule);
            }
        }

        int changed = 0;
        for (Dataset dataset : datasetRepository.findAll()) {
            if (dataset.getStatus() != LifecycleStatus.ACTIVE
                    || dataset.getCategory() == null
                    || dataset.getLastAccessedAt() == null) {
                continue;
            }
            RetentionRule rule = byCategory.get(dataset.getCategory().trim().toLowerCase());
            if (rule == null) {
                continue;
            }
            long daysWithoutAccess = ChronoUnit.DAYS.between(dataset.getLastAccessedAt(), now);
            if (daysWithoutAccess <= rule.getDaysToKeep()) {
                continue;
            }

            boolean archive = rule.getAction() != RetentionAction.DELETE;
            LifecycleStatus target = archive ? LifecycleStatus.ARCHIVED : LifecycleStatus.DELETE_REQUESTED;
            dataset.setStatus(target);
            datasetRepository.save(dataset);

            auditLogRepository.save(AuditLog.builder()
                    .timestamp(now)
                    .userId(0L)
                    .action(AuditAction.EDIT)
                    .details(Map.of(
                            "event", archive ? "RETENTION_AUTO_ARCHIVED" : "RETENTION_AUTO_DELETE_REQUESTED",
                            "datasetId", dataset.getId(),
                            "category", rule.getCategory(),
                            "daysToKeep", rule.getDaysToKeep(),
                            "newStatus", target.name()
                    ))
                    .build());
            changed++;
        }
        return changed;
    }
}
