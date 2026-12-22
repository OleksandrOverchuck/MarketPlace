package pl.jollycart.payment;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import com.stripe.Stripe;
import com.stripe.exception.ApiConnectionException;
import com.stripe.model.Account;
import com.stripe.model.AccountLink;
import com.stripe.model.AccountSession;
import com.stripe.model.LoginLink;
import com.stripe.param.AccountCreateParams;
import com.stripe.param.AccountLinkCreateParams;
import com.stripe.param.AccountSessionCreateParams;

import pl.jollycart.user.User;
import pl.jollycart.user.UserRepository;

class SellerAccountServiceTest {
    private static final String EMAIL = "s@example.com";
    private final SellerAccountRepository accounts = mock(SellerAccountRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final User user = mock(User.class);
    private String previousKey;

    @BeforeEach void setUp() {
        previousKey = Stripe.apiKey;
        Stripe.apiKey = "sk_test_unit";
        when(user.getId()).thenReturn(7L);
        when(user.getEmail()).thenReturn(EMAIL);
        when(users.findByEmail(EMAIL)).thenReturn(Optional.of(user));
    }

    @AfterEach void restoreKey() { Stripe.apiKey = previousKey; }

    private SellerAccountService service(String key) {
        return new SellerAccountService(accounts, users, "http://front", key);
    }

    private void existingAccount() {
        SellerAccount seller = mock(SellerAccount.class);
        when(seller.getStripeAccountId()).thenReturn("acct_1");
        when(accounts.findByUserId(7L)).thenReturn(Optional.of(seller));
    }

    private Account account(String transfers, Boolean submitted) {
        Account account = mock(Account.class);
        Account.Capabilities capabilities = mock(Account.Capabilities.class);
        when(capabilities.getTransfers()).thenReturn(transfers);
        when(account.getCapabilities()).thenReturn(capabilities);
        when(account.getDetailsSubmitted()).thenReturn(submitted);
        return account;
    }

    @Test void statusWithoutAccountDoesNotCallStripe() {
        when(accounts.findByUserId(7L)).thenReturn(Optional.empty());
        try (MockedStatic<Account> a = mockStatic(Account.class)) {
            assertEquals(new SellerStatusResponse(false, false, false), service("pk").getStatus(EMAIL));
            assertFalse(service("pk").isPayoutReady(7L));
            a.verifyNoInteractions();
        }
    }

    @Test void reportsActiveAccount() {
        existingAccount();
        Account active = account("active", true);
        try (MockedStatic<Account> a = mockStatic(Account.class)) {
            a.when(() -> Account.retrieve("acct_1")).thenReturn(active);
            assertEquals(new SellerStatusResponse(true, true, true), service("pk").getStatus(EMAIL));
            assertTrue(service("pk").isPayoutReady(7L));
        }
    }

    @Test void pendingTransfersAreNotPayoutReady() {
        existingAccount();
        Account pending = account("pending", false);
        try (MockedStatic<Account> a = mockStatic(Account.class)) {
            a.when(() -> Account.retrieve("acct_1")).thenReturn(pending);
            assertEquals(new SellerStatusResponse(true, false, false), service("pk").getStatus(EMAIL));
            assertFalse(service("pk").isPayoutReady(7L));
        }
    }

    @Test void wrapsStripeFailureWhenCheckingAccount() {
        existingAccount();
        try (MockedStatic<Account> a = mockStatic(Account.class)) {
            a.when(() -> Account.retrieve("acct_1")).thenThrow(new ApiConnectionException("boom"));
            assertThrows(PaymentGatewayException.class, () -> service("pk").getStatus(EMAIL));
            assertThrows(PaymentGatewayException.class, () -> service("pk").isPayoutReady(7L));
        }
    }

    @Test void onboardingReusesExistingAccount() {
        existingAccount();
        AccountLink link = mock(AccountLink.class);
        when(link.getUrl()).thenReturn("https://onboarding");
        try (MockedStatic<Account> a = mockStatic(Account.class);
             MockedStatic<AccountLink> l = mockStatic(AccountLink.class)) {
            l.when(() -> AccountLink.create(any(AccountLinkCreateParams.class))).thenReturn(link);
            assertEquals("https://onboarding", service("pk").createOnboardingLink(EMAIL));
            a.verifyNoInteractions();
        }
    }

    @Test void createsEmbeddedSessionInBothModes() {
        existingAccount();
        AccountSession session = mock(AccountSession.class);
        when(session.getClientSecret()).thenReturn("secret");
        try (MockedStatic<AccountSession> s = mockStatic(AccountSession.class)) {
            s.when(() -> AccountSession.create(any(AccountSessionCreateParams.class))).thenReturn(session);
            EmbeddedSessionResponse expected = new EmbeddedSessionResponse("secret", "pk");
            assertEquals(expected, service("pk").createEmbeddedSession(EMAIL, "manage"));
            assertEquals(expected, service("pk").createEmbeddedSession(EMAIL, "onboarding"));
        }
    }

    @Test void embeddedSessionRequiresPublishableKey() {
        assertThrows(PaymentGatewayException.class, () -> service(" ").createEmbeddedSession(EMAIL, "manage"));
        verifyNoInteractions(accounts);
    }

    @Test void returnsDashboardLink() {
        existingAccount();
        LoginLink link = mock(LoginLink.class);
        when(link.getUrl()).thenReturn("https://dashboard");
        try (MockedStatic<LoginLink> l = mockStatic(LoginLink.class)) {
            l.when(() -> LoginLink.createOnAccount(eq("acct_1"), org.mockito.ArgumentMatchers.<Map<String, Object>>any()))
                    .thenReturn(link);
            assertEquals("https://dashboard", service("pk").createDashboardLink(EMAIL));
        }
    }

    @Test void refusesWhenStripeIsNotConfigured() {
        Stripe.apiKey = "";
        assertThrows(PaymentGatewayException.class, () -> service("pk").createOnboardingLink(EMAIL));
        verifyNoInteractions(accounts);
    }

    @Test void savesNewStripeAccountForSeller() {
        when(accounts.findByUserId(7L)).thenReturn(Optional.empty());
        Account created = mock(Account.class);
        when(created.getId()).thenReturn("acct_new");
        AccountLink link = mock(AccountLink.class);
        when(link.getUrl()).thenReturn("https://onboarding");
        when(accounts.save(any(SellerAccount.class))).thenAnswer(i -> i.getArgument(0));
        try (MockedStatic<Account> a = mockStatic(Account.class);
             MockedStatic<AccountLink> l = mockStatic(AccountLink.class)) {
            a.when(() -> Account.create(any(AccountCreateParams.class))).thenReturn(created);
            l.when(() -> AccountLink.create(any(AccountLinkCreateParams.class))).thenReturn(link);
            assertEquals("https://onboarding", service("pk").createOnboardingLink(EMAIL));
        }
        ArgumentCaptor<SellerAccount> saved = ArgumentCaptor.forClass(SellerAccount.class);
        verify(accounts).save(saved.capture());
        assertEquals("acct_new", saved.getValue().getStripeAccountId());
        assertEquals(7L, saved.getValue().getUserId());
    }

    @Test void dashboardRequiresAccount() {
        when(accounts.findByUserId(7L)).thenReturn(Optional.empty());
        assertThrows(IllegalStateException.class, () -> service("pk").createDashboardLink(EMAIL));
    }
}
