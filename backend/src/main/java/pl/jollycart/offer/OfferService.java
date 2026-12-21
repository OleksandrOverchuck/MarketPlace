package pl.jollycart.offer;

import org.springframework.data.domain.PageRequest;
import pl.jollycart.admin.PageResponse;

import java.math.BigDecimal;
import java.util.List;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Fetch;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Root;
import pl.jollycart.admin.ContentCleanupService;
import pl.jollycart.category.Category;
import pl.jollycart.category.CategoryRepository;
import pl.jollycart.offer.dto.CreateOfferRequest;
import pl.jollycart.offer.dto.OfferResponse;
import pl.jollycart.offer.dto.UpdateOfferRequest;
import pl.jollycart.payment.SellerAccountService;
import pl.jollycart.user.AccountStatus;
import pl.jollycart.user.User;
import pl.jollycart.user.UserRepository;

@Service
@Transactional
public class OfferService {

    private final OfferRepository offerRepository;
    private final UserRepository userRepository;
    private final CategoryRepository categoryRepository;
    private final SellerAccountService sellerAccountService;
    private final ContentCleanupService contentCleanupService;

    @Autowired
    public OfferService(
            OfferRepository offerRepository,
            UserRepository userRepository,
            CategoryRepository categoryRepository,
            SellerAccountService sellerAccountService,
            ContentCleanupService contentCleanupService
    ) {
        this.offerRepository = offerRepository;
        this.userRepository = userRepository;
        this.categoryRepository = categoryRepository;
        this.sellerAccountService = sellerAccountService;
        this.contentCleanupService = contentCleanupService;
    }

    // Konstruktor bez płatności (używany m.in. w testach jednostkowych).
    public OfferService(
            OfferRepository offerRepository,
            UserRepository userRepository,
            CategoryRepository categoryRepository
    ) {
        this(offerRepository, userRepository, categoryRepository, null, null);
    }

    /*
     * Płatność przez JollyCart: tylko oferty SALE z ceną, a sprzedawca
     * musi mieć aktywne konto wypłat (dodane w ustawieniach profilu).
     */
    private boolean resolveOnlinePayment(
            Boolean requested,
            OfferType type,
            BigDecimal price,
            User seller
    ) {
        if (!Boolean.TRUE.equals(requested)) {
            return false;
        }

        if (type != OfferType.SALE) {
            throw new IllegalArgumentException(
                    "Płatność przez JollyCart jest dostępna tylko dla ofert sprzedaży"
            );
        }

        if (price == null || price.compareTo(new BigDecimal("2.00")) < 0) {
            throw new IllegalArgumentException(
                    "Płatność przez JollyCart wymaga ceny co najmniej 2,00 zł"
            );
        }

        if (sellerAccountService == null
                || !sellerAccountService.isPayoutReady(seller.getId())) {
            throw new IllegalArgumentException(
                    "Aby włączyć płatność przez JollyCart, dodaj konto bankowe w ustawieniach profilu"
            );
        }

        return true;
    }

    /*
     * Orientacyjny obszar lokalizacji (do mapy na stronie ogłoszenia).
     * Zapisujemy go tylko wtedy, gdy podano tekst lokalizacji oraz komplet
     * współrzędnych. W przeciwnym razie czyścimy go, żeby nie zostały
     * współrzędne po zmianie lub usunięciu lokalizacji.
     */
    private void applyLocationArea(
            Offer offer,
            Double latitude,
            Double longitude,
            Integer radiusMeters
    ) {
        boolean hasLocationText = offer.getLocation() != null
                && !offer.getLocation().isBlank();

        boolean valid = hasLocationText
                && latitude != null
                && longitude != null
                && Double.isFinite(latitude)
                && Double.isFinite(longitude)
                && latitude >= -90 && latitude <= 90
                && longitude >= -180 && longitude <= 180;

        if (!valid) {
            offer.setLocationLatitude(null);
            offer.setLocationLongitude(null);
            offer.setLocationRadiusMeters(null);

            return;
        }

        offer.setLocationLatitude(latitude);
        offer.setLocationLongitude(longitude);
        offer.setLocationRadiusMeters(radiusMeters);
    }

    public OfferResponse createOffer(
            String currentEmail,
            CreateOfferRequest request
    ) {

        User user = userRepository.findByEmail(currentEmail)
                .orElseThrow(() ->
                        new IllegalArgumentException(
                                "Użytkownik nie został znaleziony"
                        )
                );

        Category category = categoryRepository.findById(
                        request.categoryId()
                )
                .orElseThrow(() ->
                        new IllegalArgumentException(
                                "Kategoria nie została znaleziona"
                        )
                );

        Offer offer = new Offer();

        offer.setTitle(request.title());
        offer.setDescription(request.description());
        offer.setPrice(request.price());
        offer.setLocation(request.location());
        applyLocationArea(
                offer,
                request.latitude(),
                request.longitude(),
                request.locationRadiusMeters()
        );
        offer.setType(request.type());
        offer.setStatus(OfferStatus.ACTIVE);
        offer.setUser(user);
        offer.setCategory(category);
        offer.setOnlinePaymentEnabled(
                resolveOnlinePayment(
                        request.onlinePaymentEnabled(),
                        request.type(),
                        request.price(),
                        user
                )
        );

        // Dostawa ma sens tylko przy płatności przez JollyCart
        offer.setShippingCost(
                offer.isOnlinePaymentEnabled()
                        ? request.shippingCost()
                        : null
        );

        Offer savedOffer = offerRepository.save(offer);

        return OfferResponse.from(savedOffer);
    }

    @Transactional(readOnly = true)
    public OfferResponse getOfferById(Long id) {

        Offer offer = offerRepository.findById(id)
                .orElseThrow(() ->
                        new IllegalArgumentException(
                                "Oferta nie została znaleziona"
                        )
                );

        return OfferResponse.from(offer);
    }

    @Transactional(readOnly = true)
    public List<OfferResponse> getAllActiveOffers() {

        return offerRepository
                .findByStatusOrderByCreatedAtDesc(
                        OfferStatus.ACTIVE
                )
                .stream()
                .map(OfferResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<OfferResponse> getOffersByUserEmail(
            String email
    ) {
        User user = userRepository.findByEmail(email)
                .orElseThrow(() ->
                        new IllegalArgumentException(
                                "Użytkownik nie został znaleziony"
                        )
                );

        return offerRepository
                .findByUserIdOrderByCreatedAtDesc(user.getId())
                .stream()
                .map(OfferResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<OfferResponse> getOffersByUser(
            Long userId
    ) {

        return offerRepository
                .findByUserIdOrderByCreatedAtDesc(userId)
                .stream()
                .map(OfferResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public PageResponse<OfferResponse> searchOffers(
        String search,
        String location,
        Long categoryId,
        OfferType type,
        BigDecimal minPrice,
        BigDecimal maxPrice,
        int page,
        int size
    ) {

    // Tylko aktywne ogłoszenia użytkowników, którzy nie są zbanowani.
    // Autor i kategoria są pobierane tym samym zapytaniem (JOIN FETCH),
    // żeby mapowanie na OfferResponse nie doczytywało ich osobnymi zapytaniami.
    Specification<Offer> specification =
            (root, query, criteriaBuilder) -> {
                Join<Offer, User> author =
                        fetchAuthorAndCategory(root, query);

                return criteriaBuilder.and(
                        criteriaBuilder.equal(
                                root.get("status"),
                                OfferStatus.ACTIVE
                        ),
                        criteriaBuilder.equal(
                                author.get("status"),
                                AccountStatus.ACTIVE
                        )
                );
            };

    /*
     * WYSZUKIWANIE TEKSTOWE
     *
     * Szukamy w:
     * - tytule
     * - opisie
     *
     * Tytuł LUB opis.
     */
    if (search != null && !search.isBlank()) {

        String searchPattern =
                "%" + search.trim().toLowerCase() + "%";

        specification = specification.and(
                (root, query, criteriaBuilder) ->
                        criteriaBuilder.or(
                                criteriaBuilder.like(
                                        criteriaBuilder.lower(
                                                root.get("title")
                                        ),
                                        searchPattern
                                ),
                                criteriaBuilder.like(
                                        criteriaBuilder.lower(
                                                root.get("description")
                                        ),
                                        searchPattern
                                )
                        )
        );
    }

    /*
     * LOKALIZACJA
     *
     * Np.:
     * Opole
     * opole
     * Opol
     *
     * Wszystko będzie działało bez rozróżniania wielkości liter.
     */
    if (location != null && !location.isBlank()) {

        String locationPattern =
                "%" + location.trim().toLowerCase() + "%";

        specification = specification.and(
                (root, query, criteriaBuilder) ->
                        criteriaBuilder.like(
                                criteriaBuilder.lower(
                                        root.get("location")
                                ),
                                locationPattern
                        )
        );
    }

    /*
     * KATEGORIA
     */
    if (categoryId != null) {

        specification = specification.and(
                (root, query, criteriaBuilder) ->
                        criteriaBuilder.equal(
                                root.get("category").get("id"),
                                categoryId
                        )
        );
    }

    /*
     * TYP OGŁOSZENIA
     */
    if (type != null) {

        specification = specification.and(
                (root, query, criteriaBuilder) ->
                        criteriaBuilder.equal(
                                root.get("type"),
                                type
                        )
        );
    }

    /*
     * CENA MINIMALNA
     */
    if (minPrice != null) {

        specification = specification.and(
                (root, query, criteriaBuilder) ->
                        criteriaBuilder.greaterThanOrEqualTo(
                                root.get("price"),
                                minPrice
                        )
        );
    }

    /*
     * CENA MAKSYMALNA
     */
    if (maxPrice != null) {

        specification = specification.and(
                (root, query, criteriaBuilder) ->
                        criteriaBuilder.lessThanOrEqualTo(
                                root.get("price"),
                                maxPrice
                        )
        );
    }

    /*
     * POBIERAMY TYLKO JEDNĄ STRONĘ AKTYWNYCH OGŁOSZEŃ (LIMIT/OFFSET w bazie),
     * OD NAJNOWSZYCH. Drugie kryterium (id) daje stałą kolejność przy
     * identycznej dacie, więc rekordy nie przeskakują między stronami.
     */
    int pageSize = OfferPaging.size(size);

    return PageResponse.of(
            offerRepository.findAll(
                    specification,
                    PageRequest.of(
                            OfferPaging.page(page, pageSize),
                            pageSize,
                            Sort.by(Sort.Direction.DESC, "createdAt", "id")
                    )
            ),
            OfferResponse::from
    );
}

    /*
     * JOIN FETCH relacji user i category. Zwrócony join autora jest
     * używany także w warunku na status autora, dzięki czemu tabela users
     * jest łączona jeden raz. Dla zapytań zliczających (count) fetch join
     * jest niedozwolony (to samo, gdy query jest null), więc stosowany jest
     * zwykły join.
     */
    @SuppressWarnings("unchecked")
    private static Join<Offer, User> fetchAuthorAndCategory(
            Root<Offer> root,
            CriteriaQuery<?> query
    ) {
        if (query == null
                || Long.class.equals(query.getResultType())
                || long.class.equals(query.getResultType())) {
            return root.join("user", JoinType.INNER);
        }

        Fetch<Offer, User> fetchedAuthor =
                root.fetch("user", JoinType.INNER);
        Join<Offer, User> author = (Join<Offer, User>) fetchedAuthor;
        root.fetch("category", JoinType.INNER);

        return author;
    }

    private String normalizeSearch(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }

        return value.trim();
    }

    public OfferResponse updateOffer(
            Long offerId,
            String currentEmail,
            UpdateOfferRequest request
    ) {

        Offer offer = offerRepository.findById(offerId)
                .orElseThrow(() ->
                        new IllegalArgumentException(
                                "Oferta nie została znaleziona"
                        )
                );

        if (!offer.getUser().getEmail().equals(currentEmail)) {
            throw new IllegalArgumentException(
                    "Nie możesz edytować cudzej oferty"
            );
        }

        Category category = categoryRepository.findById(
                        request.categoryId()
                )
                .orElseThrow(() ->
                        new IllegalArgumentException(
                                "Kategoria nie została znaleziona"
                        )
                );

        // Gdy trwa transakcja (RESERVED), oferta jest zamrożona -
        // inaczej sprzedawca mógłby ją zmienić po tym, jak ktoś zapłacił.
        if (offer.getStatus() == OfferStatus.RESERVED) {
            throw new IllegalArgumentException(
                    "Oferta jest w trakcie transakcji - nie można jej teraz edytować"
            );
        }

        if (request.status() == OfferStatus.RESERVED) {
            throw new IllegalArgumentException(
                    "Status \"zarezerwowane\" ustawia system podczas płatności"
            );
        }

        // Brak pola w żądaniu = bez zmiany (ale tylko dla ofert SALE).
        boolean onlinePayment = request.onlinePaymentEnabled() == null
                ? offer.isOnlinePaymentEnabled() && request.type() == OfferType.SALE
                : resolveOnlinePayment(
                        request.onlinePaymentEnabled(),
                        request.type(),
                        request.price(),
                        offer.getUser()
                );

        offer.setTitle(request.title());
        offer.setDescription(request.description());
        offer.setPrice(request.price());
        offer.setLocation(request.location());
        applyLocationArea(
                offer,
                request.latitude(),
                request.longitude(),
                request.locationRadiusMeters()
        );
        offer.setType(request.type());
        offer.setStatus(request.status());
        offer.setCategory(category);
        offer.setOnlinePaymentEnabled(onlinePayment);

        // Brak pola w żądaniu = bez zmiany; bez płatności online dostawa = 0
        if (!onlinePayment) {
            offer.setShippingCost(null);
        } else if (request.shippingCost() != null) {
            offer.setShippingCost(request.shippingCost());
        }

        Offer savedOffer = offerRepository.save(offer);

        return OfferResponse.from(savedOffer);
    }

    @Transactional(readOnly = true)
    public long countActiveOffers() {
        return offerRepository.countByStatusAndUserStatus(
                OfferStatus.ACTIVE,
                AccountStatus.ACTIVE
        );
    }

    public void deleteOffer(
            Long offerId,
            String currentEmail
    ) {

        // Blokada wiersza: kupujący nie zarezerwuje oferty w trakcie usuwania.
        Offer offer = offerRepository.findByIdForUpdate(offerId)
                .orElseThrow(() ->
                        new IllegalArgumentException(
                                "Oferta nie została znaleziona"
                        )
                );

        if (!offer.getUser().getEmail().equals(currentEmail)) {
            throw new IllegalArgumentException(
                    "Nie możesz usunąć cudzej oferty"
            );
        }

        if (offer.getStatus() == OfferStatus.RESERVED) {
            throw new IllegalArgumentException(
                    "Oferta jest w trakcie transakcji - nie można jej teraz usunąć"
            );
        }

        // Usuwa też zdjęcia, aplikacje o pracę i CV (klucze obce).
        contentCleanupService.deleteOffer(offerId);
    }
}