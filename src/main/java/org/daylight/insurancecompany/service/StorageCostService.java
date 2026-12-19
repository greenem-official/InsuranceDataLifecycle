package org.daylight.insurancecompany.service;

import lombok.RequiredArgsConstructor;
import org.daylight.insurancecompany.config.StorageProperties;
import org.daylight.insurancecompany.dto.LifecycleStatus;
import org.daylight.insurancecompany.dto.StorageCostReportDto;
import org.daylight.insurancecompany.entity.Dataset;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

@Service
@RequiredArgsConstructor
public class StorageCostService {
    private final StorageProperties props;

    public StorageCostReportDto calculate(List<Dataset> datasets) {
        if (datasets == null || datasets.isEmpty()) {
            return StorageCostReportDto.builder().build();
        }

        double totalMb = 0.0;
        double wastedMb = 0.0;
        Instant now = Instant.now();

        for (Dataset ds : datasets) {
            double mb = ds.getSizeMb() != null ? ds.getSizeMb().doubleValue() : 0.0;
            totalMb += mb;

            boolean isArchivedOrPendingDelete = ds.getStatus() == LifecycleStatus.ARCHIVED
                    || ds.getStatus() == LifecycleStatus.DELETE_REQUESTED
                    || ds.getStatus() == LifecycleStatus.APPROVED_FOR_DELETE;

            long daysSinceAccess = ds.getLastAccessedAt() != null
                    ? ChronoUnit.DAYS.between(ds.getLastAccessedAt(), now)
                    : Long.MAX_VALUE;

            int limitDays = ds.getRetentionDays() != null ? ds.getRetentionDays() : props.getStaleDays();
            boolean expiredByPolicy = daysSinceAccess > Math.min(limitDays, props.getStaleDays());

            if (isArchivedOrPendingDelete || expiredByPolicy) {
                wastedMb += mb;
            }
        }

        double totalGb = round4(totalMb / 1024.0);
        double wastedGb = round4(wastedMb / 1024.0);

        double monthlyCost = round2(totalGb * props.getRubPerGbMonth());
        double annualCost = round2(monthlyCost * 12.0);
        double potentialMonthlySavings = round2(wastedGb * props.getRubPerGbMonth());
        double potentialAnnualSavings = round2(potentialMonthlySavings * 12.0);

        double monthlyKwh = round4(totalGb * props.getKwhPerGbMonth());
        double annualKwh = round4(monthlyKwh * 12.0);
        double potentialMonthlyKwh = round4(wastedGb * props.getKwhPerGbMonth());
        double potentialAnnualKwh = round4(potentialMonthlyKwh * 12.0);

        return StorageCostReportDto.builder()
                .totalSizeGb(totalGb)
                .wastedSizeGb(wastedGb)
                .monthlyCostRub(monthlyCost)
                .annualCostRub(annualCost)
                .potentialMonthlySavingsRub(potentialMonthlySavings)
                .potentialAnnualSavingsRub(potentialAnnualSavings)
                .monthlyEnergyKwh(monthlyKwh)
                .annualEnergyKwh(annualKwh)
                .potentialMonthlyEnergySavingsKwh(potentialMonthlyKwh)
                .potentialAnnualEnergySavingsKwh(potentialAnnualKwh)
                .build();
    }

    private double round2(double value) {
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    private double round4(double value) {
        return BigDecimal.valueOf(value).setScale(4, RoundingMode.HALF_UP).doubleValue();
    }
}
