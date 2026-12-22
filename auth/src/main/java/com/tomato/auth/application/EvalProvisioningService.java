package com.tomato.auth.application;

import com.tomato.auth.api.EvalActorController.*;
import com.tomato.auth.domain.EvalActor;
import com.tomato.auth.domain.EvalBatch;
import com.tomato.auth.domain.Identity;
import com.tomato.auth.domain.Role;
import com.tomato.auth.persistence.EvalActorRepository;
import com.tomato.auth.persistence.EvalBatchRepository;
import com.tomato.auth.persistence.IdentityRepository;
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

@Service
public class EvalProvisioningService {

    private final IdentityRepository identityRepository;
    private final EvalBatchRepository batchRepository;
    private final EvalActorRepository actorRepository;
    private final TokenService tokenService;
    private final RestClient restClient;
    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;

    public EvalProvisioningService(
            IdentityRepository identityRepository,
            EvalBatchRepository batchRepository,
            EvalActorRepository actorRepository,
            TokenService tokenService,
            JdbcTemplate jdbcTemplate,
            PlatformTransactionManager transactionManager) {
        this.identityRepository = identityRepository;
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

            for (EvalActor actor : actors) {
                Role role = Role.valueOf(actor.getRole());
                double latOffset = (actor.getOrdinal() % 10) * 0.001;
                double lngOffset = (actor.getOrdinal() / 10) * 0.001;
                double lat = clampLat(req.near().lat() + latOffset);
                double lng = clampLng(req.near().lng() + lngOffset);

                if (role == Role.RESTAURANT) {
                    if (!actor.isProvisioned()) {
                        callOrderProvision(serviceToken, actor.getIdentityId(), "Eval Restaurant " + actor.getOrdinal(), lat, lng);
                        markProvisioned(actor);
                    }
                    restaurantResponses.add(new SimpleActor(actor.getIdentityId(), tokenService.issueUserToken(actor.getIdentityId(), Role.RESTAURANT)));
                } else if (role == Role.RIDER) {
                    if (!actor.isProvisioned()) {
                        callDispatchProvision(serviceToken, actor.getIdentityId(), req.rider_capacity(), lat, lng);
                        markProvisioned(actor);
                    }
                    riderResponses.add(new RiderActor(actor.getIdentityId(), tokenService.issueUserToken(actor.getIdentityId(), Role.RIDER), req.rider_capacity()));
                } else if (role == Role.CUSTOMER) {
                    customerResponses.add(new SimpleActor(actor.getIdentityId(), tokenService.issueUserToken(actor.getIdentityId(), Role.CUSTOMER)));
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

    private void verifyProvisionedActors(String batchId, EvalActorsRequest req) {
        List<EvalActor> actors = actorRepository.findByBatchIdOrderByRoleAscOrdinalAsc(batchId);
        if (actors.size() != req.riders() + req.restaurants() + req.customers()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Evaluation actor batch is incomplete");
        }
        Map<Role, Long> counts = new EnumMap<>(Role.class);
        for (EvalActor actor : actors) {
            Role role = Role.valueOf(actor.getRole());
            counts.merge(role, 1L, Long::sum);
            if (!actor.isProvisioned() || !identityRepository.existsById(actor.getIdentityId())) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "An evaluation actor is not provisioned");
            }
        }
        if (counts.getOrDefault(Role.RIDER, 0L) != req.riders()
                || counts.getOrDefault(Role.RESTAURANT, 0L) != req.restaurants()
                || counts.getOrDefault(Role.CUSTOMER, 0L) != req.customers()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Evaluation actor batch does not match the request");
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
            EvalBatch batch = batchRepository.save(new EvalBatch(batchId, key, requestHash, EvalBatch.Status.RUNNING, reqJson));

            createActorsForRole(batchId, Role.RIDER, req.riders(), false);
            createActorsForRole(batchId, Role.RESTAURANT, req.restaurants(), false);
            createActorsForRole(batchId, Role.CUSTOMER, req.customers(), true);
            return batch;
        });
    }

    private void createActorsForRole(String batchId, Role role, int count, boolean preProvisioned) {
        for (int i = 1; i <= count; i++) {
            String id = role.name().toLowerCase() + "_" + UUID.randomUUID();
            identityRepository.save(new Identity(id, role, null, null, true));
            actorRepository.save(new EvalActor(batchId, role.name(), i, id, preProvisioned));
        }
    }

    private void markProvisioned(EvalActor actor) {
        transactionTemplate.executeWithoutResult(status -> {
            actor.setProvisioned(true);
            actorRepository.save(actor);
        });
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
