package pl.jollycart.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;

import pl.jollycart.offer.Offer;
import pl.jollycart.offer.OfferRepository;
import pl.jollycart.offer.OfferStatus;
import pl.jollycart.offer.OfferType;
import pl.jollycart.user.AccountStatus;
import pl.jollycart.user.AuthProvider;
import pl.jollycart.user.Role;
import pl.jollycart.user.User;
import pl.jollycart.user.UserRepository;

@ExtendWith(MockitoExtension.class)
class ModerationServiceTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private OfferRepository offerRepository;

    @Mock
    private ContentCleanupService contentCleanupService;

    @Mock
    private AuditService auditService;

    private ModerationService service;

    private User moderator;
    private User admin;
    private User regular;

    @BeforeEach
    void setUp() {
        service = new ModerationService(
                userRepository, offerRepository, contentCleanupService, auditService);

        moderator = user(1L, "mod@example.com", "mod", Role.MODERATOR);
        admin = user(2L, "admin@example.com", "admin", Role.ADMIN);
        regular = user(3L, "user@example.com", "user", Role.USER);
    }

    private static User user(Long id, String email, String nickname, Role role) {
        User u = new User();
        u.setId(id);
        u.setEmail(email);
        u.setNickname(nickname);
        u.setRole(role);
        u.setStatus(AccountStatus.ACTIVE);
        u.setAuthProvider(AuthProvider.LOCAL);
        return u;
    }

    private static Offer offer(Long id, String title, User owner) {
        Offer o = new Offer();
        o.setId(id);
        o.setTitle(title);
        o.setPrice(new BigDecimal("10.00"));
        o.setStatus(OfferStatus.ACTIVE);
        o.setType(OfferType.SALE);
        o.setUser(owner);
        return o;
    }

    private StaffOperationException assertStaffError(HttpStatus status, Runnable action) {
        StaffOperationException ex = assertThrows(StaffOperationException.class, action::run);
        assertEquals(status, ex.getStatus());
        return ex;
    }

    // ---------------- ban ----------------

    @Test
    void moderatorShouldBanRegularUser() {
        when(userRepository.findByEmail("mod@example.com")).thenReturn(Optional.of(moderator));
        when(userRepository.findById(3L)).thenReturn(Optional.of(regular));
        when(userRepository.save(any(User.class))).thenAnswer(i -> i.getArgument(0));
        when(offerRepository.countByUserId(3L)).thenReturn(4L);

        StaffUserResponse response = service.banUser("mod@example.com", 3L, "  Spam  ");

        assertEquals(AccountStatus.BANNED, regular.getStatus());
        assertEquals("Spam", regular.getBanReason());
        assertNotNull(regular.getBannedAt());
        assertEquals(1L, regular.getBannedById());
        assertEquals(AccountStatus.BANNED, response.status());
        assertEquals(4L, response.offersCount());

        ArgumentCaptor<String> details = ArgumentCaptor.forClass(String.class);
        verify(auditService).log(eq(moderator), eq(AuditAction.USER_BANNED),
                eq("USER"), eq(3L), details.capture());
        assertTrue(details.getValue().contains("Powód: Spam"));
    }

    @Test
    void shouldRejectBanWhenActorNotFound() {
        when(userRepository.findByEmail("ghost@example.com")).thenReturn(Optional.empty());

        StaffOperationException ex = assertStaffError(HttpStatus.FORBIDDEN,
                () -> service.banUser("ghost@example.com", 3L, "x"));

        assertEquals("Nie znaleziono konta wykonującego akcję", ex.getMessage());
    }

    @Test
    void shouldRejectBanWhenTargetNotFound() {
        when(userRepository.findByEmail("mod@example.com")).thenReturn(Optional.of(moderator));
        when(userRepository.findById(99L)).thenReturn(Optional.empty());

        StaffOperationException ex = assertStaffError(HttpStatus.NOT_FOUND,
                () -> service.banUser("mod@example.com", 99L, "x"));

        assertEquals("Użytkownik nie został znaleziony", ex.getMessage());
    }

    @Test
    void shouldRejectSelfBan() {
        when(userRepository.findByEmail("mod@example.com")).thenReturn(Optional.of(moderator));
        when(userRepository.findById(1L)).thenReturn(Optional.of(moderator));

        StaffOperationException ex = assertStaffError(HttpStatus.FORBIDDEN,
                () -> service.banUser("mod@example.com", 1L, "x"));

        assertEquals("Nie możesz wykonać tej akcji na własnym koncie", ex.getMessage());
        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    void shouldRejectBanOfAdministrator() {
        when(userRepository.findByEmail("mod@example.com")).thenReturn(Optional.of(moderator));
        when(userRepository.findById(2L)).thenReturn(Optional.of(admin));

        StaffOperationException ex = assertStaffError(HttpStatus.FORBIDDEN,
                () -> service.banUser("mod@example.com", 2L, "x"));

        assertEquals("Nie można moderować administratora", ex.getMessage());
    }

    @Test
    void moderatorShouldNotBanAnotherModerator() {
        User other = user(4L, "mod2@example.com", "mod2", Role.MODERATOR);
        when(userRepository.findByEmail("mod@example.com")).thenReturn(Optional.of(moderator));
        when(userRepository.findById(4L)).thenReturn(Optional.of(other));

        StaffOperationException ex = assertStaffError(HttpStatus.FORBIDDEN,
                () -> service.banUser("mod@example.com", 4L, "x"));

        assertEquals("Tylko administrator może moderować moderatora", ex.getMessage());
    }

    @Test
    void adminShouldBanModerator() {
        when(userRepository.findByEmail("admin@example.com")).thenReturn(Optional.of(admin));
        when(userRepository.findById(1L)).thenReturn(Optional.of(moderator));
        when(userRepository.save(any(User.class))).thenAnswer(i -> i.getArgument(0));

        StaffUserResponse response = service.banUser("admin@example.com", 1L, "Nadużycia");

        assertEquals(AccountStatus.BANNED, response.status());
        assertEquals(2L, moderator.getBannedById());
    }

    @Test
    void shouldRejectBanOfAlreadyBannedUser() {
        regular.setStatus(AccountStatus.BANNED);
        when(userRepository.findByEmail("mod@example.com")).thenReturn(Optional.of(moderator));
        when(userRepository.findById(3L)).thenReturn(Optional.of(regular));

        StaffOperationException ex = assertStaffError(HttpStatus.CONFLICT,
                () -> service.banUser("mod@example.com", 3L, "x"));

        assertEquals("Użytkownik jest już zablokowany", ex.getMessage());
        verify(auditService, never()).log(any(), any(), any(), any(), any());
    }

    // ---------------- unban ----------------

    @Test
    void shouldUnbanUserAndClearBanData() {
        regular.setStatus(AccountStatus.BANNED);
        regular.setBanReason("Spam");
        regular.setBannedById(1L);
        when(userRepository.findByEmail("mod@example.com")).thenReturn(Optional.of(moderator));
        when(userRepository.findById(3L)).thenReturn(Optional.of(regular));
        when(userRepository.save(any(User.class))).thenAnswer(i -> i.getArgument(0));

        StaffUserResponse response = service.unbanUser("mod@example.com", 3L);

        assertEquals(AccountStatus.ACTIVE, response.status());
        assertNull(regular.getBanReason());
        assertNull(regular.getBannedAt());
        assertNull(regular.getBannedById());
        verify(auditService).log(eq(moderator), eq(AuditAction.USER_UNBANNED),
                eq("USER"), eq(3L), any(String.class));
    }

    @Test
    void shouldRejectUnbanOfActiveUser() {
        when(userRepository.findByEmail("mod@example.com")).thenReturn(Optional.of(moderator));
        when(userRepository.findById(3L)).thenReturn(Optional.of(regular));

        StaffOperationException ex = assertStaffError(HttpStatus.CONFLICT,
                () -> service.unbanUser("mod@example.com", 3L));

        assertEquals("Użytkownik nie jest zablokowany", ex.getMessage());
        verify(userRepository, never()).save(any(User.class));
    }

    // ---------------- usuwanie ogłoszeń ----------------

    @Test
    void shouldDeleteOfferWithReasonAndAuditIt() {
        Offer offer = offer(10L, "Rower", regular);
        when(userRepository.findByEmail("mod@example.com")).thenReturn(Optional.of(moderator));
        when(offerRepository.findById(10L)).thenReturn(Optional.of(offer));

        service.deleteOffer("mod@example.com", 10L, " Oszustwo ");

        ArgumentCaptor<String> details = ArgumentCaptor.forClass(String.class);
        verify(auditService).log(eq(moderator), eq(AuditAction.OFFER_DELETED),
                eq("OFFER"), eq(10L), details.capture());
        assertTrue(details.getValue().contains("\"Rower\""));
        assertTrue(details.getValue().endsWith("Powód: Oszustwo"));
        verify(contentCleanupService).deleteOffer(10L);
    }

    @Test
    void shouldDeleteOfferWithoutReason() {
        Offer offer = offer(10L, "Rower", regular);
        when(userRepository.findByEmail("mod@example.com")).thenReturn(Optional.of(moderator));
        when(offerRepository.findById(10L)).thenReturn(Optional.of(offer));

        service.deleteOffer("mod@example.com", 10L, null);

        ArgumentCaptor<String> details = ArgumentCaptor.forClass(String.class);
        verify(auditService).log(any(), eq(AuditAction.OFFER_DELETED),
                any(), eq(10L), details.capture());
        assertTrue(!details.getValue().contains("Powód"));
        verify(contentCleanupService).deleteOffer(10L);
    }

    @Test
    void shouldReturnNotFoundForMissingOffer() {
        when(userRepository.findByEmail("mod@example.com")).thenReturn(Optional.of(moderator));
        when(offerRepository.findById(10L)).thenReturn(Optional.empty());

        StaffOperationException ex = assertStaffError(HttpStatus.NOT_FOUND,
                () -> service.deleteOffer("mod@example.com", 10L, null));

        assertEquals("Ogłoszenie nie zostało znalezione", ex.getMessage());
        verify(contentCleanupService, never()).deleteOffer(any());
    }

    @Test
    void moderatorShouldNotDeleteAdminOffer() {
        Offer offer = offer(11L, "Oferta admina", admin);
        when(userRepository.findByEmail("mod@example.com")).thenReturn(Optional.of(moderator));
        when(offerRepository.findById(11L)).thenReturn(Optional.of(offer));

        StaffOperationException ex = assertStaffError(HttpStatus.FORBIDDEN,
                () -> service.deleteOffer("mod@example.com", 11L, null));

        assertEquals("Nie możesz usuwać ogłoszeń administratora", ex.getMessage());
        verify(contentCleanupService, never()).deleteOffer(any());
    }

    @Test
    void adminShouldDeleteOwnOffer() {
        Offer offer = offer(11L, "Oferta admina", admin);
        when(userRepository.findByEmail("admin@example.com")).thenReturn(Optional.of(admin));
        when(offerRepository.findById(11L)).thenReturn(Optional.of(offer));

        service.deleteOffer("admin@example.com", 11L, null);

        verify(contentCleanupService).deleteOffer(11L);
    }

    // ---------------- wyszukiwanie ----------------

    @Test
    @SuppressWarnings("unchecked")
    void searchUsersShouldClampPagingAndMapResults() {
        Page<User> page = new PageImpl<>(List.of(regular), PageRequest.of(0, 100), 1);
        when(userRepository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(page);
        when(offerRepository.countByUserId(3L)).thenReturn(2L);

        PageResponse<StaffUserResponse> response =
                service.searchUsers("user", Role.USER, AccountStatus.ACTIVE, -5, 1000);

        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(userRepository).findAll(any(Specification.class), pageable.capture());
        assertEquals(0, pageable.getValue().getPageNumber());
        assertEquals(100, pageable.getValue().getPageSize());

        assertEquals(1, response.items().size());
        assertEquals("user", response.items().get(0).nickname());
        assertEquals(2L, response.items().get(0).offersCount());
        assertEquals(1L, response.totalItems());
    }

    @Test
    @SuppressWarnings("unchecked")
    void searchUsersShouldUseMinimumPageSizeOfOne() {
        when(userRepository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));

        service.searchUsers(null, null, null, 2, 0);

        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(userRepository).findAll(any(Specification.class), pageable.capture());
        assertEquals(2, pageable.getValue().getPageNumber());
        assertEquals(1, pageable.getValue().getPageSize());
    }

    @Test
    @SuppressWarnings("unchecked")
    void searchOffersShouldMapToStaffResponses() {
        Offer offer = offer(10L, "Rower", regular);
        when(offerRepository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(offer)));

        PageResponse<StaffOfferResponse> response =
                service.searchOffers("rower", 3L, OfferStatus.ACTIVE, 0, 20);

        assertEquals(1, response.items().size());
        StaffOfferResponse item = response.items().get(0);
        assertEquals(10L, item.id());
        assertEquals("Rower", item.title());
        assertEquals(3L, item.userId());
        assertEquals("user", item.userNickname());
    }

    @Test
    void getUserShouldReturnNotFoundForMissingUser() {
        when(userRepository.findById(99L)).thenReturn(Optional.empty());

        assertStaffError(HttpStatus.NOT_FOUND, () -> service.getUser(99L));
    }

    @Test
    void getUserShouldIncludeOffersCount() {
        when(userRepository.findById(3L)).thenReturn(Optional.of(regular));
        when(offerRepository.countByUserId(3L)).thenReturn(7L);

        StaffUserResponse response = service.getUser(3L);

        assertEquals(3L, response.id());
        assertEquals(7L, response.offersCount());
    }
}
