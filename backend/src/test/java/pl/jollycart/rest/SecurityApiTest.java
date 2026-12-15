package pl.jollycart.rest;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;

import pl.jollycart.integration.IntegrationTestSupport;
import pl.jollycart.user.AccountStatus;
import pl.jollycart.user.Role;
import pl.jollycart.user.User;

/** Uwierzytelnianie, autoryzacja według ról, blokada kont i ochrona CSRF. */
class SecurityApiTest extends IntegrationTestSupport {

    @ParameterizedTest
    @ValueSource(strings = {
            "/api/users/me",
            "/api/conversations",
            "/api/orders/purchases",
            "/api/orders/sales",
            "/api/notifications",
            "/api/job-applications/me",
            "/api/admin/audit-log",
            "/api/moderation/users"
    })
    void protectedEndpointsReturn401ForAnonymous(String path) throws Exception {
        mockMvc.perform(get(path))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void regularUserIsForbiddenFromStaffPanels() throws Exception {
        createUser("user@example.com", "user", Role.USER);
        MockHttpSession session = login("user@example.com");

        mockMvc.perform(get("/api/admin/audit-log").session(session))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/moderation/users").session(session))
                .andExpect(status().isForbidden());
    }

    @Test
    void moderatorSeesModerationButNotAdminPanel() throws Exception {
        createUser("mod@example.com", "moderator", Role.MODERATOR);
        MockHttpSession session = login("mod@example.com");

        mockMvc.perform(get("/api/moderation/users").session(session))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/admin/audit-log").session(session))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminSeesBothPanels() throws Exception {
        createUser("boss@example.com", "boss", Role.ADMIN);
        MockHttpSession session = login("boss@example.com");

        mockMvc.perform(get("/api/admin/audit-log").session(session))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/moderation/users").session(session))
                .andExpect(status().isOk());
    }

    @Test
    void adminWithTemporaryPasswordMustChangeItFirst() throws Exception {
        User admin = createUser("temp@example.com", "tempadmin", Role.ADMIN);
        admin.setPasswordChangeRequired(true);
        userRepository.saveAndFlush(admin);
        MockHttpSession session = login("temp@example.com");

        mockMvc.perform(get("/api/admin/audit-log").session(session))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.passwordChangeRequired").value(true));
    }

    @Test
    void roleChangeTakesEffectWithoutRelogin() throws Exception {
        User user = createUser("promo@example.com", "promo", Role.USER);
        MockHttpSession session = login("promo@example.com");

        mockMvc.perform(get("/api/moderation/users").session(session))
                .andExpect(status().isForbidden());

        user.setRole(Role.MODERATOR);
        userRepository.saveAndFlush(user);

        mockMvc.perform(get("/api/moderation/users").session(session))
                .andExpect(status().isOk());
    }

    @Test
    void banCutsOffActiveSessionImmediately() throws Exception {
        User user = createUser("soonbanned@example.com", "soonbanned", Role.USER);
        MockHttpSession session = login("soonbanned@example.com");

        mockMvc.perform(get("/api/auth/me").session(session))
                .andExpect(status().isOk());

        user.setStatus(AccountStatus.BANNED);
        user.setBanReason("Naruszenie regulaminu");
        userRepository.saveAndFlush(user);

        mockMvc.perform(get("/api/auth/me").session(session))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.banned").value(true))
                .andExpect(jsonPath("$.reason").value("Naruszenie regulaminu"));
    }

    @Test
    void deletedAccountSessionIsRejected() throws Exception {
        User user = createUser("gone@example.com", "gone", Role.USER);
        MockHttpSession session = login("gone@example.com");

        userRepository.delete(user);
        userRepository.flush();

        mockMvc.perform(get("/api/auth/me").session(session))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Konto nie istnieje"));
    }

    // Warstwa 1: filtr CORS odrzuca żądanie z obcym nagłówkiem Origin (odpowiedź tekstowa).
    @Test
    void requestWithForeignOriginIsRejectedByCors() throws Exception {
        createUser("csrf@example.com", "csrfuser", Role.USER);
        MockHttpSession session = login("csrf@example.com");

        mockMvc.perform(post("/api/offers")
                        .session(session)
                        .header("Origin", "https://evil.example.org")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(offerJson("Atak CSRF")))
                .andExpect(status().isForbidden());
    }

    // Warstwa 2: OriginCheckFilter odrzuca żądanie bez Origin, ale z obcym Referer.
    @Test
    void stateChangingRequestWithForeignRefererIsBlockedByOriginFilter() throws Exception {
        createUser("csrf2@example.com", "csrfuser2", Role.USER);
        MockHttpSession session = login("csrf2@example.com");

        mockMvc.perform(post("/api/offers")
                        .session(session)
                        .header("Referer", "https://evil.example.org/strona")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(offerJson("Atak CSRF")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("Żądanie z niedozwolonego źródła"));
    }

    @Test
    void stateChangingRequestWithAllowedRefererPasses() throws Exception {
        createUser("csrf3@example.com", "csrfuser3", Role.USER);
        MockHttpSession session = login("csrf3@example.com");

        mockMvc.perform(post("/api/offers")
                        .session(session)
                        .header("Referer", "http://localhost:5500/frontend/pages/index.html")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(offerJson("Z dozwolonego Referera")))
                .andExpect(status().isCreated());
    }

    @Test
    void stateChangingRequestFromAllowedFrontendOriginPasses() throws Exception {
        createUser("okorigin@example.com", "okorigin", Role.USER);
        MockHttpSession session = login("okorigin@example.com");

        mockMvc.perform(post("/api/offers")
                        .session(session)
                        .header("Origin", "http://localhost:5500")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(offerJson("Z dozwolonego źródła")))
                .andExpect(status().isCreated());
    }

    @Test
    void readOnlyRequestsAreNotSubjectToOriginCheck() throws Exception {
        // GET z obcym Referer (bez Origin) nie podlega sprawdzaniu źródła
        mockMvc.perform(get("/api/offers").header("Referer", "https://evil.example.org/"))
                .andExpect(status().isOk());
    }
}
