package org.daylight.insurancecompany.service;

import org.daylight.insurancecompany.config.EcologyProperties;
import org.daylight.insurancecompany.documents.AuditLog;
import org.daylight.insurancecompany.dto.EcologyReportDto;
import org.daylight.insurancecompany.entity.Dataset;
import org.daylight.insurancecompany.entity.MetricsHistory;
import org.daylight.insurancecompany.repositories.mongodb.AuditLogRepository;
import org.daylight.insurancecompany.repositories.postgresql.DatasetRepository;
import org.daylight.insurancecompany.repositories.postgresql.MetricsHistoryRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EcologyServiceTest {
    @Mock
    private DatasetRepository datasetRepository;
    @Mock
    private MetricsHistoryRepository metricsHistoryRepository;
    @Mock
    private AuditLogRepository auditLogRepository;

    private EcologyService ecologyService;

    @BeforeEach
    void setUp() {
        ecologyService = new EcologyService(
                datasetRepository, metricsHistoryRepository, auditLogRepository, new EcologyProperties());
    }

    @Test
    void calculatesFreshDatasetIndex() {
        Dataset dataset = Dataset.builder()
                .id(1L)
                .name("КАСКО полисы 2025")
                .category("Полисы КАСКО")
                .sizeMb(BigDecimal.valueOf(4.12))
                .recordCount(28000L)
                .checksumMd5("abc")
                .lastAccessedAt(Instant.now())
                .build();
        when(datasetRepository.findById(1L)).thenReturn(Optional.of(dataset));
        when(datasetRepository.findByChecksumMd5("abc")).thenReturn(List.of(dataset));
        when(metricsHistoryRepository.save(any(MetricsHistory.class))).thenAnswer(inv -> inv.getArgument(0));

        EcologyReportDto report = ecologyService.evaluateAndSave(1L, 10L, 0.1071, 0.3980);

        assertThat(report.getVolumeMetric()).isEqualTo(0.004);
        assertThat(report.getRedundancyMetric()).isEqualTo(0.0375);
        assertThat(report.getRelevanceMetric()).isEqualTo(0.0);
        assertThat(report.getQualityMetric()).isEqualTo(0.1592);
        assertThat(report.getIntegralIndex()).isEqualTo(0.9481);
        assertThat(report.getCompressibilityMetric()).isEqualTo(0.0);
        assertThat(report.getMandatoryFieldMetric()).isEqualTo(0.398);
        assertThat(report.getDaysSinceLastAccess()).isGreaterThanOrEqualTo(0);
        assertThat(report.getRecommendations())
                .extracting(EcologyReportDto.RecommendationDto::getAction)
                .containsExactly("DELETE_DUPLICATES", "FIX_QUALITY");
        verify(metricsHistoryRepository).save(any(MetricsHistory.class));
        verify(auditLogRepository).save(any(AuditLog.class));
    }

    @Test
    void staleDatasetGetsZeroStaleScore() {
        Dataset dataset = Dataset.builder()
                .id(4L)
                .name("Клиентская база CRM")
                .category("Клиентская база")
                .sizeMb(BigDecimal.valueOf(3.47))
                .recordCount(28000L)
                .checksumMd5("def")
                .lastAccessedAt(Instant.now().minus(800, ChronoUnit.DAYS))
                .build();
        when(datasetRepository.findById(4L)).thenReturn(Optional.of(dataset));
        when(datasetRepository.findByChecksumMd5("def")).thenReturn(List.of(dataset));
        when(metricsHistoryRepository.save(any(MetricsHistory.class))).thenAnswer(inv -> inv.getArgument(0));

        EcologyReportDto report = ecologyService.evaluateAndSave(4L, 10L, 0.1071, 0.3966);

        assertThat(report.getVolumeMetric()).isEqualTo(0.0034);
        assertThat(report.getStaleMetric()).isEqualTo(1.0);
        assertThat(report.getRelevanceMetric()).isEqualTo(0.4973);
        assertThat(report.getIntegralIndex()).isEqualTo(0.8241);
        assertThat(report.getRecommendations())
                .extracting(EcologyReportDto.RecommendationDto::getAction)
                .contains("ARCHIVE_STALE", "FIX_QUALITY");
    }

    @Test
    void usesStoredCsvMetricsAndDiagnostics() {
        Dataset dataset = Dataset.builder()
                .id(5L)
                .name("Архив убытков")
                .category("Убытки")
                .sizeMb(BigDecimal.valueOf(4.43))
                .recordCount(22400L)
                .checksumMd5("xyz")
                .lastAccessedAt(Instant.now().minus(800, ChronoUnit.DAYS))
                .retentionDays(365)
                .duplicateRowRatio(0.1071)
                .missingFieldRatio(0.4045)
                .compressibilityRatio(0.75)
                .domainViolationRatio(0.12)
                .anomalyRatio(0.08)
                .versionRowRatio(0.05)
                .build();
        when(datasetRepository.findById(5L)).thenReturn(Optional.of(dataset));
        when(datasetRepository.findByChecksumMd5("xyz")).thenReturn(List.of(dataset));
        when(metricsHistoryRepository.save(any(MetricsHistory.class))).thenAnswer(inv -> inv.getArgument(0));

        EcologyReportDto report = ecologyService.evaluateAndSave(5L, 10L);

        assertThat(report.getDuplicatesMetric()).isEqualTo(0.1071);
        assertThat(report.getRedundancyMetric()).isEqualTo(0.1975);
        assertThat(report.getRelevanceMetric()).isEqualTo(1.0);
        assertThat(report.getQualityMetric()).isEqualTo(0.2218);
        assertThat(report.getIntegralIndex()).isEqualTo(0.6344);
        assertThat(report.getCompressibilityMetric()).isEqualTo(0.75);
        assertThat(report.getMandatoryFieldMetric()).isEqualTo(0.4045);
        assertThat(report.getDomainViolationMetric()).isEqualTo(0.12);
        assertThat(report.getAnomalyMetric()).isEqualTo(0.08);
        assertThat(report.getVersionMetric()).isEqualTo(0.05);
        assertThat(report.getDerivedCopiesMetric()).isEqualTo(0.0);
        assertThat(report.getStaleShareMetric()).isEqualTo(1.0);
        assertThat(report.getExpiredShareMetric()).isEqualTo(1.0);
        assertThat(report.getAvgRecordAgeDays()).isEqualTo(800.0);
        assertThat(report.getMaxRecordAgeDays()).isEqualTo(800L);
        assertThat(report.isExpired()).isTrue();
        assertThat(report.getDaysSinceLastAccess()).isGreaterThanOrEqualTo(800);
    }

    @Test
    void duplicateChecksumAddsDuplicationMetric() {
        Dataset first = Dataset.builder()
                .id(1L)
                .name("Первый")
                .category("Полисы")
                .sizeMb(BigDecimal.ONE)
                .recordCount(10L)
                .checksumMd5("same")
                .lastAccessedAt(Instant.now())
                .build();
        Dataset second = Dataset.builder()
                .id(2L)
                .name("Второй")
                .category("Полисы")
                .sizeMb(BigDecimal.ONE)
                .recordCount(10L)
                .checksumMd5("same")
                .lastAccessedAt(Instant.now())
                .build();
        when(datasetRepository.findById(1L)).thenReturn(Optional.of(first));
        when(datasetRepository.findByChecksumMd5("same")).thenReturn(List.of(first, second));
        when(metricsHistoryRepository.save(any(MetricsHistory.class))).thenAnswer(inv -> inv.getArgument(0));

        EcologyReportDto report = ecologyService.evaluateAndSave(1L, 10L);

        assertThat(report.getDuplicatesMetric()).isEqualTo(0.5);
    }
}
