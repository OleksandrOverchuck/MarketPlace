package pl.jollycart.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

import pl.jollycart.rating.UserRating;
import pl.jollycart.rating.UserRatingRepository;
import pl.jollycart.user.AccountStatus;
import pl.jollycart.user.AuthProvider;
import pl.jollycart.user.Role;
import pl.jollycart.user.User;

/** Testy warstwy dostępu do danych: prawdziwe repozytoria JPA na bazie H2. */
class RepositoryIntegrationTest extends IntegrationTestSupport {

    @Autowired
    private UserRatingRepository ratingRepository;

    @Test
    void startupSeedsCategoriesAndAdminAccount() {
        assertTrue(categoryRepository.count() > 0);
        assertTrue(userRepository.existsByRole(Role.ADMIN));

        User admin = userRepository.findByEmail("admin@test.local").orElseThrow();
        assertEquals(Role.ADMIN, admin.getRole());
        assertTrue(admin.isPasswordChangeRequired());
    }

    @Test
    void savesAndFindsUserByEmailAndNickname() {
        createUser("jan@example.com", "jan", Role.USER);

        User found = userRepository.findByEmail("jan@example.com").orElseThrow();

        assertEquals("jan", found.getNickname());
        assertEquals(Role.USER, found.getRole());
        assertEquals(AccountStatus.ACTIVE, found.getStatus());
        assertEquals(AuthProvider.LOCAL, found.getAuthProvider());
        assertTrue(userRepository.existsByNickname("jan"));
        assertFalse(userRepository.existsByEmail("nikt@example.com"));
        assertTrue(userRepository.findByNickname("jan").isPresent());
    }

    @Test
    void rejectsDuplicateEmail() {
        createUser("dup@example.com", "dup1", Role.USER);

        assertThrows(DataIntegrityViolationException.class,
                () -> createUser("dup@example.com", "dup2", Role.USER));
    }

    @Test
    void rejectsDuplicateNickname() {
        createUser("a@example.com", "samenick", Role.USER);

        assertThrows(DataIntegrityViolationException.class,
                () -> createUser("b@example.com", "samenick", Role.USER));
    }

    @Test
    void calculatesAverageRatingAndCount() {
        User rated = createUser("rated@example.com", "rated", Role.USER);
        User r1 = createUser("r1@example.com", "rater1", Role.USER);
        User r2 = createUser("r2@example.com", "rater2", Role.USER);

        saveRating(r1, rated, 3);
        saveRating(r2, rated, 5);

        assertEquals(4.0, ratingRepository.findAverageStars(rated.getId()), 0.0001);
        assertEquals(2L, ratingRepository.countByRatedUserId(rated.getId()));
        assertTrue(ratingRepository
                .findByRaterIdAndRatedUserId(r1.getId(), rated.getId()).isPresent());
    }

    @Test
    void averageIsNullWhenUserHasNoRatings() {
        User rated = createUser("norate@example.com", "norate", Role.USER);

        assertEquals(null, ratingRepository.findAverageStars(rated.getId()));
        assertEquals(0L, ratingRepository.countByRatedUserId(rated.getId()));
    }

    @Test
    void rejectsSecondRatingFromSameRater() {
        User rated = createUser("rated2@example.com", "rated2", Role.USER);
        User rater = createUser("rater@example.com", "rater", Role.USER);

        saveRating(rater, rated, 4);

        assertThrows(DataIntegrityViolationException.class,
                () -> saveRating(rater, rated, 2));
    }

    @Test
    void deletesRatingByRaterAndRatedUser() {
        User rated = createUser("rated3@example.com", "rated3", Role.USER);
        User rater = createUser("rater3@example.com", "rater3", Role.USER);
        saveRating(rater, rated, 4);

        ratingRepository.deleteByRaterIdAndRatedUserId(rater.getId(), rated.getId());
        ratingRepository.flush();

        assertEquals(0L, ratingRepository.countByRatedUserId(rated.getId()));
    }

    private void saveRating(User rater, User rated, int stars) {
        UserRating rating = new UserRating();
        rating.setRater(rater);
        rating.setRatedUser(rated);
        rating.setStars(stars);
        ratingRepository.saveAndFlush(rating);
    }
}
