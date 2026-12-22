package com.tomato.order.domain;

import jakarta.persistence.*;

@Entity
@Table(name = "restaurant")
public class Restaurant {

    @Id
    private String id;

    @Column(name = "owner_identity_id", nullable = false)
    private String ownerIdentityId;

    @Column(nullable = false)
    private String name;

    @Column(name = "pickup_lat", nullable = false)
    private double pickupLat;

    @Column(name = "pickup_lng", nullable = false)
    private double pickupLng;

    @Column(nullable = false)
    private boolean active = true;

    /** Orders must match the menu. Evaluation restaurants have no menu and accept the prices they are sent. */
    @Column(name = "menu_required", nullable = false)
    private boolean menuRequired = false;

    protected Restaurant() {}

    public Restaurant(String id, String ownerIdentityId, String name, double pickupLat, double pickupLng, boolean active) {
        this.id = id;
        this.ownerIdentityId = ownerIdentityId;
        this.name = name;
        this.pickupLat = pickupLat;
        this.pickupLng = pickupLng;
        this.active = active;
    }

    public String getId() { return id; }
    public String getOwnerIdentityId() { return ownerIdentityId; }
    public String getName() { return name; }
    public double getPickupLat() { return pickupLat; }
    public double getPickupLng() { return pickupLng; }
    public boolean isActive() { return active; }
    public boolean isMenuRequired() { return menuRequired; }
    public void requireMenu() { this.menuRequired = true; }
}
