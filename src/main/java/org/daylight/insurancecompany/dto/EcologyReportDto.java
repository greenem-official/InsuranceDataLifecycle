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
