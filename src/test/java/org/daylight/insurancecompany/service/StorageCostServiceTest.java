package org.daylight.insurancecompany.service;

import org.daylight.insurancecompany.config.StorageProperties;
import org.daylight.insurancecompany.dto.LifecycleStatus;
import org.daylight.insurancecompany.dto.StorageCostReportDto;
import org.daylight.insurancecompany.entity.Dataset;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class StorageCostServiceTest {
    private Dataset dataset(String name, String sizeMb, LifecycleStatus status, Instant lastAccessedAt) {
        return Dataset.builder()
                .name(name)
                .category("Полисы")
                .sizeMb(new BigDecimal(sizeMb))
                .status(status)
                .retentionDays(1825)
                .lastAccessedAt(lastAccessedAt)
                .build();
    }

    @Test
    void calculatesVolumeCostAndEnergy() {
        StorageProperties props = new StorageProperties();
        StorageCostService service = new StorageCostService(props);
        Instant now = Instant.now();
        List<Dataset> datasets = List.of(
                dataset("КАСКО", "4.12", LifecycleStatus.ACTIVE, now),
                dataset("ОСАГО", "5.81", LifecycleStatus.ACTIVE, now),
                dataset("Убытки", "4.43", LifecycleStatus.ARCHIVED, now),
                dataset("CRM", "3.47", LifecycleStatus.APPROVED_FOR_DELETE, now)
        );

        StorageCostReportDto report = service.calculate(datasets);

        assertThat(report.getTotalSizeGb()).isEqualTo(0.0174);
        assertThat(report.getWastedSizeGb()).isEqualTo(0.0077);
        assertThat(report.getMonthlyCostRub()).isEqualTo(0.26);
        assertThat(report.getAnnualCostRub()).isEqualTo(3.12);
        assertThat(report.getMonthlyEnergyKwh()).isEqualTo(0.0021);
        assertThat(report.getAnnualEnergyKwh()).isEqualTo(0.0252);
    }

    @Test
    void usesRatesFromProperties() {
        StorageProperties props = new StorageProperties();
        props.setRubPerGbMonth(20.0);
        props.setKwhPerGbMonth(0.5);
        StorageCostService service = new StorageCostService(props);
        List<Dataset> datasets = List.of(
                dataset("КАСКО", "4.12", LifecycleStatus.ACTIVE, Instant.now())
        );

        StorageCostReportDto report = service.calculate(datasets);

        assertThat(report.getTotalSizeGb()).isEqualTo(0.004);
        assertThat(report.getMonthlyCostRub()).isEqualTo(0.08);
        assertThat(report.getMonthlyEnergyKwh()).isEqualTo(0.002);
    }
}
