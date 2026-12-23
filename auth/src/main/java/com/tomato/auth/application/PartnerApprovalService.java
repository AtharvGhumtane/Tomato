package com.tomato.auth.application;

import com.tomato.auth.domain.PartnerApplication;
import com.tomato.auth.domain.PartnerApplication.Status;
import com.tomato.auth.persistence.PartnerApplicationRepository;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@Service
public class PartnerApprovalService {

    private static final int RIDER_CAPACITY = 2;
    private static final int MAX_LISTED = 200;

    public record ApplicationView(String id, String role, String status, String name, String email, String vehicle,
                                  String restaurant_name, Double lat, Double lng, String reason, String applied_at) {

        /** For view-only admins, whose password is public: "asha@example.com" becomes "a•••@example.com". */
        public ApplicationView withHiddenEmail() {
            String hidden = email.charAt(0) + "•••" + email.substring(email.indexOf('@'));
            return new ApplicationView(id, role, status, name, hidden, vehicle, restaurant_name, lat, lng, reason, applied_at);
        }
    }

    private final PartnerApplicationRepository applications;
    private final PartnerClient partnerClient;
    private final TokenService tokens;
    private final JdbcTemplate jdbc;

    public PartnerApprovalService(PartnerApplicationRepository applications, PartnerClient partnerClient,
                                  TokenService tokens, JdbcTemplate jdbc) {
        this.applications = applications;
        this.partnerClient = partnerClient;
        this.tokens = tokens;
        this.jdbc = jdbc;
    }

    /** Oldest first, so nobody waits longer than those who applied later. */
    public List<ApplicationView> list(Status status) {
        return jdbc.query("""
                SELECT p.*, i.role, a.name, a.email
                FROM partner_application p
                JOIN identity i ON i.id = p.identity_id
                JOIN account a ON a.id = i.account_id
                WHERE p.status = ?
                ORDER BY p.applied_at
                LIMIT ?
                """, (rs, n) -> new ApplicationView(
                rs.getString("identity_id"), rs.getString("role"), rs.getString("status"),
                rs.getString("name"), rs.getString("email"), rs.getString("vehicle"), rs.getString("restaurant_name"),
                rs.getObject("lat", Double.class), rs.getObject("lng", Double.class),
                rs.getString("reason"), rs.getTimestamp("applied_at").toInstant().toString()), status.name(), MAX_LISTED);
    }

    /**
     * The row stays locked during the short call to Order or Dispatch, so two admins cannot decide differently.
     * If saving fails after that call, approving again repeats it harmlessly.
     */
    @Transactional
    public void decide(String identityId, boolean approve, String reason, String adminId) {
        PartnerApplication application = applications.findForUpdate(identityId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Application not found"));
        if (application.getStatus() != Status.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "This application is already " + application.getStatus().name().toLowerCase());
        }
        if (approve) {
            createPartner(application);
        }
        application.decide(approve, reason, adminId);
    }

    private void createPartner(PartnerApplication application) {
        String serviceToken = tokens.issueServiceToken("partner:provision");
        if (application.getVehicle() != null) {
            partnerClient.createOfflineRider(serviceToken, application.getIdentityId(), RIDER_CAPACITY);
        } else {
            partnerClient.createRestaurant(serviceToken, application.getIdentityId(), application.getRestaurantName(),
                    application.getLat(), application.getLng(), true);
        }
    }
}
