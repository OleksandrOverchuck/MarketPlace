package pl.jollycart.payment;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.stripe.exception.StripeException;
import com.stripe.model.Account;
import com.stripe.model.AccountLink;
import com.stripe.model.AccountSession;
import com.stripe.model.LoginLink;
import com.stripe.param.AccountCreateParams;
import com.stripe.param.AccountLinkCreateParams;
import com.stripe.param.AccountSessionCreateParams;

import pl.jollycart.user.User;
import pl.jollycart.user.UserRepository;

@Service
@Transactional
public class SellerAccountService {

    private final SellerAccountRepository sellerAccountRepository;
    private final UserRepository userRepository;
    private final String frontendUrl;
    private final String publishableKey;

    public SellerAccountService(
            SellerAccountRepository sellerAccountRepository,
            UserRepository userRepository,
            @Value("${app.frontend-url}") String frontendUrl,
            @Value("${stripe.publishable-key:}") String publishableKey
    ) {
        this.sellerAccountRepository = sellerAccountRepository;
        this.userRepository = userRepository;
        this.frontendUrl = frontendUrl;
        this.publishableKey = publishableKey;
    }

    // Zwraca adres formularza Stripe, w którym użytkownik poda dane i konto bankowe.
    public String createOnboardingLink(String email) {

        StripeConfig.assertConfigured();

        User user = userRepository.findByEmail(email)
                .orElseThrow(() ->
                        new IllegalArgumentException("Użytkownik nie został znaleziony"));

        try {
            SellerAccount seller = getOrCreateSeller(user);

            String settingsUrl = frontendUrl + "/frontend/pages/settings.html";

            AccountLink link = AccountLink.create(
                    AccountLinkCreateParams.builder()
                            .setAccount(seller.getStripeAccountId())
                            .setType(AccountLinkCreateParams.Type.ACCOUNT_ONBOARDING)
                            .setRefreshUrl(settingsUrl + "?payouts=refresh")
                            .setReturnUrl(settingsUrl + "?payouts=return")
                            .build()
            );

            return link.getUrl();

        } catch (StripeException e) {
            throw new PaymentGatewayException(
                    "Nie udało się połączyć z operatorem płatności: " + e.getMessage(), e);
        }
    }

    // Jedno konto Stripe (Express) na użytkownika - współdzielone przez oba warianty
    // (przekierowanie na Stripe oraz formularz osadzony w aplikacji).
    private SellerAccount getOrCreateSeller(User user) throws StripeException {

        SellerAccount seller = sellerAccountRepository
                .findByUserId(user.getId())
                .orElse(null);

        if (seller != null) {
            return seller;
        }

        Account account = Account.create(
                AccountCreateParams.builder()
                        .setType(AccountCreateParams.Type.EXPRESS)
                        .setCountry("PL")
                        .setEmail(user.getEmail())
                        .setCapabilities(
                                AccountCreateParams.Capabilities.builder()
                                        .setTransfers(
                                                AccountCreateParams.Capabilities.Transfers
                                                        .builder()
                                                        .setRequested(true)
                                                        .build()
                                        )
                                        .build()
                        )
                        .putMetadata("jollycartUserId", String.valueOf(user.getId()))
                        .build()
        );

        return sellerAccountRepository.save(
                new SellerAccount(user.getId(), account.getId())
        );
    }

    // Wariant "w aplikacji": sesja dla komponentów Stripe osadzonych na stronie.
    // mode = "onboarding" (dodanie konta) lub "manage" (zmiana danych / konta bankowego).
    public EmbeddedSessionResponse createEmbeddedSession(String email, String mode) {

        StripeConfig.assertConfigured();

        if (publishableKey == null || publishableKey.isBlank()) {
            throw new PaymentGatewayException(
                    "Brak klucza publicznego Stripe (stripe.publishable-key).");
        }

        User user = userRepository.findByEmail(email)
                .orElseThrow(() ->
                        new IllegalArgumentException("Użytkownik nie został znaleziony"));

        try {
            SellerAccount seller = getOrCreateSeller(user);

            AccountSessionCreateParams.Components.Builder components =
                    AccountSessionCreateParams.Components.builder();

            if ("manage".equals(mode)) {
                components.setAccountManagement(
                        AccountSessionCreateParams.Components.AccountManagement.builder()
                                .setEnabled(true)
                                .setFeatures(
                                        AccountSessionCreateParams.Components.AccountManagement
                                                .Features.builder()
                                                .setExternalAccountCollection(true)
                                                .build())
                                .build());
            } else {
                components.setAccountOnboarding(
                        AccountSessionCreateParams.Components.AccountOnboarding.builder()
                                .setEnabled(true)
                                .build());
            }

            AccountSession session = AccountSession.create(
                    AccountSessionCreateParams.builder()
                            .setAccount(seller.getStripeAccountId())
                            .setComponents(components.build())
                            .build()
            );

            return new EmbeddedSessionResponse(session.getClientSecret(), publishableKey);

        } catch (StripeException e) {
            throw new PaymentGatewayException(
                    "Nie udało się otworzyć formularza konta: " + e.getMessage(), e);
        }
    }

        // Link do panelu Stripe, w którym sprzedawca zmienia konto bankowe do wypłat.
    public String createDashboardLink(String email) {

        StripeConfig.assertConfigured();

        User user = userRepository.findByEmail(email)
                .orElseThrow(() ->
                        new IllegalArgumentException("Użytkownik nie został znaleziony"));

        SellerAccount seller = sellerAccountRepository
                .findByUserId(user.getId())
                .orElseThrow(() ->
                        new IllegalStateException("Najpierw dodaj konto bankowe"));

        try {
            LoginLink link = LoginLink.createOnAccount(
                    seller.getStripeAccountId(),
                    new java.util.HashMap<String, Object>()
            );

            return link.getUrl();

        } catch (StripeException e) {
            throw new PaymentGatewayException(
                    "Nie udało się otworzyć panelu konta: " + e.getMessage(), e);
        }
    }

    @Transactional(readOnly = true)
    public SellerStatusResponse getStatus(String email) {

        User user = userRepository.findByEmail(email)
                .orElseThrow(() ->
                        new IllegalArgumentException("Użytkownik nie został znaleziony"));

        SellerAccount seller = sellerAccountRepository
                .findByUserId(user.getId())
                .orElse(null);

        if (seller == null) {
            return new SellerStatusResponse(false, false, false);
        }

        StripeConfig.assertConfigured();

        try {
            Account account = Account.retrieve(seller.getStripeAccountId());
            return new SellerStatusResponse(
                    true,
                    isTransfersActive(account),
                    Boolean.TRUE.equals(account.getDetailsSubmitted())
            );
        } catch (StripeException e) {
            throw new PaymentGatewayException(
                    "Nie udało się sprawdzić statusu konta wypłat.", e);
        }
    }

    // Czy sprzedawca może dostać wypłatę (użyjemy tego później przy ofertach i kupnie).
    @Transactional(readOnly = true)
    public boolean isPayoutReady(Long userId) {

        SellerAccount seller = sellerAccountRepository
                .findByUserId(userId)
                .orElse(null);

        if (seller == null) {
            return false;
        }

        StripeConfig.assertConfigured();

        try {
            return isTransfersActive(Account.retrieve(seller.getStripeAccountId()));
        } catch (StripeException e) {
            throw new PaymentGatewayException(
                    "Nie udało się sprawdzić konta sprzedawcy.", e);
        }
    }

    private boolean isTransfersActive(Account account) {
        return account.getCapabilities() != null
                && "active".equals(account.getCapabilities().getTransfers());
    }
}