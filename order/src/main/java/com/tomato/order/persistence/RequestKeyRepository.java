package com.tomato.order.persistence;

import com.tomato.order.domain.RequestKey;
import com.tomato.order.domain.RequestKeyId;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RequestKeyRepository extends JpaRepository<RequestKey, RequestKeyId> {
}
