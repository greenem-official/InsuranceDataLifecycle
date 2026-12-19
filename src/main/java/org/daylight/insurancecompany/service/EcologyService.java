package org.daylight.insurancecompany.service;

import lombok.RequiredArgsConstructor;
import org.daylight.insurancecompany.config.EcologyProperties;
import org.daylight.insurancecompany.documents.AuditLog;
import org.daylight.insurancecompany.dto.AuditAction;
import org.daylight.insurancecompany.dto.EcologyReportDto;
import org.daylight.insurancecompany.entity.Dataset;
import org.daylight.insurancecompany.entity.MetricsHistory;
import org.daylight.insurancecompany.repositories.mongodb.AuditLogRepository;
import org.daylight.insurancecompany.repositories.postgresql.DatasetRepository;
import org.daylight.insurancecompany.repositories.postgresql.MetricsHistoryRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class EcologyService {
    private static final double R_DUP_ROWS = 0.35;
    private static final double R_DUP_HASH = 0.25;
    private static final double R_COMPRESS = 0.20;
    private static final double R_VERSION = 0.20;

    private static final double A_STALE = 0.30;
    private static final double A_EXPIRED = 0.25;
    private static final double A_AGE_AVG = 0.25;
    private static final double A_AGE_MAX = 0.20;

    private static final double Q_MISSING = 0.40;
    private static final double Q_DOMAIN = 0.30;
    private static final double Q_ANOMALY = 0.30;

    private final DatasetRepository datasetRepository;
    private final MetricsHistoryRepository metricsHistoryRepository;
    private final AuditLogRepository auditLogRepository;
    private final EcologyProperties props;

    @Transactional
    public EcologyReportDto evaluateAndSave(Long datasetId, Long actorUserId) {
        return evaluateAndSave(datasetId, actorUserId, null, null);
    }

    @Transactional
    public EcologyReportDto evaluateAndSave(Long datasetId,
                                            Long actorUserId,
                                            Double csvDuplicateRatio,
                                            Double csvMissingRatio) {
        Dataset dataset = datasetRepository.findById(datasetId)
                .orElseThrow(() -> new IllegalArgumentException("Набор данных не найден: " + datasetId));

        Instant now = Instant.now();
        double sizeMb = dataset.getSizeMb() != null ? dataset.getSizeMb().doubleValue() : 0.0;
        double v = clamp01(sizeMb / props.getMaxSizeMb());

        double dByHash = 0.0;
        if (dataset.getChecksumMd5() != null && !dataset.getChecksumMd5().isBlank()) {
            long sameHashCount = datasetRepository.findByChecksumMd5(dataset.getChecksumMd5()).size();
            if (sameHashCount > 1) {
                dByHash = (double) (sameHashCount - 1) / sameHashCount;
            }
        }
        double duplicateRows = csvDuplicateRatio != null
                ? csvDuplicateRatio
                : (dataset.getDuplicateRowRatio() != null ? dataset.getDuplicateRowRatio() : 0.0);
        duplicateRows = clamp01(duplicateRows);

        double compressibility = dataset.getCompressibilityRatio() != null
                ? clamp01(dataset.getCompressibilityRatio()) : 0.0;
        double version = dataset.getVersionRowRatio() != null
                ? clamp01(dataset.getVersionRowRatio()) : 0.0;

        long daysSinceLastAccess = dataset.getLastAccessedAt() != null
                ? Math.max(0, ChronoUnit.DAYS.between(dataset.getLastAccessedAt(), now))
                : 0;
        boolean staleFlag = dataset.getLastAccessedAt() == null
                || dataset.getLastAccessedAt().isBefore(now.minus(props.getStaleDays(), ChronoUnit.DAYS));
        boolean expiredFlag = dataset.getRetentionDays() != null
                && daysSinceLastAccess > dataset.getRetentionDays();
        long ageDays = dataset.getCreatedAt() != null
                ? Math.max(0, ChronoUnit.DAYS.between(dataset.getCreatedAt(), now))
                : daysSinceLastAccess;

        double staleShare = dataset.getStaleRecordRatio() != null
                ? clamp01(dataset.getStaleRecordRatio()) : (staleFlag ? 1.0 : 0.0);
        double expiredShare = dataset.getExpiredRecordRatio() != null
                ? clamp01(dataset.getExpiredRecordRatio()) : (expiredFlag ? 1.0 : 0.0);
        double avgRecordAge = dataset.getRecordAgeAvgDays() != null
                ? Math.max(0.0, dataset.getRecordAgeAvgDays()) : (double) ageDays;
        double maxRecordAge = dataset.getRecordAgeMaxDays() != null
                ? Math.max(0L, dataset.getRecordAgeMaxDays()) : (double) ageDays;
        double ageLimit = dataset.getRetentionDays() != null && dataset.getRetentionDays() > 0
                ? dataset.getRetentionDays() : 1825.0;
        double avgAgeNorm = clamp01(avgRecordAge / ageLimit);
        double maxAgeNorm = clamp01(maxRecordAge / ageLimit);

        double qMeta = calculateMissingFieldsRatio(dataset);
        double missingRaw = csvMissingRatio != null
                ? csvMissingRatio
                : (dataset.getMissingFieldRatio() != null ? dataset.getMissingFieldRatio() : 0.0);
        double missing = clamp01(Math.max(qMeta, missingRaw));
        double domain = dataset.getDomainViolationRatio() != null
                ? clamp01(dataset.getDomainViolationRatio()) : 0.0;
        double anomaly = dataset.getAnomalyRatio() != null
                ? clamp01(dataset.getAnomalyRatio()) : 0.0;

        Components components = new Components(v, duplicateRows, dByHash, compressibility, version,
                staleShare, expiredShare, avgAgeNorm, maxAgeNorm, missing, domain, anomaly);
        double integralIndex = index(components, props.getWeights());

        metricsHistoryRepository.save(MetricsHistory.builder()
                .dataset(dataset)
                .integralIndex((float) integralIndex)
                .calculatedAt(now)
                .build());

        List<EcologyReportDto.RecommendationDto> recommendations =
                buildRecommendations(dataset, sizeMb, components, integralIndex);

        if (actorUserId != null) {
            auditLogRepository.save(AuditLog.builder()
                    .timestamp(now)
                    .userId(actorUserId)
                    .action(AuditAction.EDIT)
                    .details(Map.of(
                            "event", "ECOLOGY_EVALUATION",
                            "datasetId", dataset.getId(),
                            "datasetName", dataset.getName(),
                            "integralIndex", integralIndex
                    ))
                    .build());
        }

        return EcologyReportDto.builder()
                .datasetId(dataset.getId())
                .datasetName(dataset.getName())
                .volumeMetric(round4(v))
                .redundancyMetric(round4(redundancy(components)))
                .relevanceMetric(round4(relevance(components)))
                .qualityMetric(round4(quality(components)))
                .duplicatesMetric(round4(Math.max(duplicateRows, dByHash)))
                .staleMetric(round4(staleShare))
                .integralIndex(round4(integralIndex))
                .compressibilityMetric(round4(compressibility))
                .ageDays(ageDays)
                .daysSinceLastAccess(daysSinceLastAccess)
                .expired(expiredFlag)
                .mandatoryFieldMetric(round4(missingRaw))
                .domainViolationMetric(round4(domain))
                .anomalyMetric(round4(anomaly))
                .versionMetric(round4(version))
                .derivedCopiesMetric(round4(dByHash))
                .staleShareMetric(round4(staleShare))
                .expiredShareMetric(round4(expiredShare))
                .avgRecordAgeDays(round1(avgRecordAge))
                .maxRecordAgeDays(Math.round(maxRecordAge))
                .recommendations(recommendations)
                .build();
    }

    private double redundancy(Components m) {
        return clamp01(R_DUP_ROWS * m.dupRows() + R_DUP_HASH * m.dupHash()
                + R_COMPRESS * m.compressibility() + R_VERSION * m.version());
    }

    private double relevance(Components m) {
        return clamp01(A_STALE * m.staleShare() + A_EXPIRED * m.expiredShare()
                + A_AGE_AVG * m.avgAgeNorm() + A_AGE_MAX * m.maxAgeNorm());
    }

    private double quality(Components m) {
        return clamp01(Q_MISSING * m.missing() + Q_DOMAIN * m.domain() + Q_ANOMALY * m.anomaly());
    }

    private double index(Components m, EcologyProperties.Weights w) {
        return clamp01(w.getVolume() * (1.0 - m.v())
                + w.getDuplicates() * (1.0 - redundancy(m))
                + w.getStale() * (1.0 - relevance(m))
                + w.getQuality() * (1.0 - quality(m)));
    }

    private double calculateMissingFieldsRatio(Dataset dataset) {
        int totalChecks = 4;
        int missing = 0;

        if (dataset.getCategory() == null || dataset.getCategory().isBlank()) missing++;
        if (dataset.getChecksumMd5() == null || dataset.getChecksumMd5().isBlank()) missing++;
        if (dataset.getRecordCount() == null || dataset.getRecordCount() <= 0) missing++;
        if (dataset.getSizeMb() == null || dataset.getSizeMb().compareTo(BigDecimal.ZERO) <= 0) missing++;

        return (double) missing / totalChecks;
    }

    private List<EcologyReportDto.RecommendationDto> buildRecommendations(
            Dataset dataset, double sizeMb, Components current, double currentIndex) {
        List<EcologyReportDto.RecommendationDto> list = new ArrayList<>();
        EcologyProperties.Weights w = props.getWeights();

        double duplicates = Math.max(current.dupRows(), current.dupHash());
        if (duplicates > 0.0) {
            double freedMb = round2(sizeMb * duplicates);
            double projected = index(current.withDuplicatesRemoved(), w);
            list.add(EcologyReportDto.RecommendationDto.builder()
                    .action("DELETE_DUPLICATES")
                    .description("Удалить дубликаты набора «" + dataset.getName() + "» — освободить " + freedMb + " МБ")
                    .freedMb(freedMb)
                    .projectedIndex(round4(Math.max(currentIndex, projected)))
                    .build());
        }

        if (current.staleShare() > 0.0 || current.expiredShare() > 0.0) {
            double projected = index(current.withRelevanceRemoved(), w);
            list.add(EcologyReportDto.RecommendationDto.builder()
                    .action("ARCHIVE_STALE")
                    .description("Архивировать неиспользуемые данные («" + dataset.getName() + "») — освободить " + round2(sizeMb) + " МБ")
                    .freedMb(round2(sizeMb))
                    .projectedIndex(round4(Math.max(currentIndex, projected)))
                    .build());
        }

        if (current.missing() > 0.0 || current.domain() > 0.0 || current.anomaly() > 0.0) {
            double projected = index(current.withQualityFixed(), w);
            String description = current.domain() > 0.0 || current.anomaly() > 0.0
                    ? "Устранить пропуски, нарушения правил и аномалии для набора «" + dataset.getName() + "»"
                    : "Заполнить недостающие метаданные и обязательные поля для «" + dataset.getName() + "»";
            list.add(EcologyReportDto.RecommendationDto.builder()
                    .action("FIX_QUALITY")
                    .description(description)
                    .freedMb(0.0)
                    .projectedIndex(round4(Math.max(currentIndex, projected)))
                    .build());
        }

        return list;
    }

    private double clamp01(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }

    private double round1(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    private double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private double round4(double value) {
        return Math.round(value * 10000.0) / 10000.0;
    }

    private record Components(double v, double dupRows, double dupHash, double compressibility,
                              double version, double staleShare, double expiredShare,
                              double avgAgeNorm, double maxAgeNorm, double missing, double domain,
                              double anomaly) {
        Components withDuplicatesRemoved() {
            return new Components(v, 0.0, 0.0, compressibility, version, staleShare,
                    expiredShare, avgAgeNorm, maxAgeNorm, missing, domain, anomaly);
        }

        Components withRelevanceRemoved() {
            return new Components(v, dupRows, dupHash, compressibility, version,
                    0.0, 0.0, 0.0, 0.0, missing, domain, anomaly);
        }

        Components withQualityFixed() {
            return new Components(v, dupRows, dupHash, compressibility, version, staleShare,
                    expiredShare, avgAgeNorm, maxAgeNorm, 0.0, 0.0, 0.0);
        }
    }
}
