package com.aadil.shopqueue.catalog;

import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProductService {

    private final ProductRepository products;
    private final EntityManager entityManager;

    public ProductService(ProductRepository products, EntityManager entityManager) {
        this.products = products;
        this.entityManager = entityManager;
    }

    @Transactional(readOnly = true)
    public List<ProductResponse> listActive() {
        return products.findByActiveTrueOrderByNameAsc().stream().map(ProductResponse::from).toList();
    }

    /** @throws ProductNotFoundException also for archived products */
    @Transactional(readOnly = true)
    public ProductResponse get(UUID id) {
        return ProductResponse.from(products.findById(id)
                .filter(Product::isActive)
                .orElseThrow(() -> new ProductNotFoundException(id)));
    }

    @Transactional
    public ProductResponse create(ProductRequests.Create request) {
        Product product = new Product(UUID.randomUUID(), request.name().trim(), request.priceCents(), request.stock());
        return saveAndReload(product);
    }

    /**
     * @throws StaleProductException the product changed since the admin read {@code request.version()},
     *                               e.g. another admin's edit or an order taking stock
     */
    @Transactional
    public ProductResponse update(UUID id, ProductRequests.Update request) {
        Product product = products.findById(id)
                .filter(Product::isActive)
                .orElseThrow(() -> new ProductNotFoundException(id));
        if (!product.getVersion().equals(request.version())) {
            throw new StaleProductException(id, request.version(), product.getVersion());
        }
        product.update(request.name().trim(), request.priceCents(), request.stock());
        return saveAndReload(product);
    }

    /** Hides the product and stops new orders for it. Existing orders and reservations are unaffected. */
    @Transactional
    public void archive(UUID id) {
        Product product = products.findById(id).orElseThrow(() -> new ProductNotFoundException(id));
        product.archive();
        products.saveAndFlush(product);
    }

    /** Flushes (so a version conflict surfaces here) and re-reads DB-set columns like updated_at. */
    private ProductResponse saveAndReload(Product product) {
        Product saved = products.saveAndFlush(product);
        entityManager.refresh(saved);
        return ProductResponse.from(saved);
    }
}
