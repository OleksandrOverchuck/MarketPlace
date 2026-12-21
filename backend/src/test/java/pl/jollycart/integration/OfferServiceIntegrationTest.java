package pl.jollycart.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import jakarta.persistence.EntityManager;

import pl.jollycart.offer.OfferService;
import pl.jollycart.offer.OfferStatus;
import pl.jollycart.offer.OfferType;
import pl.jollycart.offer.dto.CreateOfferRequest;
import pl.jollycart.offer.dto.OfferResponse;
import pl.jollycart.offer.dto.UpdateOfferRequest;
import pl.jollycart.user.AccountStatus;
import pl.jollycart.user.Role;
import pl.jollycart.user.User;

/** Serwis ofert razem z prawdziwymi repozytoriami i bazą H2 (bez mocków). */
class OfferServiceIntegrationTest extends IntegrationTestSupport {

    @Autowired
    private OfferService offerService;

    @Autowired
    private EntityManager entityManager;

    private User owner;
    private User other;
    private Long categoryId;

    @BeforeEach
    void setUp() {
        owner = createUser("owner@example.com", "owner", Role.USER);
        other = createUser("other@example.com", "other", Role.USER);
        categoryId = anyCategoryId();
    }

    private OfferResponse create(String email, String title, String price, OfferType type) {
        return offerService.createOffer(email, new CreateOfferRequest(
                title, "Opis " + title, new BigDecimal(price), "Kraków", type, categoryId));
    }

    // Pierwsza strona wyników (do 100 ofert) - wystarcza dla danych z tych testów.
    private List<OfferResponse> search(String text, String location, Long category,
            OfferType type, BigDecimal minPrice, BigDecimal maxPrice) {
        return offerService.searchOffers(
                text, location, category, type, minPrice, maxPrice, 0, 100).items();
    }

    @Test
    void createsOfferAndReadsItBack() {
        OfferResponse created = create("owner@example.com", "Rower górski", "500.00", OfferType.SALE);

        OfferResponse read = offerService.getOfferById(created.id());

        assertEquals("Rower górski", read.title());
        assertEquals(OfferStatus.ACTIVE, read.status());
        assertEquals(owner.getId(), read.userId());
        assertEquals(0, new BigDecimal("500.00").compareTo(read.price()));
    }

    @Test
    void rejectsOfferWithUnknownCategory() {
        assertThrows(IllegalArgumentException.class,
                () -> offerService.createOffer("owner@example.com", new CreateOfferRequest(
                        "T", "D", BigDecimal.TEN, "L", OfferType.SALE, 999_999L)));
    }

    @Test
    void searchFiltersByTextTypeAndPrice() {
        create("owner@example.com", "Rower górski", "500.00", OfferType.SALE);
        create("owner@example.com", "Naprawa roweru", "80.00", OfferType.SERVICE);
        create("owner@example.com", "Laptop", "3000.00", OfferType.SALE);

        List<OfferResponse> byText = search("ROWER", null, null, null, null, null);
        assertTrue(byText.stream().anyMatch(o -> o.title().equals("Rower górski")));
        assertTrue(byText.stream().noneMatch(o -> o.title().equals("Laptop")));

        List<OfferResponse> services = search(null, null, null, OfferType.SERVICE, null, null);
        assertTrue(services.stream().allMatch(o -> o.type() == OfferType.SERVICE));
        assertTrue(services.stream().anyMatch(o -> o.title().equals("Naprawa roweru")));

        List<OfferResponse> cheap = search(
                null, null, null, null, new BigDecimal("100"), new BigDecimal("1000"));
        assertTrue(cheap.stream().anyMatch(o -> o.title().equals("Rower górski")));
        assertTrue(cheap.stream().noneMatch(o -> o.title().equals("Laptop")));
        assertTrue(cheap.stream().noneMatch(o -> o.title().equals("Naprawa roweru")));
    }

    @Test
    void searchHidesOffersOfBannedUsers() {
        create("other@example.com", "Oferta zbanowanego", "10.00", OfferType.SALE);

        other.setStatus(AccountStatus.BANNED);
        userRepository.saveAndFlush(other);

        List<OfferResponse> result = search(
                "zbanowanego", null, null, null, null, null);

        assertTrue(result.isEmpty());
    }

    @Test
    void ownerCanUpdateOffer() {
        OfferResponse created = create("owner@example.com", "Stary tytuł", "10.00", OfferType.SALE);

        OfferResponse updated = offerService.updateOffer(created.id(), "owner@example.com",
                updateRequest("Nowy tytuł", OfferStatus.INACTIVE));

        assertEquals("Nowy tytuł", updated.title());
        assertEquals(OfferStatus.INACTIVE, updated.status());
    }

    @Test
    void otherUserCannotUpdateOrDeleteOffer() {
        OfferResponse created = create("owner@example.com", "Cudza oferta", "10.00", OfferType.SALE);

        IllegalArgumentException updateEx = assertThrows(IllegalArgumentException.class,
                () -> offerService.updateOffer(created.id(), "other@example.com",
                        updateRequest("Hack", OfferStatus.ACTIVE)));
        assertEquals("Nie możesz edytować cudzej oferty", updateEx.getMessage());

        IllegalArgumentException deleteEx = assertThrows(IllegalArgumentException.class,
                () -> offerService.deleteOffer(created.id(), "other@example.com"));
        assertEquals("Nie możesz usunąć cudzej oferty", deleteEx.getMessage());
    }

    @Test
    void ownerCanDeleteOffer() {
        OfferResponse created = create("owner@example.com", "Do usunięcia", "10.00", OfferType.SALE);

        offerService.deleteOffer(created.id(), "owner@example.com");

        // Serwis usuwa zapytaniem masowym, więc czyścimy cache sesji JPA przed odczytem
        entityManager.flush();
        entityManager.clear();

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> offerService.getOfferById(created.id()));
        assertEquals("Oferta nie została znaleziona", ex.getMessage());
    }

    private UpdateOfferRequest updateRequest(String title, OfferStatus status) {
        return new UpdateOfferRequest(title, "Nowy opis", new BigDecimal("20.00"), "Gdańsk",
                OfferType.SALE, status, categoryId, null, null, null, null, null);
    }
}
