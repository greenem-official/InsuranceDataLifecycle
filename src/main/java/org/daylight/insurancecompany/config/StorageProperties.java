package org.daylight.insurancecompany.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "app.storage")
@Getter
@Setter
public class StorageProperties {
    private double rubPerGbMonth = 15.0;
    private double kwhPerGbMonth = 0.12;
    private int staleDays = 365;
    private String dataDir = "data/files";
    private String backupDir = "data/backups";
    private String importDir = "import";
    private String encryptionKey = "insurance-ecology-local-key";
}
