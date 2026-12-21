package com.tomato.auth.config;

import com.tomato.auth.domain.Identity;
import com.tomato.auth.domain.Role;
import com.tomato.auth.persistence.IdentityRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class AdminBootstrapRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminBootstrapRunner.class);

    private final IdentityRepository identityRepository;
    private final JdbcTemplate jdbcTemplate;
    private final String adminPassword;
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    public AdminBootstrapRunner(
            IdentityRepository identityRepository,
            JdbcTemplate jdbcTemplate,
            @Value("${ADMIN_PASSWORD:}") String adminPassword) {
        this.identityRepository = identityRepository;
        this.jdbcTemplate = jdbcTemplate;
        this.adminPassword = adminPassword;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (adminPassword == null || adminPassword.isBlank()) {
            log.info("ADMIN_PASSWORD not set; admin_demo remains disabled.");
            return;
        }
        String hash = passwordEncoder.encode(adminPassword);
        if (identityRepository.findById("admin_demo").isPresent()) {
            jdbcTemplate.update(
                    "UPDATE identity SET password_hash = ?, enabled = TRUE WHERE id = 'admin_demo'",
                    hash);
        } else {
            identityRepository.save(new Identity("admin_demo", Role.ADMIN, "demo-admin", hash, true));
        }
        log.info("Bootstrapped admin_demo account from ADMIN_PASSWORD env var.");
    }
}
