package org.daylight.insurancecompany.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "app.source")
@Getter
@Setter
public class SourceProperties {

    private Db db = new Db();
    private Api api = new Api();

    @Getter
    @Setter
    public static class Db {
        private String url = "jdbc:postgresql://localhost:5405/insurance_source";
        private String username = "eco_user";
        private String password = "eco_password";
        private String schema = "public";
    }

    @Getter
    @Setter
    public static class Api {
        private String baseUrl = "http://localhost:5410";
        private String datasetsPath = "/api/datasets.json";
        private int connectTimeoutMs = 3000;
        private int readTimeoutMs = 5000;
    }
}
