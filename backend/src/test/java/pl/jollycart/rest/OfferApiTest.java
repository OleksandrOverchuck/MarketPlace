package pl.jollycart.rest;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MvcResult;

import pl.jollycart.integration.IntegrationTestSupport;
import pl.jollycart.user.Role;

/** Interfejs REST ogłoszeń i kategorii: kody statusu, walidacja i uprawnienia. */
class OfferApiTest extends IntegrationTestSupport {

    @Test
    void publicOfferListAndCategoriesAreAvailableWithoutLogin() throws Exception {
        mockMvc.perform(get("/api/offers"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20));

        mockMvc.perform(get("/api/offers/count"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/categories"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").exists());
    }

    @Test
    void creatingOfferRequiresLogin() throws Exception {
        mockMvc.perform(post("/api/offers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(offerJson("Bez logowania")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void ownOffersListRequiresLogin() throws Exception {
        mockMvc.perform(get("/api/offers/me"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void loggedInUserCreatesAndReadsOffer() throws Exception {
        createUser("seller@example.com", "seller", Role.USER);
        MockHttpSession session = login("seller@example.com");

        MvcResult created = mockMvc.perform(post("/api/offers")
                        .session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(offerJson("Rower miejski")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.title").value("Rower miejski"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.type").value("SALE"))
                .andReturn();

        String body = created.getResponse().getContentAsString();
        String id = body.replaceAll(".*\"id\"\\s*:\\s*(\\d+).*", "$1");

        mockMvc.perform(get("/api/offers/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Rower miejski"));

        mockMvc.perform(get("/api/offers/me").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].title").value("Rower miejski"));
    }

    @Test
    void createOfferRejectsInvalidBody() throws Exception {
        createUser("seller2@example.com", "seller2", Role.USER);
        MockHttpSession session = login("seller2@example.com");

        mockMvc.perform(post("/api/offers")
                        .session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"\",\"description\":\"\",\"price\":-5}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void createOfferRejectsMalformedJson() throws Exception {
        createUser("seller3@example.com", "seller3", Role.USER);
        MockHttpSession session = login("seller3@example.com");

        mockMvc.perform(post("/api/offers")
                        .session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{to nie jest json"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void searchEndpointFiltersByQueryParameters() throws Exception {
        createUser("seller4@example.com", "seller4", Role.USER);
        MockHttpSession session = login("seller4@example.com");

        mockMvc.perform(post("/api/offers")
                        .session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(offerJson("Unikalny zegarek")))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/api/offers").param("search", "unikalny"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].title").value("Unikalny zegarek"));

        mockMvc.perform(get("/api/offers").param("search", "nieistniejacaFraza123"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.totalItems").value(0));
    }

    @Test
    void offerListIsSplitIntoPages() throws Exception {
        createUser("pages@example.com", "pages", Role.USER);
        MockHttpSession session = login("pages@example.com");

        for (int i = 1; i <= 21; i++) {
            mockMvc.perform(post("/api/offers")
                            .session(session)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(offerJson("Stronicowana " + i)))
                    .andExpect(status().isCreated());
        }

        mockMvc.perform(get("/api/offers").param("search", "stronicowana"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(20))
                .andExpect(jsonPath("$.totalItems").value(21))
                .andExpect(jsonPath("$.totalPages").value(2));

        mockMvc.perform(get("/api/offers").param("search", "stronicowana").param("page", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1));

        mockMvc.perform(get("/api/offers").param("search", "stronicowana").param("page", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.totalItems").value(21));
    }

    @Test
    void invalidEnumParameterReturns400() throws Exception {
        mockMvc.perform(get("/api/offers").param("type", "NIEZNANY"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void foreignOfferCannotBeDeleted() throws Exception {
        createUser("owner@example.com", "owner", Role.USER);
        createUser("intruder@example.com", "intruder", Role.USER);

        MockHttpSession ownerSession = login("owner@example.com");
        MvcResult created = mockMvc.perform(post("/api/offers")
                        .session(ownerSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(offerJson("Moja oferta")))
                .andExpect(status().isCreated())
                .andReturn();
        String id = created.getResponse().getContentAsString()
                .replaceAll(".*\"id\"\\s*:\\s*(\\d+).*", "$1");

        MockHttpSession intruderSession = login("intruder@example.com");
        mockMvc.perform(delete("/api/offers/" + id).session(intruderSession))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Nie możesz usunąć cudzej oferty"));

        mockMvc.perform(delete("/api/offers/" + id).session(ownerSession))
                .andExpect(status().isNoContent());
    }

    @Test
    void publicProfileIsAvailableWithoutLogin() throws Exception {
        var user = createUser("profil@example.com", "profil", Role.USER);

        mockMvc.perform(get("/api/users/" + user.getId() + "/profile"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nickname").value("profil"))
                .andExpect(jsonPath("$.ratingCount").value(0));
    }
}
