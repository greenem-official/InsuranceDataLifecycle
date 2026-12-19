package org.daylight.insurancecompany.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "app.ecology")
@Getter
@Setter
public class EcologyProperties {
    private double maxSizeMb = 1024.0;
    private int staleDays = 365;
    private Weights weights = new Weights();
    private RedundancyWeights redundancy = new RedundancyWeights();
    private RelevanceWeights relevance = new RelevanceWeights();
    private QualityWeights quality = new QualityWeights();

    @Getter
    @Setter
    public static class Weights {
        private double volume = 0.20;
        private double duplicates = 0.30;
        private double stale = 0.25;
        private double quality = 0.25;
    }

    @Getter
    @Setter
    public static class RedundancyWeights {
        private double duplicates = 0.35;
        private double derivedCopies = 0.25;
        private double compressibility = 0.20;
        private double versions = 0.20;
    }

    @Getter
    @Setter
    public static class RelevanceWeights {
        private double stale = 0.30;
        private double expired = 0.25;
        private double avgAge = 0.25;
        private double maxAge = 0.20;
    }

    @Getter
    @Setter
    public static class QualityWeights {
        private double missing = 0.40;
        private double domainViolations = 0.30;
        private double anomalies = 0.30;
    }
}
