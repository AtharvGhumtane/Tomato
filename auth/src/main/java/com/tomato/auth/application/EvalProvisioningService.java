package com.tomato.auth.application;

import com.tomato.auth.api.EvalActorController.*;
import com.tomato.auth.domain.EvalActor;
import com.tomato.auth.domain.EvalBatch;
import com.tomato.auth.domain.Role;
import com.tomato.auth.persistence.EvalActorRepository;
import com.tomato.auth.persistence.EvalBatchRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

@Service
public class EvalProvisioningService {

    private static final int PROVISIONING_THREADS = 8; // Below the 10-connection pools of every service involved

    private final EvalBatchRepository batchRepository;
    private final EvalActorRepository actorRepository;
    private final TokenService tokenService;
    private final RestClient restClient;
    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;

    public EvalProvisioningService(
            EvalBatchRepository batchRepository,
            EvalActorRepository actorRepository,
            TokenService tokenService,
            JdbcTemplate jdbcTemplate,
            PlatformTransactionManager transactionManager) {
        this.batchRepository = batchRepository;
        this.actorRepository = actorRepository;
        this.tokenService = tokenService;
        this.jdbcTemplate = jdbcTemplate;
        this.transactionTemplate = new TransactionTemplate(transactionManager);

        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(500);
        factory.setReadTimeout(2000);
        this.restClient = RestClient.builder().requestFactory(factory).build();
    }

    public EvalActorsResponse provision(String idempotencyKey, EvalActorsRequest req) {
        String requestHash = sha256(req.riders() + ":" + req.restaurants() + ":" + req.customers()
                + ":" + req.near().lat() + ":" + req.near().lng() + ":" + req.rider_capacity());

        EvalBatch batch = createOrLoadBatch(idempotencyKey, requestHash, req);
        try {
            setBatchStatus(batch.getId(), EvalBatch.Status.RUNNING);
            List<EvalActor> actors = actorRepository.findByBatchIdOrderByRoleAscOrdinalAsc(batch.getId());
            String serviceToken = tokenService.issueServiceToken("eval:provision");

            List<RiderActor> riderResponses = new ArrayList<>();
            List<SimpleActor> restaurantResponses = new ArrayList<>();
            List<SimpleActor> customerResponses = new ArrayList<>();

            List<Future<String>> tokens = new ArrayList<>();
            try (ExecutorService pool = Executors.newFixedThreadPool(PROVISIONING_THREADS)) {
                for (EvalActor actor : actors) {
                    tokens.add(pool.submit(() -> provisionActor(actor, serviceToken, req)));
                }
            } // Waits for every actor, so a retry with the same key resumes from what succeeded

            for (int i = 0; i < actors.size(); i++) {
                String id = actors.get(i).getIdentityId();
                String token = resultOf(tokens.get(i));
                switch (Role.valueOf(actors.get(i).getRole())) {
                    case RIDER -> riderResponses.add(new RiderActor(id, token, req.rider_capacity()));
                    case RESTAURANT -> restaurantResponses.add(new SimpleActor(id, token));
                    case CUSTOMER -> customerResponses.add(new SimpleActor(id, token));
                    default -> throw new IllegalStateException("Unexpected evaluation role");
                }
            }

            verifyProvisionedActors(batch.getId(), req);
            setBatchStatus(batch.getId(), EvalBatch.Status.COMPLETE);
            return new EvalActorsResponse(riderResponses, restaurantResponses, customerResponses);
        } catch (RuntimeException e) {
            try {
                setBatchStatus(batch.getId(), EvalBatch.Status.FAILED);
            } catch (RuntimeException statusError) {
                e.addSuppressed(statusError);
            }
            throw e;
        }
    }

    private String provisionActor(EvalActor actor, String serviceToken, EvalActorsRequest req) {
        String id = actor.getIdentityId();
        Role role = Role.valueOf(actor.getRole());
        if (!actor.isProvisioned()) {
            double lat = clampLat(req.near().lat() + (actor.getOrdinal() % 10) * 0.001);
            double lng = clampLng(req.near().lng() + (actor.getOrdinal() / 10) * 0.001);
            if (role == Role.RESTAURANT) {
                callOrderProvision(serviceToken, id, "Eval Restaurant " + actor.getOrdinal(), lat, lng);
            } else if (role == Role.RIDER) {
                callDispatchProvision(serviceToken, id, req.rider_capacity(), lat, lng);
            }
            jdbcTemplate.update("UPDATE eval_actor SET provisioned = TRUE WHERE identity_id = ?", id);
        }
        return tokenService.issueUserToken(id, role);
    }

    private static String resultOf(Future<String> future) {
        try {
            return future.get();
        } catch (ExecutionException e) {
            throw e.getCause() instanceof RuntimeException cause ? cause : new IllegalStateException(e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while provisioning evaluation actors", e);
        }
    }

    private void verifyProvisionedActors(String batchId, EvalActorsRequest req) {
        Integer ready = jdbcTemplate.queryForObject("""
                SELECT count(*) FROM eval_actor a JOIN identity i ON i.id = a.identity_id
                WHERE a.batch_id = ? AND a.provisioned
                """, Integer.class, batchId);
        if (ready == null || ready != req.riders() + req.restaurants() + req.customers()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Evaluation actor batch is incomplete");
        }
    }

    private EvalBatch createOrLoadBatch(String key, String requestHash, EvalActorsRequest req) {
        return transactionTemplate.execute(status -> {
            if (key != null && !key.isBlank()) {
                jdbcTemplate.query(
                        "SELECT pg_advisory_xact_lock(hashtext(?), hashtext(?))",
                        ps -> {
                            ps.setString(1, "tomato-eval");
                            ps.setString(2, key);
                        },
                        rs -> {
                            rs.next();
                            return null;
                        });
                Optional<EvalBatch> existing = batchRepository.findByRequestKey(key);
                if (existing.isPresent()) {
                    EvalBatch batch = existing.get();
                    if (!batch.getRequestHash().equals(requestHash)) {
                        throw new ResponseStatusException(HttpStatus.CONFLICT, "Idempotency key reused with different payload");
                    }
                    return batch;
                }
            }

            String batchId = "batch_" + UUID.randomUUID();
            String reqJson = String.format(Locale.US,
                    "{\"riders\":%d,\"restaurants\":%d,\"customers\":%d,\"rider_capacity\":%d,\"near\":{\"lat\":%s,\"lng\":%s}}",
                    req.riders(), req.restaurants(), req.customers(), req.rider_capacity(),
                    Double.toString(req.near().lat()), Double.toString(req.near().lng()));
            EvalBatch batch = batchRepository.saveAndFlush(new EvalBatch(batchId, key, requestHash, EvalBatch.Status.RUNNING, reqJson));

            createActorsForRole(batchId, Role.RIDER, req.riders(), false);
            createActorsForRole(batchId, Role.RESTAURANT, req.restaurants(), false);
            createActorsForRole(batchId, Role.CUSTOMER, req.customers(), true);
            return batch;
        });
    }

    private void createActorsForRole(String batchId, Role role, int count, boolean preProvisioned) {
        List<Object[]> identities = new ArrayList<>();
        List<Object[]> actors = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            String id = role.name().toLowerCase(Locale.ROOT) + "_" + UUID.randomUUID();
            identities.add(new Object[]{id, role.name()});
            actors.add(new Object[]{batchId, i, id, role.name(), preProvisioned});
        }
        jdbcTemplate.batchUpdate("INSERT INTO identity(id, role, enabled) VALUES (?, ?, TRUE)", identities);
        jdbcTemplate.batchUpdate(
                "INSERT INTO eval_actor(batch_id, ordinal, identity_id, role, provisioned) VALUES (?, ?, ?, ?, ?)", actors);
    }

    private void setBatchStatus(String batchId, EvalBatch.Status status) {
        transactionTemplate.executeWithoutResult(txStatus -> {
            EvalBatch batch = batchRepository.findById(batchId)
                    .orElseThrow(() -> new IllegalStateException("Evaluation batch disappeared: " + batchId));
            batch.setStatus(status);
            batchRepository.save(batch);
        });
    }

    private void callOrderProvision(String serviceToken, String id, String name, double lat, double lng) {
        try {
            restClient.post()
                    .uri("http://order:8080/internal/restaurants")
                    .header("Authorization", "Bearer " + serviceToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("id", id, "owner_identity_id", id, "name", name, "pickup_lat", lat, "pickup_lng", lng))
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Order provisioning unavailable");
        }
    }

    private void callDispatchProvision(String serviceToken, String id, int capacity, double lat, double lng) {
        try {
            restClient.post()
                    .uri("http://dispatch:8080/internal/riders")
                    .header("Authorization", "Bearer " + serviceToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("id", id, "capacity", capacity, "lat", lat, "lng", lng))
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Dispatch provisioning unavailable");
        }
    }

    private double clampLat(double lat) { return Math.max(-90.0, Math.min(90.0, lat)); }
    private double clampLng(double lng) { return Math.max(-180.0, Math.min(180.0, lng)); }

    private String sha256(String input) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
