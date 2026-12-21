package pl.jollycart.rest;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;

import pl.jollycart.integration.IntegrationTestSupport;
import pl.jollycart.user.AccountStatus;
import pl.jollycart.user.Role;
import pl.jollycart.user.User;

/** Rejestracja, weryfikacja e-mail, logowanie i sesja - przez interfejs REST. */
class AuthApiTest extends IntegrationTestSupport {

    private String registerJson(String nick, String email, String pass, String confirm) {
        return "{\"nickname\":\"" + nick + "\",\"email\":\"" + email
                + "\",\"password\":\"" + pass + "\",\"confirmPassword\":\"" + confirm + "\"}";
    }

    @Test
    void fullRegistrationFlowCreatesAccountThatCanLogIn() throws Exception {
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(registerJson("nowy_user", "nowy@example.com", PASSWORD, PASSWORD)))
                .andExpect(status().isAccepted());

        // Konto nie powstaje przed weryfikacją kodu
        org.junit.jupiter.api.Assertions.assertTrue(
                userRepository.findByEmail("nowy@example.com").isEmpty());

        ArgumentCaptor<String> code = ArgumentCaptor.forClass(String.class);
        verify(emailService).sendVerificationCode(eq("nowy@example.com"), code.capture(), anyLong());

        mockMvc.perform(post("/api/auth/verify-email")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"nowy@example.com\",\"code\":\"" + code.getValue() + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value("nowy@example.com"))
                .andExpect(jsonPath("$.nickname").value("nowy_user"));

        MockHttpSession session = login("nowy@example.com");

        mockMvc.perform(get("/api/auth/me").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("nowy@example.com"));
    }

    @Test
    void registrationRejectsInvalidFieldsWithMessagesPerField() throws Exception {
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(registerJson("ab", "to-nie-email", "krotkie", "krotkie")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.nickname").value("Nickname musi mieć od 3 do 30 znaków"))
                .andExpect(jsonPath("$.email").value("Podaj poprawny adres email"))
                .andExpect(jsonPath("$.password").value("Hasło musi mieć od 8 do 100 znaków"));
    }

    @Test
    void registrationRejectsMismatchedPasswords() throws Exception {
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(registerJson("user123", "a@example.com", PASSWORD, "Inne12345")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Hasła nie są zgodne"));
    }

    @Test
    void registrationRejectsTakenEmail() throws Exception {
        createUser("zajety@example.com", "zajety", Role.USER);

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(registerJson("inny_nick", "zajety@example.com", PASSWORD, PASSWORD)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Email jest już zajęty"));
    }

    @Test
    void verifyRejectsWrongCode() throws Exception {
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(registerJson("kod_user", "kod@example.com", PASSWORD, PASSWORD)))
                .andExpect(status().isAccepted());

        // Kod losowy, ale na pewno inny niż wysłany (kod zwykle nie zaczyna się od 000000)
        mockMvc.perform(post("/api/auth/verify-email")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"kod@example.com\",\"code\":\"000000\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void verifyRejectsNonNumericCode() throws Exception {
        mockMvc.perform(post("/api/auth/verify-email")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"x@example.com\",\"code\":\"abcdef\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("Kod składa się wyłącznie z cyfr"));
    }

    @Test
    void loginReturnsUserAndEstablishesSession() throws Exception {
        createUser("login@example.com", "loginuser", Role.USER);

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"login@example.com\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("login@example.com"));
    }

    @Test
    void loginWithWrongPasswordReturns401() throws Exception {
        createUser("zle@example.com", "zleuser", Role.USER);

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"zle@example.com\",\"password\":\"zle-haslo\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void loginWithUnknownEmailReturns401() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"brak@example.com\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void loginValidatesRequestBody() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"\",\"password\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.password").value("Hasło jest wymagane"));
    }

    @Test
    void bannedUserCannotLogInAndGetsReason() throws Exception {
        User user = createUser("ban@example.com", "banned", Role.USER);
        user.setStatus(AccountStatus.BANNED);
        user.setBanReason("Spam");
        userRepository.saveAndFlush(user);

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"ban@example.com\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.banned").value(true))
                .andExpect(jsonPath("$.reason").value("Spam"));
    }

    @Test
    void meRequiresAuthentication() throws Exception {
        mockMvc.perform(get("/api/auth/me"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void logoutReturns204() throws Exception {
        createUser("out@example.com", "outuser", Role.USER);
        MockHttpSession session = login("out@example.com");

        mockMvc.perform(post("/api/auth/logout").session(session))
                .andExpect(status().isNoContent());
    }
}
