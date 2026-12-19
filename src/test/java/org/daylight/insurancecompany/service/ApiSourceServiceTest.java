package org.daylight.insurancecompany.service;

import org.daylight.insurancecompany.config.SourceProperties;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ApiSourceServiceTest {

    @Test
    void readsDatasetsFromApi() {
        ApiSourceService service = new ApiSourceService(new SourceProperties(), new ObjectMapper());

        List<ApiSourceService.ApiDataset> datasets = service.listDatasets();

        assertThat(datasets).hasSize(3);
        ApiSourceService.ApiDataset claims = datasets.stream()
                .filter(item -> item.name().equals("claims_api_feed"))
                .findFirst()
                .orElseThrow();
        assertThat(claims.category()).isEqualTo("Убытки");
        assertThat(claims.type()).isEqualTo("application/json");
        assertThat(claims.owner()).isEqualTo("claims.provider");
        assertThat(claims.recordCount()).isEqualTo(160);
        assertThat(claims.sizeMb()).isPositive();
        assertThat(claims.checksumMd5()).hasSize(32);
        assertThat(claims.createdAt()).isNotNull();
        assertThat(claims.updatedAt()).isAfter(claims.createdAt());
        assertThat(claims.lastAccessedAt()).isAfter(claims.updatedAt());
        assertThat(claims.contentUrl()).isEqualTo("http://localhost:5410/data/claims_api_feed.json");

        ApiSourceService.ApiDataset partners = datasets.stream()
                .filter(item -> item.name().equals("partners_2026"))
                .findFirst()
                .orElseThrow();
        assertThat(partners.category()).isEqualTo("Перестрахование");
        assertThat(partners.recordCount()).isEqualTo(120);
    }
}
