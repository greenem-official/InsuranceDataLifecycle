package org.daylight.insurancecompany.dto;

import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
public class EcologyReportDto {
    private Long datasetId;
    private String datasetName;

    private double volumeMetric;
    private double duplicatesMetric;
    private double staleMetric;
    private double qualityMetric;

    private double integralIndex;

    private double compressibilityMetric;
    private long ageDays;
    private long daysSinceLastAccess;
    private boolean expired;

    private double mandatoryFieldMetric;
    private double domainViolationMetric;
    private double anomalyMetric;
    private double versionMetric;
    private double derivedCopiesMetric;

    private List<RecommendationDto> recommendations;

    @Data
    @Builder
    public static class RecommendationDto {
        private String action;
        private String description;
        private double freedMb;
        private double projectedIndex;
    }
}
