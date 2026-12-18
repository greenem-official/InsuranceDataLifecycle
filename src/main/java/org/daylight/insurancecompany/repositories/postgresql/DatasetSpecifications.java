package org.daylight.insurancecompany.repositories.postgresql;

import jakarta.persistence.criteria.Predicate;
import org.daylight.insurancecompany.dto.LifecycleStatus;
import org.daylight.insurancecompany.entity.Dataset;
import org.springframework.data.jpa.domain.Specification;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

public final class DatasetSpecifications {
    private DatasetSpecifications() {
    }

    public static Specification<Dataset> filter(Long ownerId,
                                                String query,
                                                String category,
                                                LifecycleStatus status,
                                                BigDecimal minSize,
                                                BigDecimal maxSize,
                                                Instant lastAccessBefore) {
        return (root, criteriaQuery, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (ownerId != null) {
                predicates.add(cb.equal(root.get("owner").get("id"), ownerId));
            }
            if (query != null && !query.isBlank()) {
                String pattern = "%" + query.trim().toLowerCase() + "%";
                predicates.add(cb.or(
                        cb.like(cb.lower(root.<String>get("name")), pattern),
                        cb.like(cb.lower(cb.coalesce(root.<String>get("category"), "")), pattern)
                ));
            }
            if (category != null && !category.isBlank()) {
                predicates.add(cb.equal(cb.lower(root.<String>get("category")), category.trim().toLowerCase()));
            }
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (minSize != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("sizeMb"), minSize));
            }
            if (maxSize != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("sizeMb"), maxSize));
            }
            if (lastAccessBefore != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("lastAccessedAt"), lastAccessBefore));
            }
            if (predicates.isEmpty()) {
                return cb.conjunction();
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }
}
