package com.tomato.auth.persistence;

import com.tomato.auth.domain.EvalActor;
import com.tomato.auth.domain.EvalActorId;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface EvalActorRepository extends JpaRepository<EvalActor, EvalActorId> {
    List<EvalActor> findByBatchIdOrderByRoleAscOrdinalAsc(String batchId);
}
