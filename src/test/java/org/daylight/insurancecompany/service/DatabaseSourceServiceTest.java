package org.daylight.insurancecompany.service;

import org.daylight.insurancecompany.config.SourceProperties;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DatabaseSourceServiceTest {

    @Test
    void readsTablesFromSourceDatabase() {
        DatabaseSourceService service = new DatabaseSourceService(new SourceProperties());

        List<DatabaseSourceService.SourceTable> tables = service.listTables();

        assertThat(tables).hasSize(3);
        DatabaseSourceService.SourceTable policies = tables.stream()
                .filter(table -> table.name().equals("policies_2026"))
                .findFirst()
                .orElseThrow();
        assertThat(policies.category()).isEqualTo("Полисы КАСКО");
        assertThat(policies.recordCount()).isEqualTo(12);
        assertThat(policies.sizeMb()).isPositive();
        assertThat(policies.checksumMd5()).hasSize(32);
        assertThat(policies.createdAt()).isNotNull();
        assertThat(policies.updatedAt()).isNotNull();
        assertThat(policies.lastAccessedAt()).isNotNull();
        assertThat(policies.updatedAt()).isAfter(policies.createdAt());

        DatabaseSourceService.SourceTable agents = tables.stream()
                .filter(table -> table.name().equals("agents_directory"))
                .findFirst()
                .orElseThrow();
        assertThat(agents.category()).isEqualTo("Клиентская база");
        assertThat(agents.recordCount()).isEqualTo(6);
        assertThat(agents.createdAt()).isNotNull();
    }
}
