package com.tomato.dispatch.persistence;

import com.tomato.dispatch.domain.Rider;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RiderRepository extends JpaRepository<Rider, String> {
}
