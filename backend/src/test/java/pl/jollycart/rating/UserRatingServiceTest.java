package pl.jollycart.rating;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import pl.jollycart.offer.OfferRepository;
import pl.jollycart.rating.dto.RatingSummaryResponse;
import pl.jollycart.rating.dto.UserProfileResponse;
import pl.jollycart.user.AccountStatus;
import pl.jollycart.user.User;
import pl.jollycart.user.UserRepository;

@ExtendWith(MockitoExtension.class)
class UserRatingServiceTest {

    @Mock
    private UserRatingRepository ratingRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private OfferRepository offerRepository;

    private UserRatingService service;

    private User rater;
    private User rated;

    @BeforeEach
    void setUp() {
        service = new UserRatingService(ratingRepository, userRepository, offerRepository);

        rater = user(1L, "rater@example.com");
        rated = user(2L, "rated@example.com");
    }

    private static User user(Long id, String email) {
        User u = new User();
        u.setId(id);
        u.setEmail(email);
        u.setNickname("user" + id);
        return u;
    }

    @Test
    void shouldCreateNewRatingAndReturnRoundedSummary() {
        when(userRepository.findById(2L)).thenReturn(Optional.of(rated));
        when(userRepository.findByEmail("rater@example.com")).thenReturn(Optional.of(rater));
        when(ratingRepository.findByRaterIdAndRatedUserId(1L, 2L))
                .thenReturn(Optional.empty());
        when(ratingRepository.findAverageStars(2L)).thenReturn(4.666);
        when(ratingRepository.countByRatedUserId(2L)).thenReturn(3L);

        RatingSummaryResponse summary = service.rate(2L, "rater@example.com", 5);

        ArgumentCaptor<UserRating> captor = ArgumentCaptor.forClass(UserRating.class);
        verify(ratingRepository).save(captor.capture());
        assertEquals(5, captor.getValue().getStars());
        assertEquals(rater, captor.getValue().getRater());
        assertEquals(rated, captor.getValue().getRatedUser());

        assertEquals(4.7, summary.averageRating());
        assertEquals(3L, summary.ratingCount());
    }

    @Test
    void shouldOverwriteExistingRating() {
        UserRating existing = new UserRating();
        existing.setRater(rater);
        existing.setRatedUser(rated);
        existing.setStars(2);

        when(userRepository.findById(2L)).thenReturn(Optional.of(rated));
        when(userRepository.findByEmail("rater@example.com")).thenReturn(Optional.of(rater));
        when(ratingRepository.findByRaterIdAndRatedUserId(1L, 2L))
                .thenReturn(Optional.of(existing));
        when(ratingRepository.findAverageStars(2L)).thenReturn(4.0);
        when(ratingRepository.countByRatedUserId(2L)).thenReturn(1L);

        RatingSummaryResponse summary = service.rate(2L, "rater@example.com", 4);

        assertEquals(4, existing.getStars());
        verify(ratingRepository).save(existing);
        assertEquals(4, summary.myRating());
    }

    @Test
    void shouldRejectStarsOutOfRange() {
        assertThrows(IllegalArgumentException.class, () -> service.rate(2L, "rater@example.com", 0));
        assertThrows(IllegalArgumentException.class, () -> service.rate(2L, "rater@example.com", 6));
        verify(ratingRepository, never()).save(any(UserRating.class));
    }

    @Test
    void shouldRejectSelfRating() {
        when(userRepository.findById(1L)).thenReturn(Optional.of(rater));
        when(userRepository.findByEmail("rater@example.com")).thenReturn(Optional.of(rater));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> service.rate(1L, "rater@example.com", 5));

        assertEquals("Nie możesz ocenić samego siebie", ex.getMessage());
        verify(ratingRepository, never()).save(any(UserRating.class));
    }

    @Test
    void shouldReturnUnauthorizedWhenRaterIsNotLoggedIn() {
        when(userRepository.findById(2L)).thenReturn(Optional.of(rated));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service.rate(2L, null, 5));

        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
    }

    @Test
    void shouldReturnNotFoundForBannedUser() {
        rated.setStatus(AccountStatus.BANNED);
        when(userRepository.findById(2L)).thenReturn(Optional.of(rated));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service.rate(2L, "rater@example.com", 5));

        assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
    }

    @Test
    void shouldReturnNotFoundForMissingUser() {
        when(userRepository.findById(99L)).thenReturn(Optional.empty());

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service.getProfile(99L, null));

        assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
    }

    @Test
    void shouldRemoveRating() {
        when(userRepository.findById(2L)).thenReturn(Optional.of(rated));
        when(userRepository.findByEmail("rater@example.com")).thenReturn(Optional.of(rater));
        when(ratingRepository.findAverageStars(2L)).thenReturn(null);
        when(ratingRepository.countByRatedUserId(2L)).thenReturn(0L);
        when(ratingRepository.findByRaterIdAndRatedUserId(1L, 2L)).thenReturn(Optional.empty());

        RatingSummaryResponse summary = service.removeRating(2L, "rater@example.com");

        verify(ratingRepository).deleteByRaterIdAndRatedUserId(1L, 2L);
        assertEquals(0.0, summary.averageRating());
        assertEquals(0L, summary.ratingCount());
        assertNull(summary.myRating());
    }

    @Test
    void shouldBuildProfileForAnonymousViewer() {
        when(userRepository.findById(2L)).thenReturn(Optional.of(rated));
        when(ratingRepository.findAverageStars(2L)).thenReturn(3.0);
        when(ratingRepository.countByRatedUserId(2L)).thenReturn(2L);

        UserProfileResponse profile = service.getProfile(2L, null);

        assertEquals(2L, profile.id());
        assertEquals(3.0, profile.averageRating());
        assertNull(profile.myRating());
    }
}
