package org.daylight.insurancecompany;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class InsuranceCompanyApplication {
    public static void main(String[] args) {
        SpringApplication.run(InsuranceCompanyApplication.class, args);
    }
}
