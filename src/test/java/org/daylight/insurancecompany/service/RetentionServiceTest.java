package org.daylight.insurancecompany.service;

import org.daylight.insurancecompany.documents.AuditLog;
import org.daylight.insurancecompany.dto.LifecycleStatus;
import org.daylight.insurancecompany.dto.RetentionAction;
import org.daylight.insurancecompany.entity.Dataset;
import org.daylight.insurancecompany.entity.RetentionRule;
import org.daylight.insurancecompany.repositories.mongodb.AuditLogRepository;
import org.daylight.insurancecompany.repositories.postgresql.DatasetRepository;
import org.daylight.insurancecompany.repositories.postgresql.RetentionRuleRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RetentionServiceTest {
    @Mock
    private DatasetRepository datasetRepository;
    @Mock
    private RetentionRuleRepository retentionRuleRepository;
    @Mock
    private AuditLogRepository auditLogRepository;

    private RetentionService retentionService;
    private final Instant now = Instant.parse("2026-12-19T10:00:00Z");

    @BeforeEach
    void setUp() {
        retentionService = new RetentionService(
                datasetRepository, retentionRuleRepository, auditLogRepository);
    }

    private RetentionRule rule(String category, int days, RetentionAction action) {
        return RetentionRule.builder()
                .id(1L)
                .category(category)
                .daysToKeep(days)
                .action(action)
                .build();
    }

    private Dataset dataset(String category, Instant lastAccessedAt) {
        return Dataset.builder()
                .id(1L)
                .name("Набор")
                .category(category)
                .status(LifecycleStatus.ACTIVE)
                .lastAccessedAt(lastAccessedAt)
                .build();
    }

    @Test
    void archivesExpiredDatasets() {
        Dataset expired = dataset("Убытки", now.minus(400, ChronoUnit.DAYS));
        when(retentionRuleRepository.findAll()).thenReturn(List.of(rule("Убытки", 365, RetentionAction.ARCHIVE)));
        when(datasetRepository.findAll()).thenReturn(List.of(expired));

        int changed = retentionService.applyExpiredRules(now);

        assertThat(changed).isEqualTo(1);
        assertThat(expired.getStatus()).isEqualTo(LifecycleStatus.ARCHIVED);
        verify(datasetRepository).save(expired);
        ArgumentCaptor<AuditLog> log = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditLogRepository).save(log.capture());
        assertThat(log.getValue().getDetails()).containsEntry("event", "RETENTION_AUTO_ARCHIVED");
    }

    @Test
    void deleteRuleOnlyRequestsDeletion() {
        Dataset expired = dataset("Клиентская база", now.minus(800, ChronoUnit.DAYS));
        when(retentionRuleRepository.findAll()).thenReturn(List.of(rule("Клиентская база", 365, RetentionAction.DELETE)));
        when(datasetRepository.findAll()).thenReturn(List.of(expired));

        int changed = retentionService.applyExpiredRules(now);

        assertThat(changed).isEqualTo(1);
        assertThat(expired.getStatus()).isEqualTo(LifecycleStatus.DELETE_REQUESTED);
        verify(auditLogRepository).save(any(AuditLog.class));
    }

    @Test
    void skipsFreshAndArchivedDatasets() {
        Dataset fresh = dataset("Полисы КАСКО", now.minus(10, ChronoUnit.DAYS));
        Dataset alreadyArchived = dataset("Полисы КАСКО", now.minus(500, ChronoUnit.DAYS));
        alreadyArchived.setStatus(LifecycleStatus.ARCHIVED);
        when(retentionRuleRepository.findAll()).thenReturn(List.of(rule("Полисы КАСКО", 365, RetentionAction.ARCHIVE)));
        when(datasetRepository.findAll()).thenReturn(List.of(fresh, alreadyArchived));

        int changed = retentionService.applyExpiredRules(now);

        assertThat(changed).isZero();
        assertThat(fresh.getStatus()).isEqualTo(LifecycleStatus.ACTIVE);
        verify(datasetRepository, times(0)).save(any(Dataset.class));
    }
}
