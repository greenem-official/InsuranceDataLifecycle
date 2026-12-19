package org.daylight.insurancecompany.dto;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;

@Data
@Builder
public class CsvInventoryResult {
    private BigDecimal sizeMb;
    private long recordCount;
    private String checksumMd5;
    private double duplicateRowRatio;
    private double missingFieldRatio;
    private double compressibilityRatio;
    private double domainViolationRatio;
    private double anomalyRatio;
    private double versionRowRatio;
    private Double recordAgeAvgDays;
    private Long recordAgeMaxDays;
    private double staleRecordRatio;
    private double expiredRecordRatio;
}
