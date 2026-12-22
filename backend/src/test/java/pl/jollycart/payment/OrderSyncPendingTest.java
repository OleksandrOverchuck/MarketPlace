package pl.jollycart.payment;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import com.stripe.Stripe;
import com.stripe.exception.ApiConnectionException;
import com.stripe.model.PaymentIntent;
import com.stripe.model.checkout.Session;
import pl.jollycart.offer.OfferRepository;
import pl.jollycart.user.User;
import pl.jollycart.user.UserRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

class OrderSyncPendingTest {
    private final OrderRepository orders = mock(OrderRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final User buyer = mock(User.class);
    private final PurchaseOrder order = new PurchaseOrder();
    private OrderService service;
    private String previousKey;

    @BeforeEach void setUp() {
        service = new OrderService(orders, mock(OfferRepository.class), users,
                mock(SellerAccountRepository.class), mock(SellerAccountService.class),
                mock(ApplicationEventPublisher.class),
                new PriceCalculator(new BigDecimal("3"), new BigDecimal("2.00"), new BigDecimal("3.3"), BigDecimal.ZERO),
                "http://front", "PLN", 30, 48, 24, 7);
        when(buyer.getId()).thenReturn(1L);
        when(users.findByEmail("b@x.pl")).thenReturn(Optional.of(buyer));
        ReflectionTestUtils.setField(order, "id", 5L);
        previousKey = Stripe.apiKey;
        Stripe.apiKey = "sk_test_unit";
        order.setOfferId(20L);
        order.setOfferTitle("Rower");
        order.setBuyerId(1L);
        order.setSellerId(2L);
        order.setAmount(new BigDecimal("100.00"));
        order.setShippingCost(new BigDecimal("10.00"));
        order.setCurrency("pln");
        order.setStatus(OrderStatus.PENDING_PAYMENT);
        order.setStripeSessionId("cs_1");
        when(orders.findByIdForUpdate(5L)).thenReturn(Optional.of(order));
    }

    @AfterEach void restoreKey() { Stripe.apiKey = previousKey; }

    private void sync() {
        service.syncPending("b@x.pl", 5L);
    }

    private static Session session(String status, String payment) {
        Session session = mock(Session.class);
        when(session.getStatus()).thenReturn(status);
        when(session.getPaymentStatus()).thenReturn(payment);
        when(session.getPaymentIntent()).thenReturn("pi_1");
        return session;
    }

    @Test void marksPaidSessionAsPaid() {
        Session paid = session("complete", "paid");
        PaymentIntent intent = mock(PaymentIntent.class);
        when(intent.getLatestCharge()).thenReturn("ch_1");
        try (MockedStatic<Session> s = mockStatic(Session.class);
             MockedStatic<PaymentIntent> p = mockStatic(PaymentIntent.class)) {
            s.when(() -> Session.retrieve("cs_1")).thenReturn(paid);
            p.when(() -> PaymentIntent.retrieve("pi_1")).thenReturn(intent);
            sync();
        }
        assertEquals(OrderStatus.PAID, order.getStatus());
    }

    @Test void leavesUnpaidSessionPending() {
        Session open = session("open", "unpaid");
        try (MockedStatic<Session> s = mockStatic(Session.class)) {
            s.when(() -> Session.retrieve("cs_1")).thenReturn(open);
            sync();
        }
        assertEquals(OrderStatus.PENDING_PAYMENT, order.getStatus());
    }

    @Test void wrapsStripeFailure() {
        try (MockedStatic<Session> s = mockStatic(Session.class)) {
            s.when(() -> Session.retrieve("cs_1")).thenThrow(new ApiConnectionException("down"));
            assertThrows(PaymentGatewayException.class, this::sync);
        }
    }
}
