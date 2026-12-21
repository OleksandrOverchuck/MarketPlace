package pl.jollycart.integration;

import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import pl.jollycart.auth.EmailService;
import pl.jollycart.category.CategoryRepository;
import pl.jollycart.user.AuthProvider;
import pl.jollycart.user.Role;
import pl.jollycart.user.User;
import pl.jollycart.user.UserRepository;

/**
 * Wspólna baza testów integracyjnych: pełny kontekst Springa, baza H2 (profil "test"),
 * prawdziwy łańcuch filtrów Spring Security. Każdy test działa w transakcji,
 * która jest wycofywana po zakończeniu, więc testy nie wpływają na siebie.
 * Wysyłka e-maili jest podmieniona na atrapę.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
public abstract class IntegrationTestSupport {

    protected static final String PASSWORD = "Haslo12345";

    @Autowired
    protected WebApplicationContext context;

    @Autowired
    protected UserRepository userRepository;

    @Autowired
    protected CategoryRepository categoryRepository;

    @Autowired
    protected PasswordEncoder passwordEncoder;

    @MockitoBean
    protected EmailService emailService;

    protected MockMvc mockMvc;

    @BeforeEach
    void setUpMockMvc() {
        mockMvc = MockMvcBuilders
                .webAppContextSetup(context)
                .apply(springSecurity())
                .build();
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    protected User createUser(String email, String nickname, Role role) {
        User user = new User();
        user.setEmail(email);
        user.setNickname(nickname);
        user.setPasswordHash(passwordEncoder.encode(PASSWORD));
        user.setAuthProvider(AuthProvider.LOCAL);
        user.setRole(role);
        return userRepository.saveAndFlush(user);
    }

    protected Long anyCategoryId() {
        return categoryRepository.findAll().get(0).getId();
    }

    /** Loguje użytkownika przez POST /api/auth/login i zwraca sesję HTTP. */
    protected MockHttpSession login(String email) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andReturn();

        return (MockHttpSession) result.getRequest().getSession(false);
    }

    protected String offerJson(String title) {
        return "{\"title\":\"" + title + "\","
                + "\"description\":\"Opis testowej oferty\","
                + "\"price\":100.00,"
                + "\"location\":\"Warszawa\","
                + "\"type\":\"SALE\","
                + "\"categoryId\":" + anyCategoryId() + "}";
    }
}
