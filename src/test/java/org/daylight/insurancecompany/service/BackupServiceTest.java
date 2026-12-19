package org.daylight.insurancecompany.service;

import org.daylight.insurancecompany.documents.AuditLog;
import org.daylight.insurancecompany.documents.BackupMetadata;
import org.daylight.insurancecompany.dto.BackupType;
import org.daylight.insurancecompany.entity.Dataset;
import org.daylight.insurancecompany.repositories.mongodb.AuditLogRepository;
import org.daylight.insurancecompany.repositories.mongodb.BackupMetadataRepository;
import org.daylight.insurancecompany.repositories.postgresql.DatasetRepository;
import org.daylight.insurancecompany.repositories.postgresql.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BackupServiceTest {
    @Mock
    private DatasetRepository datasetRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private BackupMetadataRepository backupMetadataRepository;
    @Mock
    private AuditLogRepository auditLogRepository;
    @Mock
    private FileStorageService fileStorageService;

    private BackupService backupService;

    @BeforeEach
    void setUp() {
        backupService = new BackupService(
                datasetRepository, userRepository, backupMetadataRepository, auditLogRepository, fileStorageService);
        when(backupMetadataRepository.save(any(BackupMetadata.class))).thenAnswer(inv -> {
            BackupMetadata backup = inv.getArgument(0);
            backup.setId("b1");
            return backup;
        });
    }

    private Dataset dataset(String name, Instant lastAccessedAt) {
        return Dataset.builder()
                .id(1L)
                .name(name)
                .category("Полисы")
                .sizeMb(BigDecimal.TEN)
                .recordCount(100L)
                .checksumMd5("md5")
                .retentionDays(365)
                .lastAccessedAt(lastAccessedAt)
                .build();
    }

    @Test
    void incrementalBackupContainsOnlyChangedDatasets() {
        Instant now = Instant.now();
        Dataset old = dataset("Старый", now.minus(5, ChronoUnit.DAYS));
        Dataset changed = dataset("Новый", now);
        BackupMetadata previous = BackupMetadata.builder()
                .id("b0")
                .createdAt(now.minus(1, ChronoUnit.DAYS))
                .type(BackupType.FULL)
                .build();
        when(datasetRepository.findAll()).thenReturn(List.of(old, changed));
        when(backupMetadataRepository.findAllByOrderByCreatedAtDesc()).thenReturn(List.of(previous));

        BackupMetadata result = backupService.createBackup(BackupType.INCREMENTAL, 1L);

        assertThat(result.getType()).isEqualTo(BackupType.INCREMENTAL);
        assertThat(result.getItemCount()).isEqualTo(1);
        assertThat(result.getSnapshot())
                .extracting(BackupMetadata.DatasetSnapshotItem::getName)
                .containsExactly("Новый");
        verify(auditLogRepository).save(any(AuditLog.class));
    }

    @Test
    void incrementalBackupWithoutChangesIsEmpty() {
        Instant now = Instant.now();
        Dataset old = dataset("Старый", now.minus(5, ChronoUnit.DAYS));
        BackupMetadata previous = BackupMetadata.builder()
                .id("b0")
                .createdAt(now.minus(1, ChronoUnit.DAYS))
                .type(BackupType.FULL)
                .build();
        when(datasetRepository.findAll()).thenReturn(List.of(old));
        when(backupMetadataRepository.findAllByOrderByCreatedAtDesc()).thenReturn(List.of(previous));

        BackupMetadata result = backupService.createBackup(BackupType.INCREMENTAL, 1L);

        assertThat(result.getType()).isEqualTo(BackupType.INCREMENTAL);
        assertThat(result.getItemCount()).isZero();
    }

    @Test
    void firstIncrementalBackupIsStoredAsFull() {
        Dataset first = dataset("Первый", Instant.now());
        when(datasetRepository.findAll()).thenReturn(List.of(first));
        when(backupMetadataRepository.findAllByOrderByCreatedAtDesc()).thenReturn(List.of());

        BackupMetadata result = backupService.createBackup(BackupType.INCREMENTAL, 1L);

        assertThat(result.getType()).isEqualTo(BackupType.FULL);
        assertThat(result.getItemCount()).isEqualTo(1);
    }
}
