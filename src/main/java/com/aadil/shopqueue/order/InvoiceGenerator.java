package com.aadil.shopqueue.order;

import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Stand-in for rendering and storing the invoice PDF. Returns the invoice number printed on it. */
@Component
class InvoiceGenerator {

    private static final Logger log = LoggerFactory.getLogger(InvoiceGenerator.class);

    String generate(ShopOrder order) {
        String number = "INV-" + order.getId().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        log.info("Generated invoice {} for order {}", number, order.getId());
        return number;
    }
}
