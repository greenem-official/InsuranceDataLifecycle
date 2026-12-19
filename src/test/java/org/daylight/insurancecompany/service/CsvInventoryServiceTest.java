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
}
