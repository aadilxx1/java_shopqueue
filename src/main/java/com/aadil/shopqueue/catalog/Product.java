package com.aadil.shopqueue.catalog;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

/**
 * A product and its stock.
 *
 * <p><b>Deliberate exception to the project rule that writes are hand-written SQL:</b>
 * products are written through JPA so that {@link Version} gives optimistic locking.
 * Every update runs {@code UPDATE ... WHERE id = ? AND version = ?}; if someone else
 * changed the row first, 0 rows match and Hibernate throws, and the caller retries
 * with fresh data. Compare the job queue, which locks rows up front with SKIP LOCKED.
 */
@Entity
@Table(name = "products")
public class Product {

    @Id
    private UUID id;

    private String name;

    @Column(name = "price_cents")
    private long priceCents;

    private int stock;

    private boolean active;

    /** Null until first saved, which is how Spring Data knows the entity is new. */
    @Version
    private Long version;

    @Column(name = "created_at", insertable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", insertable = false, updatable = false)
    private Instant updatedAt;

    protected Product() {
        // for Hibernate
    }

    Product(UUID id, String name, long priceCents, int stock) {
        this.id = id;
        this.name = name;
        this.priceCents = priceCents;
        this.stock = stock;
        this.active = true;
    }

    void update(String name, long priceCents, int stock) {
        this.name = name;
        this.priceCents = priceCents;
        this.stock = stock;
    }

    void archive() {
        this.active = false;
    }

    /** @throws OutOfStockException if fewer than {@code quantity} are left (stock is unchanged) */
    void take(int quantity) {
        if (quantity > stock) {
            throw new OutOfStockException(id, quantity, stock);
        }
        stock -= quantity;
    }

    void putBack(int quantity) {
        stock += quantity;
    }

    public UUID getId() { return id; }
    public String getName() { return name; }
    public long getPriceCents() { return priceCents; }
    public int getStock() { return stock; }
    public boolean isActive() { return active; }
    public Long getVersion() { return version; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
