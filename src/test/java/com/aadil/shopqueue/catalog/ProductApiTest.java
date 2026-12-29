package com.aadil.shopqueue.catalog;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aadil.shopqueue.PostgresIntegrationTest;
import com.jayway.jsonpath.JsonPath;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** Public catalog and admin product management over HTTP. */
@AutoConfigureMockMvc
class ProductApiTest extends PostgresIntegrationTest {

    private static final String KETTLE = """
            {"name": "Kettle", "priceCents": 3499, "stock": 12}
            """;

    private final MockMvc mvc;
    private final JdbcTemplate jdbc;

    @Autowired
    ProductApiTest(MockMvc mvc, JdbcTemplate jdbc) {
        this.mvc = mvc;
        this.jdbc = jdbc;
    }

    @BeforeEach
    void cleanTables() {
        jdbc.update("TRUNCATE stock_reservations, products");
    }

    // --- admin -----------------------------------------------------------

    @Test
    void adminCreatesAProductAtVersionZero() throws Exception {
        create(KETTLE)
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", org.hamcrest.Matchers.startsWith("/api/products/")))
                .andExpect(jsonPath("$.name").value("Kettle"))
                .andExpect(jsonPath("$.priceCents").value(3499))
                .andExpect(jsonPath("$.stock").value(12))
                .andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.createdAt").exists());
    }

    @Test
    void invalidProductsAreRejectedWith400() throws Exception {
        create("{\"name\": \" \", \"priceCents\": 100, \"stock\": 1}").andExpect(status().isBadRequest());
        create("{\"name\": \"Kettle\", \"priceCents\": 0, \"stock\": 1}").andExpect(status().isBadRequest());
        create("{\"name\": \"Kettle\", \"priceCents\": 100, \"stock\": -1}").andExpect(status().isBadRequest());
        create("{\"name\": \"Kettle\", \"priceCents\": 100}").andExpect(status().isBadRequest());
    }

    @Test
    void updateWithTheCurrentVersionSucceedsAndBumpsIt() throws Exception {
        String id = idOf(create(KETTLE));

        update(id, "Steel kettle", 3999, 20, 0)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Steel kettle"))
                .andExpect(jsonPath("$.priceCents").value(3999))
                .andExpect(jsonPath("$.stock").value(20))
                .andExpect(jsonPath("$.version").value(1));
    }

    @Test
    void updateWithAStaleVersionIsRefusedWith409() throws Exception {
        String id = idOf(create(KETTLE));
        update(id, "Steel kettle", 3999, 20, 0).andExpect(status().isOk()); // now version 1

        // A second admin still holding version 0 must not overwrite that change.
        update(id, "Copper kettle", 4999, 5, 0)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("version 0")));

        mvc.perform(get("/api/products/{id}", id)).andExpect(jsonPath("$.name").value("Steel kettle"));
    }

    @Test
    void archivedProductsDisappearFromTheCatalog() throws Exception {
        String id = idOf(create(KETTLE));

        mvc.perform(delete("/api/admin/products/{id}", id).with(admin())).andExpect(status().isNoContent());

        mvc.perform(get("/api/products/{id}", id)).andExpect(status().isNotFound());
        mvc.perform(get("/api/products")).andExpect(jsonPath("$", hasSize(0)));
        update(id, "Kettle", 3499, 12, 1).andExpect(status().isNotFound());
    }

    @Test
    void customersCannotManageProducts() throws Exception {
        mvc.perform(post("/api/admin/products").contentType(MediaType.APPLICATION_JSON).content(KETTLE).with(customer()))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/admin/products").contentType(MediaType.APPLICATION_JSON).content(KETTLE))
                .andExpect(status().isUnauthorized());
    }

    // --- public ----------------------------------------------------------

    @Test
    void anyoneCanBrowseActiveProductsByName() throws Exception {
        create("{\"name\": \"Teapot\", \"priceCents\": 2500, \"stock\": 3}");
        create(KETTLE);

        mvc.perform(get("/api/products"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].name").value("Kettle"))
                .andExpect(jsonPath("$[1].name").value("Teapot"));
    }

    @Test
    void unknownProductIs404() throws Exception {
        mvc.perform(get("/api/products/{id}", UUID.randomUUID())).andExpect(status().isNotFound());
    }

    // --- helpers ---------------------------------------------------------

    private ResultActions create(String body) throws Exception {
        return mvc.perform(post("/api/admin/products").contentType(MediaType.APPLICATION_JSON).content(body).with(admin()));
    }

    private ResultActions update(String id, String name, long priceCents, int stock, long version) throws Exception {
        return mvc.perform(put("/api/admin/products/{id}", id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\": \"%s\", \"priceCents\": %d, \"stock\": %d, \"version\": %d}"
                        .formatted(name, priceCents, stock, version))
                .with(admin()));
    }

    private static String idOf(ResultActions result) throws Exception {
        return JsonPath.read(result.andReturn().getResponse().getContentAsString(), "$.id");
    }

    private static RequestPostProcessor admin() {
        return jwt().jwt(t -> t.subject(UUID.randomUUID().toString())).authorities(new SimpleGrantedAuthority("ROLE_ADMIN"));
    }

    private static RequestPostProcessor customer() {
        return jwt().jwt(t -> t.subject(UUID.randomUUID().toString())).authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"));
    }
}
