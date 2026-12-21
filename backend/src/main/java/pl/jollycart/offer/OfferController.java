package pl.jollycart.offer;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import pl.jollycart.admin.PageResponse;
import pl.jollycart.offer.dto.CreateOfferRequest;
import pl.jollycart.offer.dto.OfferResponse;
import pl.jollycart.offer.dto.UpdateOfferRequest;

@RestController
@RequestMapping("/api/offers")
public class OfferController {

    private final OfferService offerService;

    public OfferController(OfferService offerService) {
        this.offerService = offerService;
    }

    @PostMapping
    public ResponseEntity<OfferResponse> createOffer(
            @Valid @RequestBody CreateOfferRequest request,
            Authentication authentication
    ) {
        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(
                        offerService.createOffer(
                                authentication.getName(),
                                request
                        )
                );
    }

    @GetMapping
    public ResponseEntity<PageResponse<OfferResponse>> getOffers(
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String location,
            @RequestParam(required = false) Long categoryId,
            @RequestParam(required = false) OfferType type,
            @RequestParam(required = false) BigDecimal minPrice,
            @RequestParam(required = false) BigDecimal maxPrice,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ResponseEntity.ok(
                offerService.searchOffers(
                        search,
                        location,
                        categoryId,
                        type,
                        minPrice,
                        maxPrice,
                        page,
                        size
                )
        );
    }

    @GetMapping("/me")
    public ResponseEntity<List<OfferResponse>> getMyOffers(
            Authentication authentication
    ) {
        return ResponseEntity.ok(
                offerService.getOffersByUserEmail(
                        authentication.getName()
                )
        );
    }

    @GetMapping("/count")
    public ResponseEntity<Long> getActiveOffersCount() {
    return ResponseEntity.ok(offerService.countActiveOffers());
    }

    @GetMapping("/{id}")
    public ResponseEntity<OfferResponse> getOffer(
            @PathVariable Long id
    ) {
        return ResponseEntity.ok(
                offerService.getOfferById(id)
        );
    }

    @PutMapping("/{id}")
    public ResponseEntity<OfferResponse> updateOffer(
            @PathVariable Long id,
            @Valid @RequestBody UpdateOfferRequest request,
            Authentication authentication
    ) {
        return ResponseEntity.ok(
                offerService.updateOffer(
                        id,
                        authentication.getName(),
                        request
                )
        );
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> deleteOffer(
            @PathVariable Long id,
            Authentication authentication
    ) {
        try {
            offerService.deleteOffer(id, authentication.getName());
        } catch (IllegalArgumentException e) {
            return ResponseEntity
                    .badRequest()
                    .body(Map.of("message", e.getMessage()));
        }

        return ResponseEntity.noContent().build();
    }
}
