package com.tomato.auth.domain;

import jakarta.persistence.*;

import java.time.Instant;

/** A restaurant's or rider's request to work on Tomato. */
@Entity
@Table(name = "partner_application")
public class PartnerApplication {

    public enum Status { PENDING, APPROVED, REJECTED }

    public enum Vehicle { BICYCLE, SCOOTER, MOTORCYCLE }

    @Id
    @Column(name = "identity_id")
    private String identityId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status;

    @Enumerated(EnumType.STRING)
    private Vehicle vehicle;

    @Column(name = "restaurant_name")
    private String restaurantName;

    private Double lat;

    private Double lng;

    private String reason;

    @Column(name = "applied_at", nullable = false)
    private Instant appliedAt;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @Column(name = "decided_by")
    private String decidedBy;

    protected PartnerApplication() {}

    private PartnerApplication(String identityId) {
        this.identityId = identityId;
        this.status = Status.PENDING;
        this.appliedAt = Instant.now();
    }

    public static PartnerApplication forRider(String identityId, Vehicle vehicle) {
        PartnerApplication application = new PartnerApplication(identityId);
        application.vehicle = vehicle;
        return application;
    }

    public static PartnerApplication forRestaurant(String identityId, String name, double lat, double lng) {
        PartnerApplication application = new PartnerApplication(identityId);
        application.restaurantName = name;
        application.lat = lat;
        application.lng = lng;
        return application;
    }

    public void decide(boolean approved, String reason, String adminId) {
        this.status = approved ? Status.APPROVED : Status.REJECTED;
        this.reason = reason;
        this.decidedAt = Instant.now();
        this.decidedBy = adminId;
    }

    public String getIdentityId() { return identityId; }
    public Status getStatus() { return status; }
    public Vehicle getVehicle() { return vehicle; }
    public String getRestaurantName() { return restaurantName; }
    public Double getLat() { return lat; }
    public Double getLng() { return lng; }
    public String getReason() { return reason; }
    public Instant getAppliedAt() { return appliedAt; }
}
