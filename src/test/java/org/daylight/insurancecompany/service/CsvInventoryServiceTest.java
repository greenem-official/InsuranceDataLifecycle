package org.daylight.insurancecompany.service;

import org.daylight.insurancecompany.dto.CsvInventoryResult;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class CsvInventoryServiceTest {
    private final CsvInventoryService csvInventoryService = new CsvInventoryService();

    @Test
    void countsDuplicatesAndMissingCells() {
        String content = "id;name;phone\n"
                + "1;Иванов;+79990000000\n"
                + "2;Петров;\n"
                + "1;Иванов;+79990000000\n";
        MockMultipartFile file = new MockMultipartFile(
                "file", "test.csv", "text/csv", content.getBytes(StandardCharsets.UTF_8));

        CsvInventoryResult result = csvInventoryService.analyze(file);

        assertThat(result.getRecordCount()).isEqualTo(3);
        assertThat(result.getDuplicateRowRatio()).isEqualTo(0.3333);
        assertThat(result.getMissingFieldRatio()).isEqualTo(0.3333);
        assertThat(result.getCompressibilityRatio()).isBetween(0.0, 1.0);
        assertThat(result.getChecksumMd5()).hasSize(32);
        assertThat(result.getSizeMb()).isNotNull();
    }

    @Test
    void detectsRuleViolationsAnomaliesAndVersions() {
        String content = "policy_number;start_date;end_date;premium_rub;email;phone\n"
                + "P-1;2025-01-01;2025-12-31;1000;client@example.ru;+79990000000\n"
                + "P-2;2025-05-01;2025-04-01;1500;bad-email;123\n"
                + "P-2;2025-05-01;2026-04-01;1500;client2@example.ru;+79990000001\n"
                + "P-3;not-a-date;2026-01-01;-10;client3@example.ru;+79990000002\n";
        MockMultipartFile file = new MockMultipartFile(
                "file", "quality.csv", "text/csv", content.getBytes(StandardCharsets.UTF_8));

        CsvInventoryResult result = csvInventoryService.analyze(file);

        assertThat(result.getRecordCount()).isEqualTo(4);
        assertThat(result.getDomainViolationRatio()).isEqualTo(0.5);
        assertThat(result.getAnomalyRatio()).isEqualTo(0.5);
        assertThat(result.getVersionRowRatio()).isEqualTo(0.25);
    }
}
