package org.daylight.insurancecompany.repositories.postgresql;

import org.daylight.insurancecompany.entity.Dataset;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.List;

public interface DatasetRepository extends JpaRepository<Dataset, Long>, JpaSpecificationExecutor<Dataset> {
    List<Dataset> findByChecksumMd5(String checksumMd5);

    List<Dataset> findByOwner_Id(Long ownerId);

    boolean existsByName(String name);
}
