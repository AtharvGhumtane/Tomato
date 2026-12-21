package com.tomato.auth;

import com.tomato.auth.persistence.IdentityRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
@SpringBootTest
class AuthMigrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private IdentityRepository identityRepository;

    @Test
    void flywayMigrationsAppliedAndDemoUsersSeeded() {
        Integer historyCount = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE success = true", Integer.class);
        assertNotNull(historyCount);
        assertTrue(historyCount >= 2, "Expected at least 2 Flyway migrations");

        var demo = identityRepository.findByLogin("demo-customer");
        assertTrue(demo.isPresent(),
                "Expected demo-customer to be seeded by V2__seed_demo_users.sql");
        assertTrue(new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder()
                        .matches("demo1234", demo.get().getPasswordHash()),
                "Expected seeded demo-customer password hash to match 'demo1234'");
    }
}
