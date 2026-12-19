package org.daylight.insurancecompany.service;

import org.daylight.insurancecompany.config.StorageProperties;
import org.daylight.insurancecompany.documents.BackupMetadata;
import org.daylight.insurancecompany.dto.BackupType;
import org.daylight.insurancecompany.entity.Dataset;
import org.daylight.insurancecompany.entity.User;
import org.daylight.insurancecompany.repositories.mongodb.AuditLogRepository;
import org.daylight.insurancecompany.repositories.mongodb.BackupMetadataRepository;
import org.daylight.insurancecompany.repositories.postgresql.DatasetRepository;
import org.daylight.insurancecompany.repositories.postgresql.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BackupFileRestoreTest {
    @Mock
    private DatasetRepository datasetRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private BackupMetadataRepository backupMetadataRepository;
    @Mock
    private AuditLogRepository auditLogRepository;

    @TempDir
    Path tempDir;

    @Test
    void restoresDatasetFileFromBackup() throws Exception {
        StorageProperties props = new StorageProperties();
        props.setDataDir(tempDir.resolve("files").toString());
        props.setBackupDir(tempDir.resolve("backups").toString());
        FileStorageService fileStorageService = new FileStorageService(props);
        BackupService backupService = new BackupService(
                datasetRepository, userRepository, backupMetadataRepository, auditLogRepository, fileStorageService);

        String storageKey = "dataset-file.csv";
        byte[] csv = "id;name\n1;Иванов\n".getBytes(StandardCharsets.UTF_8);
        Files.createDirectories(tempDir.resolve("files"));
        Files.write(tempDir.resolve("files").resolve(storageKey), csv);

        User owner = User.builder().id(1L).email("owner@test").fullName("Владелец").build();
        Dataset dataset = Dataset.builder()
                .id(1L)
                .owner(owner)
                .name("Клиентская база")
                .category("Клиентская база")
                .sizeMb(BigDecimal.ONE)
                .recordCount(1L)
                .checksumMd5("md5")
                .retentionDays(365)
                .lastAccessedAt(Instant.now())
                .storageKey(storageKey)
                .build();

        when(datasetRepository.findAll()).thenReturn(List.of(dataset), List.of());
        when(backupMetadataRepository.findAllByOrderByCreatedAtDesc()).thenReturn(List.of());
        when(backupMetadataRepository.save(any(BackupMetadata.class))).thenAnswer(inv -> {
            BackupMetadata backup = inv.getArgument(0);
            backup.setId("b1");
            return backup;
        });
        when(userRepository.findById(1L)).thenReturn(Optional.of(owner));
        when(userRepository.findByEmail("owner@test")).thenReturn(Optional.of(owner));
        when(datasetRepository.save(any(Dataset.class))).thenAnswer(inv -> inv.getArgument(0));

        BackupMetadata backup = backupService.createBackup(BackupType.FULL, 1L);
        assertThat(backup.getSnapshot()).extracting(BackupMetadata.DatasetSnapshotItem::getStorageKey)
                .containsExactly(storageKey);
        assertThat(Files.exists(tempDir.resolve("backups").resolve("b1").resolve(storageKey))).isTrue();

        Files.delete(tempDir.resolve("files").resolve(storageKey));
        when(backupMetadataRepository.findById("b1")).thenReturn(Optional.of(backup));

        int restored = backupService.restoreFromBackup("b1", 1L);

        assertThat(restored).isEqualTo(1);
        ArgumentCaptor<Dataset> saved = ArgumentCaptor.forClass(Dataset.class);
        verify(datasetRepository).save(saved.capture());
        assertThat(saved.getValue().getStorageKey()).isEqualTo(storageKey);
        assertThat(Files.readAllBytes(tempDir.resolve("files").resolve(storageKey))).isEqualTo(csv);
    }
}
