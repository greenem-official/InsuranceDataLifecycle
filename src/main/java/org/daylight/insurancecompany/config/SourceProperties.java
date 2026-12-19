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

    @Getter
    @Setter
    public static class Db {
        private String url = "jdbc:postgresql://localhost:5405/insurance_source";
        private String username = "eco_user";
        private String password = "eco_password";
        private String schema = "public";
    }
}
