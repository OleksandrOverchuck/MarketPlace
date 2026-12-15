package pl.jollycart.payment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

import com.stripe.Stripe;
import com.stripe.exception.ApiConnectionException;
import com.stripe.model.PaymentIntent;
import com.stripe.model.checkout.Session;
import com.stripe.net.RequestOptions;
import com.stripe.param.checkout.SessionCreateParams;

import pl.jollycart.offer.Offer;
import pl.jollycart.offer.OfferRepository;
import pl.jollycart.offer.OfferStatus;
import pl.jollycart.offer.OfferType;
import pl.jollycart.payment.OrderService.QuoteResponse;
import pl.jollycart.payment.OrderService.UnreadOrders;
import pl.jollycart.user.AccountStatus;
import pl.jollycart.user.User;
import pl.jollycart.user.UserRepository;

@ExtendWith(MockitoExtension.class)
class OrderServiceTest {

    private static final String BUYER_EMAIL = "buyer@example.com";
    private static final String SELLER_EMAIL = "seller@example.com";

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private OfferRepository offerRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private SellerAccountRepository sellerAccountRepository;

    @Mock
    private SellerAccountService sellerAccountService;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    private final PriceCalculator calculator = new PriceCalculator(
            new BigDecimal("3"),
            new BigDecimal("2.00"),
            new BigDecimal("3.3"),
            new BigDecimal("0.00"));

    private OrderService service;

    private User buyer;
    private User seller;
    private String previousStripeKey;

    @BeforeEach
    void setUp() {
        service = new OrderService(
                orderRepository, offerRepository, userRepository,
                sellerAccountRepository, sellerAccountService, eventPublisher,
                calculator, "http://localhost:5500", "PLN", 30, 48, 24, 7);

        buyer = user(1L, BUYER_EMAIL, "kupujacy");
        seller = user(2L, SELLER_EMAIL, "sprzedawca");

        previousStripeKey = Stripe.apiKey;
        Stripe.apiKey = "sk_test_dummy";
    }

    @AfterEach
    void tearDown() {
        Stripe.apiKey = previousStripeKey;
    }

    // ---------------- pomocnicze ----------------

    private static User user(Long id, String email, String nickname) {
        User u = new User();
        u.setId(id);
        u.setEmail(email);
        u.setNickname(nickname);
        u.setStatus(AccountStatus.ACTIVE);
        return u;
    }

    private Offer offer(OfferStatus status) {
        Offer o = new Offer();
        o.setId(20L);
        o.setTitle("Rower");
        o.setType(OfferType.SALE);
        o.setOnlinePaymentEnabled(true);
        o.setPrice(new BigDecimal("100.00"));
        o.setShippingCost(new BigDecimal("10.00"));
        o.setStatus(status);
        o.setUser(seller);
        return o;
    }

    private PurchaseOrder order(OrderStatus status) {
        PurchaseOrder o = new PurchaseOrder();
        ReflectionTestUtils.setField(o, "id", 5L);
        o.setOfferId(20L);
        o.setOfferTitle("Rower");
        o.setBuyerId(1L);
        o.setSellerId(2L);
        o.setAmount(new BigDecimal("100.00"));
        o.setShippingCost(new BigDecimal("10.00"));
        o.setCurrency("pln");
        o.setStatus(status);
        o.setShippingCity("Warszawa");
        o.setShippingStreet("Prosta 1");
        o.setShippingPostalCode("00-001");
        o.setShippingPhone("600123456");
        return o;
    }

    private void givenBuyer() {
        when(userRepository.findByEmail(BUYER_EMAIL)).thenReturn(Optional.of(buyer));
    }

    private void givenSeller() {
        when(userRepository.findByEmail(SELLER_EMAIL)).thenReturn(Optional.of(seller));
    }

    private void givenLockedOrder(PurchaseOrder order) {
        when(orderRepository.findByIdForUpdate(5L)).thenReturn(Optional.of(order));
    }

    private OrderResponse checkout(String city, String street, String postal, String phone) {
        return service.startCheckout(BUYER_EMAIL, 20L, city, street, postal, phone);
    }

    private String illegalArgument(Runnable action) {
        return assertThrows(IllegalArgumentException.class, action::run).getMessage();
    }

    private String illegalState(Runnable action) {
        return assertThrows(IllegalStateException.class, action::run).getMessage();
    }

    // ---------------- wycena ----------------

    @Test
    void quoteShouldReturnBreakdownFromCalculator() {
        Offer offer = offer(OfferStatus.ACTIVE);
        when(offerRepository.findById(20L)).thenReturn(Optional.of(offer));

        QuoteResponse quote = service.quote(20L);

        var expected = calculator.calculate(new BigDecimal("100.00"), new BigDecimal("10.00"));
        assertEquals(20L, quote.offerId());
        assertEquals("pln", quote.currency());
        assertEquals(expected.total(), quote.total());
        assertEquals(expected.serviceFee(), quote.serviceFee());
        assertEquals(expected.paymentFee(), quote.paymentFee());
    }

    @Test
    void quoteShouldRejectMissingOffer() {
        when(offerRepository.findById(20L)).thenReturn(Optional.empty());

        assertEquals("Oferta nie została znaleziona", illegalArgument(() -> service.quote(20L)));
    }

    @Test
    void quoteShouldRejectOfferWithoutOnlinePayment() {
        Offer offer = offer(OfferStatus.ACTIVE);
        offer.setOnlinePaymentEnabled(false);
        when(offerRepository.findById(20L)).thenReturn(Optional.of(offer));

        assertEquals("Ta oferta nie obsługuje płatności przez JollyCart",
                illegalArgument(() -> service.quote(20L)));
    }

    @Test
    void quoteShouldRejectNonSaleOffer() {
        Offer offer = offer(OfferStatus.ACTIVE);
        offer.setType(OfferType.SERVICE);
        when(offerRepository.findById(20L)).thenReturn(Optional.of(offer));

        assertEquals("Ta oferta nie obsługuje płatności przez JollyCart",
                illegalArgument(() -> service.quote(20L)));
    }

    @Test
    void quoteShouldRejectPriceBelowMinimum() {
        Offer offer = offer(OfferStatus.ACTIVE);
        offer.setPrice(new BigDecimal("1.99"));
        when(offerRepository.findById(20L)).thenReturn(Optional.of(offer));

        assertEquals("Minimalna kwota płatności to 2,00 zł",
                illegalArgument(() -> service.quote(20L)));
    }

    // ---------------- startCheckout: walidacje ----------------

    @Test
    void checkoutShouldFailWhenStripeIsNotConfigured() {
        Stripe.apiKey = "";

        PaymentGatewayException ex = assertThrows(PaymentGatewayException.class,
                () -> checkout("Warszawa", "Prosta 1", "00-001", "600123456"));

        assertEquals("Płatności nie są skonfigurowane (brak STRIPE_SECRET_KEY).", ex.getMessage());
    }

    @Test
    void checkoutShouldRequireCity() {
        assertEquals("Podaj miasto",
                illegalArgument(() -> checkout("  ", "Prosta 1", "00-001", "600123456")));
    }

    @Test
    void checkoutShouldRejectTooLongCity() {
        assertEquals("Nazwa miasta jest za długa",
                illegalArgument(() -> checkout("a".repeat(101), "Prosta 1", "00-001", "600123456")));
    }

    @Test
    void checkoutShouldRequireStreet() {
        assertEquals("Podaj ulicę i numer domu",
                illegalArgument(() -> checkout("Warszawa", null, "00-001", "600123456")));
    }

    @Test
    void checkoutShouldRejectTooLongStreet() {
        assertEquals("Nazwa ulicy jest za długa",
                illegalArgument(() -> checkout("Warszawa", "a".repeat(151), "00-001", "600123456")));
    }

    @Test
    void checkoutShouldRejectInvalidPostalCode() {
        assertEquals("Podaj kod pocztowy w formacie 00-000",
                illegalArgument(() -> checkout("Warszawa", "Prosta 1", "0001", "600123456")));
    }

    @Test
    void checkoutShouldRejectInvalidPhone() {
        assertEquals("Podaj poprawny numer telefonu (np. 600 123 456)",
                illegalArgument(() -> checkout("Warszawa", "Prosta 1", "00-001", "12345")));
    }

    // ---------------- startCheckout: reguły biznesowe ----------------

    @Test
    void checkoutShouldRejectUnknownBuyer() {
        when(userRepository.findByEmail(BUYER_EMAIL)).thenReturn(Optional.empty());

        assertEquals("Użytkownik nie został znaleziony",
                illegalArgument(() -> checkout("Warszawa", "Prosta 1", "00-001", "600123456")));
    }

    @Test
    void checkoutShouldRejectMissingOffer() {
        givenBuyer();
        when(offerRepository.findByIdForUpdate(20L)).thenReturn(Optional.empty());

        assertEquals("Oferta nie została znaleziona",
                illegalArgument(() -> checkout("Warszawa", "Prosta 1", "00-001", "600123456")));
    }

    @Test
    void checkoutShouldRejectOfferWithoutOnlinePayment() {
        givenBuyer();
        Offer offer = offer(OfferStatus.ACTIVE);
        offer.setOnlinePaymentEnabled(false);
        when(offerRepository.findByIdForUpdate(20L)).thenReturn(Optional.of(offer));

        assertEquals("Ta oferta nie obsługuje płatności przez JollyCart",
                illegalArgument(() -> checkout("Warszawa", "Prosta 1", "00-001", "600123456")));
    }

    @Test
    void checkoutShouldRejectBuyingOwnOffer() {
        givenBuyer();
        Offer offer = offer(OfferStatus.ACTIVE);
        offer.setUser(buyer);
        when(offerRepository.findByIdForUpdate(20L)).thenReturn(Optional.of(offer));

        assertEquals("Nie możesz kupić własnej oferty",
                illegalArgument(() -> checkout("Warszawa", "Prosta 1", "00-001", "600123456")));
    }

    @Test
    void checkoutShouldRejectAlreadyReservedOffer() {
        givenBuyer();
        when(offerRepository.findByIdForUpdate(20L))
                .thenReturn(Optional.of(offer(OfferStatus.RESERVED)));

        assertEquals("Ktoś właśnie płaci za tę ofertę. Spróbuj ponownie za kilka minut.",
                illegalState(() -> checkout("Warszawa", "Prosta 1", "00-001", "600123456")));
    }

    @Test
    void checkoutShouldRejectSoldOffer() {
        givenBuyer();
        when(offerRepository.findByIdForUpdate(20L))
                .thenReturn(Optional.of(offer(OfferStatus.SOLD)));

        assertEquals("Ta oferta jest już niedostępna",
                illegalState(() -> checkout("Warszawa", "Prosta 1", "00-001", "600123456")));
    }

    @Test
    void checkoutShouldRejectOfferOfBannedSeller() {
        givenBuyer();
        seller.setStatus(AccountStatus.BANNED);
        when(offerRepository.findByIdForUpdate(20L))
                .thenReturn(Optional.of(offer(OfferStatus.ACTIVE)));

        assertEquals("Ta oferta jest już niedostępna",
                illegalState(() -> checkout("Warszawa", "Prosta 1", "00-001", "600123456")));
    }

    @Test
    void checkoutShouldRejectPriceBelowMinimum() {
        givenBuyer();
        Offer offer = offer(OfferStatus.ACTIVE);
        offer.setPrice(new BigDecimal("1.00"));
        when(offerRepository.findByIdForUpdate(20L)).thenReturn(Optional.of(offer));

        assertEquals("Minimalna kwota płatności to 2,00 zł",
                illegalArgument(() -> checkout("Warszawa", "Prosta 1", "00-001", "600123456")));
    }

    @Test
    void checkoutShouldRejectSellerWithoutPayoutAccount() {
        givenBuyer();
        when(offerRepository.findByIdForUpdate(20L))
                .thenReturn(Optional.of(offer(OfferStatus.ACTIVE)));
        when(sellerAccountService.isPayoutReady(2L)).thenReturn(false);

        assertEquals("Sprzedawca nie ma aktywnego konta do wypłat",
                illegalState(() -> checkout("Warszawa", "Prosta 1", "00-001", "600123456")));
        verify(orderRepository, never()).save(any(PurchaseOrder.class));
    }

    @Test
    void checkoutShouldReserveOfferAndCreatePendingOrder() throws Exception {
        givenBuyer();
        Offer offer = offer(OfferStatus.ACTIVE);
        when(offerRepository.findByIdForUpdate(20L)).thenReturn(Optional.of(offer));
        when(sellerAccountService.isPayoutReady(2L)).thenReturn(true);
        when(orderRepository.save(any(PurchaseOrder.class))).thenAnswer(i -> i.getArgument(0));

        Session session = mock(Session.class);
        when(session.getId()).thenReturn("cs_test_1");
        when(session.getUrl()).thenReturn("https://checkout.stripe.test/pay");

        try (MockedStatic<Session> sessions = mockStatic(Session.class)) {
            sessions.when(() -> Session.create(
                    any(SessionCreateParams.class), any(RequestOptions.class)))
                    .thenReturn(session);

            OrderResponse response = checkout("  Warszawa ", "Prosta 1", "00 001", "600 123-456");

            assertEquals(OrderStatus.PENDING_PAYMENT, response.status());
            assertEquals("https://checkout.stripe.test/pay", response.checkoutUrl());
            assertEquals("Warszawa", response.shippingCity());
            assertEquals("00-001", response.shippingPostalCode());
            assertEquals("600123456", response.shippingPhone());
        }

        assertEquals(OfferStatus.RESERVED, offer.getStatus());
        verify(offerRepository).save(offer);

        ArgumentCaptor<PurchaseOrder> saved = ArgumentCaptor.forClass(PurchaseOrder.class);
        verify(orderRepository, org.mockito.Mockito.times(2)).save(saved.capture());
        PurchaseOrder order = saved.getAllValues().get(1);
        var expected = calculator.calculate(new BigDecimal("100.00"), new BigDecimal("10.00"));
        assertEquals(1L, order.getBuyerId());
        assertEquals(2L, order.getSellerId());
        assertEquals(expected.total(), order.getTotalAmount());
        assertEquals("pln", order.getCurrency());
        assertEquals("cs_test_1", order.getStripeSessionId());
        assertNotNull(order.getCheckoutExpiresAt());
    }

    @Test
    void checkoutShouldWrapStripeErrorInGatewayException() throws Exception {
        givenBuyer();
        when(offerRepository.findByIdForUpdate(20L))
                .thenReturn(Optional.of(offer(OfferStatus.ACTIVE)));
        when(sellerAccountService.isPayoutReady(2L)).thenReturn(true);
        when(orderRepository.save(any(PurchaseOrder.class))).thenAnswer(i -> i.getArgument(0));

        try (MockedStatic<Session> sessions = mockStatic(Session.class)) {
            sessions.when(() -> Session.create(
                    any(SessionCreateParams.class), any(RequestOptions.class)))
                    .thenThrow(new ApiConnectionException("brak połączenia"));

            PaymentGatewayException ex = assertThrows(PaymentGatewayException.class,
                    () -> checkout("Warszawa", "Prosta 1", "00-001", "600123456"));

            assertEquals("Nie udało się utworzyć płatności. Spróbuj ponownie.", ex.getMessage());
        }
    }

    // ---------------- anulowanie ----------------

    @Test
    void cancelPendingShouldCancelOrderAndReleaseOffer() {
        givenBuyer();
        PurchaseOrder order = order(OrderStatus.PENDING_PAYMENT);
        givenLockedOrder(order);
        Offer offer = offer(OfferStatus.RESERVED);
        when(offerRepository.findById(20L)).thenReturn(Optional.of(offer));

        OrderResponse response = service.cancelPending(BUYER_EMAIL, 5L);

        assertEquals(OrderStatus.CANCELLED, response.status());
        assertEquals(OfferStatus.ACTIVE, offer.getStatus());
        verify(offerRepository).save(offer);
    }

    @Test
    void cancelPendingShouldNotTouchOrderThatIsNotPending() {
        givenBuyer();
        givenLockedOrder(order(OrderStatus.PAID));

        OrderResponse response = service.cancelPending(BUYER_EMAIL, 5L);

        assertEquals(OrderStatus.PAID, response.status());
        verify(offerRepository, never()).save(any(Offer.class));
    }

    @Test
    void cancelPendingShouldRejectForeignOrder() {
        when(userRepository.findByEmail(SELLER_EMAIL)).thenReturn(Optional.of(seller));
        givenLockedOrder(order(OrderStatus.PENDING_PAYMENT));

        assertEquals("To nie jest Twoje zamówienie",
                illegalArgument(() -> service.cancelPending(SELLER_EMAIL, 5L)));
    }

    @Test
    void cancelPendingShouldRejectMissingOrder() {
        givenBuyer();
        when(orderRepository.findByIdForUpdate(5L)).thenReturn(Optional.empty());

        assertEquals("Zamówienie nie zostało znalezione",
                illegalArgument(() -> service.cancelPending(BUYER_EMAIL, 5L)));
    }

    // ---------------- webhook ----------------

    @Test
    void completedWebhookShouldIgnoreUnknownSession() {
        when(orderRepository.findBySessionIdForUpdate("cs_x")).thenReturn(Optional.empty());

        service.handleCheckoutCompleted("cs_x");

        verify(eventPublisher, never()).publishEvent(any(Object.class));
    }

    @Test
    void completedWebhookShouldMarkOrderAsPaidAndPublishEvent() {
        PurchaseOrder order = order(OrderStatus.PENDING_PAYMENT);
        when(orderRepository.findBySessionIdForUpdate("cs_1")).thenReturn(Optional.of(order));

        Session session = mock(Session.class);
        when(session.getPaymentStatus()).thenReturn("paid");
        when(session.getPaymentIntent()).thenReturn("pi_1");
        PaymentIntent intent = mock(PaymentIntent.class);
        when(intent.getLatestCharge()).thenReturn("ch_1");

        try (MockedStatic<Session> sessions = mockStatic(Session.class);
             MockedStatic<PaymentIntent> intents = mockStatic(PaymentIntent.class)) {
            sessions.when(() -> Session.retrieve(anyString())).thenReturn(session);
            intents.when(() -> PaymentIntent.retrieve(anyString())).thenReturn(intent);

            service.handleCheckoutCompleted("cs_1");
        }

        assertEquals(OrderStatus.PAID, order.getStatus());
        assertEquals("pi_1", order.getStripePaymentIntentId());
        assertEquals("ch_1", order.getStripeChargeId());
        assertNotNull(order.getPaidAt());
        assertNotNull(order.getShipDeadline());
        assertTrue(order.getShipDeadline().isAfter(LocalDateTime.now().plusHours(47)));
        assertTrue(order.isSellerUnread());

        ArgumentCaptor<Object> event = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher).publishEvent(event.capture());
        OrderPaidEvent paid = (OrderPaidEvent) event.getValue();
        assertEquals(5L, paid.orderId());
        assertEquals(2L, paid.sellerId());
        assertEquals(48L, paid.shipHours());
    }

    @Test
    void completedWebhookShouldIgnoreUnpaidSession() {
        PurchaseOrder order = order(OrderStatus.PENDING_PAYMENT);
        when(orderRepository.findBySessionIdForUpdate("cs_1")).thenReturn(Optional.of(order));
        Session session = mock(Session.class);
        when(session.getPaymentStatus()).thenReturn("unpaid");

        try (MockedStatic<Session> sessions = mockStatic(Session.class)) {
            sessions.when(() -> Session.retrieve(anyString())).thenReturn(session);

            service.handleCheckoutCompleted("cs_1");
        }

        assertEquals(OrderStatus.PENDING_PAYMENT, order.getStatus());
        verify(eventPublisher, never()).publishEvent(any(Object.class));
    }

    @Test
    void completedWebhookShouldBeIdempotentForAlreadyPaidOrder() {
        PurchaseOrder order = order(OrderStatus.SHIPPED);
        when(orderRepository.findBySessionIdForUpdate("cs_1")).thenReturn(Optional.of(order));
        Session session = mock(Session.class);
        when(session.getPaymentStatus()).thenReturn("paid");

        try (MockedStatic<Session> sessions = mockStatic(Session.class)) {
            sessions.when(() -> Session.retrieve(anyString())).thenReturn(session);

            service.handleCheckoutCompleted("cs_1");
        }

        assertEquals(OrderStatus.SHIPPED, order.getStatus());
        verify(eventPublisher, never()).publishEvent(any(Object.class));
    }

    @Test
    void expiredWebhookShouldCancelPendingOrderAndReleaseOffer() {
        PurchaseOrder order = order(OrderStatus.PENDING_PAYMENT);
        when(orderRepository.findBySessionIdForUpdate("cs_1")).thenReturn(Optional.of(order));
        Offer offer = offer(OfferStatus.RESERVED);
        when(offerRepository.findById(20L)).thenReturn(Optional.of(offer));

        service.handleCheckoutExpired("cs_1");

        assertEquals(OrderStatus.CANCELLED, order.getStatus());
        assertEquals(OfferStatus.ACTIVE, offer.getStatus());
    }

    @Test
    void expiredWebhookShouldNotChangePaidOrder() {
        PurchaseOrder order = order(OrderStatus.PAID);
        when(orderRepository.findBySessionIdForUpdate("cs_1")).thenReturn(Optional.of(order));

        service.handleCheckoutExpired("cs_1");

        assertEquals(OrderStatus.PAID, order.getStatus());
        verify(offerRepository, never()).findById(any());
    }

    @Test
    void expiredWebhookShouldIgnoreUnknownSession() {
        when(orderRepository.findBySessionIdForUpdate("cs_x")).thenReturn(Optional.empty());

        service.handleCheckoutExpired("cs_x");

        verify(offerRepository, never()).findById(any());
    }

    // ---------------- wysyłka ----------------

    @Test
    void sellerShouldMarkPaidOrderAsShipped() {
        givenSeller();
        PurchaseOrder order = order(OrderStatus.PAID);
        givenLockedOrder(order);

        OrderResponse response = service.markShipped(SELLER_EMAIL, 5L);

        assertEquals(OrderStatus.SHIPPED, response.status());
        assertNotNull(order.getShippedAt());
        assertTrue(order.isBuyerUnread());
        // sprzedawca widzi adres po opłaceniu
        assertEquals("Warszawa", response.shippingCity());
    }

    @Test
    void markShippedShouldRejectNonSeller() {
        givenBuyer();
        givenLockedOrder(order(OrderStatus.PAID));

        assertEquals("To nie jest Twoja sprzedaż",
                illegalArgument(() -> service.markShipped(BUYER_EMAIL, 5L)));
    }

    @Test
    void markShippedShouldRequirePaidStatus() {
        givenSeller();
        givenLockedOrder(order(OrderStatus.PENDING_PAYMENT));

        assertEquals("Wysyłkę można oznaczyć tylko dla opłaconego zamówienia",
                illegalState(() -> service.markShipped(SELLER_EMAIL, 5L)));
    }

    // ---------------- odbiór i potwierdzenie ----------------

    @Test
    void buyerShouldMarkShippedOrderAsReceived() {
        givenBuyer();
        PurchaseOrder order = order(OrderStatus.SHIPPED);
        givenLockedOrder(order);

        OrderResponse response = service.markReceived(BUYER_EMAIL, 5L);

        assertEquals(OrderStatus.DELIVERED, response.status());
        assertNotNull(order.getDeliveredAt());
        assertTrue(order.getConfirmDeadline().isAfter(LocalDateTime.now().plusHours(23)));
    }

    @Test
    void markReceivedShouldRejectOtherUser() {
        givenSeller();
        givenLockedOrder(order(OrderStatus.SHIPPED));

        assertEquals("To nie jest Twoje zamówienie",
                illegalArgument(() -> service.markReceived(SELLER_EMAIL, 5L)));
    }

    @Test
    void markReceivedShouldRequireShippedStatus() {
        givenBuyer();
        givenLockedOrder(order(OrderStatus.PAID));

        assertEquals("Odbiór można potwierdzić po tym, jak sprzedawca wyśle towar",
                illegalState(() -> service.markReceived(BUYER_EMAIL, 5L)));
    }

    @Test
    void confirmShouldCompleteOrderWhoseTransferAlreadyExists() {
        givenBuyer();
        PurchaseOrder order = order(OrderStatus.DELIVERED);
        order.setStripeTransferId("tr_1");
        givenLockedOrder(order);

        OrderResponse response = service.confirmOrder(BUYER_EMAIL, 5L);

        assertEquals(OrderStatus.COMPLETED, response.status());
    }

    @Test
    void confirmShouldRejectOrderInWrongStatus() {
        givenBuyer();
        givenLockedOrder(order(OrderStatus.PAID));

        assertEquals("Zamówienia nie można teraz potwierdzić",
                illegalState(() -> service.confirmOrder(BUYER_EMAIL, 5L)));
    }

    @Test
    void confirmShouldRejectForeignOrder() {
        givenSeller();
        givenLockedOrder(order(OrderStatus.SHIPPED));

        assertEquals("To nie jest Twoje zamówienie",
                illegalArgument(() -> service.confirmOrder(SELLER_EMAIL, 5L)));
    }

    @Test
    void confirmShouldFailWhenSellerHasNoPayoutAccount() {
        givenBuyer();
        givenLockedOrder(order(OrderStatus.SHIPPED));
        when(sellerAccountRepository.findByUserId(2L)).thenReturn(Optional.empty());

        assertEquals("Sprzedawca nie ma konta wypłat",
                illegalState(() -> service.confirmOrder(BUYER_EMAIL, 5L)));
    }

    // ---------------- spory ----------------

    @Test
    void buyerShouldOpenDisputeForShippedOrder() {
        givenBuyer();
        PurchaseOrder order = order(OrderStatus.SHIPPED);
        givenLockedOrder(order);

        OrderResponse response = service.openDispute(BUYER_EMAIL, 5L, "  Uszkodzony towar ");

        assertEquals(OrderStatus.DISPUTED, response.status());
        assertEquals("Uszkodzony towar", order.getDisputeReason());
    }

    @Test
    void buyerShouldOpenDisputeInsideConfirmationWindow() {
        givenBuyer();
        PurchaseOrder order = order(OrderStatus.DELIVERED);
        order.setConfirmDeadline(LocalDateTime.now().plusHours(2));
        givenLockedOrder(order);

        assertEquals(OrderStatus.DISPUTED,
                service.openDispute(BUYER_EMAIL, 5L, "Nie działa").status());
    }

    @Test
    void disputeShouldBeRejectedAfterConfirmationWindow() {
        givenBuyer();
        PurchaseOrder order = order(OrderStatus.DELIVERED);
        order.setConfirmDeadline(LocalDateTime.now().minusMinutes(1));
        givenLockedOrder(order);

        assertEquals("Zgłoszenie problemu jest już niemożliwe dla tego zamówienia",
                illegalState(() -> service.openDispute(BUYER_EMAIL, 5L, "Za późno")));
    }

    @Test
    void disputeShouldBeRejectedForPaidOrder() {
        givenBuyer();
        givenLockedOrder(order(OrderStatus.PAID));

        assertEquals("Zgłoszenie problemu jest już niemożliwe dla tego zamówienia",
                illegalState(() -> service.openDispute(BUYER_EMAIL, 5L, "x")));
    }

    @Test
    void disputeShouldRequireReason() {
        givenBuyer();
        givenLockedOrder(order(OrderStatus.SHIPPED));

        assertEquals("Opisz, jaki jest problem",
                illegalArgument(() -> service.openDispute(BUYER_EMAIL, 5L, "   ")));
    }

    @Test
    void disputeReasonShouldBeTruncatedTo500Characters() {
        givenBuyer();
        PurchaseOrder order = order(OrderStatus.SHIPPED);
        givenLockedOrder(order);

        service.openDispute(BUYER_EMAIL, 5L, "x".repeat(800));

        assertEquals(500, order.getDisputeReason().length());
    }

    @Test
    void disputeShouldBeRejectedForForeignOrder() {
        givenSeller();
        givenLockedOrder(order(OrderStatus.SHIPPED));

        assertEquals("To nie jest Twoje zamówienie",
                illegalArgument(() -> service.openDispute(SELLER_EMAIL, 5L, "x")));
    }

    @Test
    void resolveShouldRequireDisputedOrder() {
        givenLockedOrder(order(OrderStatus.SHIPPED));

        assertEquals("To zamówienie nie jest w sporze",
                illegalState(() -> service.resolveDispute(5L, true)));
    }

    @Test
    void resolveInFavourOfSellerShouldReleaseFunds() {
        PurchaseOrder order = order(OrderStatus.DISPUTED);
        order.setStripeTransferId("tr_1");
        givenLockedOrder(order);

        OrderResponse response = service.resolveDispute(5L, false);

        assertEquals(OrderStatus.COMPLETED, response.status());
    }

    @Test
    void refundShouldFailWhenThereIsNoPaymentToRefund() {
        givenLockedOrder(order(OrderStatus.DISPUTED));

        assertEquals("Brak płatności do zwrotu",
                illegalState(() -> service.resolveDispute(5L, true)));
    }

    // ---------------- odczyt ----------------

    @Test
    void purchasesShouldExposeCheckoutUrlOnlyForPendingOrders() {
        givenBuyer();
        PurchaseOrder pending = order(OrderStatus.PENDING_PAYMENT);
        pending.setStripeCheckoutUrl("https://checkout.stripe.test/pay");
        PurchaseOrder cancelled = order(OrderStatus.CANCELLED);
        cancelled.setStripeCheckoutUrl("https://checkout.stripe.test/old");
        when(orderRepository.findByBuyerIdOrderByCreatedAtDesc(1L))
                .thenReturn(List.of(pending, cancelled));

        List<OrderResponse> purchases = service.getPurchases(BUYER_EMAIL);

        assertEquals(2, purchases.size());
        assertEquals("https://checkout.stripe.test/pay", purchases.get(0).checkoutUrl());
        assertNull(purchases.get(1).checkoutUrl());
        // kupujący zawsze widzi swój adres
        assertEquals("Warszawa", purchases.get(1).shippingCity());
    }

    @Test
    void salesShouldHideUnpaidAndCancelledOrders() {
        givenSeller();
        when(orderRepository.findBySellerIdOrderByCreatedAtDesc(2L)).thenReturn(List.of(
                order(OrderStatus.PENDING_PAYMENT),
                order(OrderStatus.CANCELLED),
                order(OrderStatus.PAID),
                order(OrderStatus.REFUNDED)));

        List<OrderResponse> sales = service.getSales(SELLER_EMAIL);

        assertEquals(2, sales.size());
        assertEquals(OrderStatus.PAID, sales.get(0).status());
        assertEquals("Warszawa", sales.get(0).shippingCity());
        // po zwrocie sprzedawca nie widzi już adresu kupującego
        assertEquals(OrderStatus.REFUNDED, sales.get(1).status());
        assertNull(sales.get(1).shippingCity());
    }

    @Test
    void shouldCountUnreadOrders() {
        givenBuyer();
        when(orderRepository.countByBuyerIdAndBuyerUnreadTrue(1L)).thenReturn(3L);
        when(orderRepository.countBySellerIdAndSellerUnreadTrue(1L)).thenReturn(1L);

        UnreadOrders unread = service.countUnread(BUYER_EMAIL);

        assertEquals(3L, unread.purchases());
        assertEquals(1L, unread.sales());
    }

    @Test
    void markSeenShouldClearBothUnreadFlags() {
        givenBuyer();

        service.markSeen(BUYER_EMAIL);

        verify(orderRepository).clearBuyerUnread(1L);
        verify(orderRepository).clearSellerUnread(1L);
    }

    // ---------------- zadania cykliczne ----------------

    @Test
    void expirePendingShouldCancelExpiredOrder() {
        PurchaseOrder order = order(OrderStatus.PENDING_PAYMENT);
        order.setCheckoutExpiresAt(LocalDateTime.now().minusMinutes(1));
        givenLockedOrder(order);
        Offer offer = offer(OfferStatus.RESERVED);
        when(offerRepository.findById(20L)).thenReturn(Optional.of(offer));

        service.expirePending(5L);

        assertEquals(OrderStatus.CANCELLED, order.getStatus());
        assertEquals(OfferStatus.ACTIVE, offer.getStatus());
    }

    @Test
    void expirePendingShouldKeepOrderThatHasNotExpiredYet() {
        PurchaseOrder order = order(OrderStatus.PENDING_PAYMENT);
        order.setCheckoutExpiresAt(LocalDateTime.now().plusMinutes(10));
        givenLockedOrder(order);

        service.expirePending(5L);

        assertEquals(OrderStatus.PENDING_PAYMENT, order.getStatus());
    }

    @Test
    void refundMissedShipmentShouldIgnoreOrderBeforeDeadline() {
        PurchaseOrder order = order(OrderStatus.PAID);
        order.setShipDeadline(LocalDateTime.now().plusHours(5));
        givenLockedOrder(order);

        service.refundMissedShipment(5L);

        assertEquals(OrderStatus.PAID, order.getStatus());
    }

    @Test
    void refundMissedShipmentShouldIgnoreOrderThatIsNotPaid() {
        PurchaseOrder order = order(OrderStatus.SHIPPED);
        order.setShipDeadline(LocalDateTime.now().minusHours(5));
        givenLockedOrder(order);

        service.refundMissedShipment(5L);

        assertEquals(OrderStatus.SHIPPED, order.getStatus());
    }

    @Test
    void refundMissedShipmentAfterDeadlineShouldRequirePayment() {
        PurchaseOrder order = order(OrderStatus.PAID);
        order.setShipDeadline(LocalDateTime.now().minusHours(1));
        givenLockedOrder(order);

        assertEquals("Brak płatności do zwrotu",
                illegalState(() -> service.refundMissedShipment(5L)));
    }

    @Test
    void autoDeliverShouldMarkOldShipmentAsDelivered() {
        PurchaseOrder order = order(OrderStatus.SHIPPED);
        order.setShippedAt(LocalDateTime.now().minusDays(8));
        givenLockedOrder(order);

        service.autoDeliver(5L);

        assertEquals(OrderStatus.DELIVERED, order.getStatus());
        assertNotNull(order.getConfirmDeadline());
    }

    @Test
    void autoDeliverShouldIgnoreRecentShipment() {
        PurchaseOrder order = order(OrderStatus.SHIPPED);
        order.setShippedAt(LocalDateTime.now().minusDays(2));
        givenLockedOrder(order);

        service.autoDeliver(5L);

        assertEquals(OrderStatus.SHIPPED, order.getStatus());
    }

    @Test
    void autoReleaseShouldCompleteOrderAfterConfirmationDeadline() {
        PurchaseOrder order = order(OrderStatus.DELIVERED);
        order.setConfirmDeadline(LocalDateTime.now().minusMinutes(5));
        order.setStripeTransferId("tr_1");
        givenLockedOrder(order);

        service.autoRelease(5L);

        assertEquals(OrderStatus.COMPLETED, order.getStatus());
    }

    @Test
    void autoReleaseShouldWaitUntilDeadline() {
        PurchaseOrder order = order(OrderStatus.DELIVERED);
        order.setConfirmDeadline(LocalDateTime.now().plusHours(3));
        givenLockedOrder(order);

        service.autoRelease(5L);

        assertEquals(OrderStatus.DELIVERED, order.getStatus());
        assertFalse(order.getStripeTransferId() != null);
    }
}
