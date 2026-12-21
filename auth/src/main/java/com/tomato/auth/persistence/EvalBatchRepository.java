package com.tomato.auth.persistence;

import com.tomato.auth.domain.EvalBatch;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

public interface EvalBatchRepository extends JpaRepository<EvalBatch, String> {
    Optional<EvalBatch> findByRequestKey(String requestKey);
}
