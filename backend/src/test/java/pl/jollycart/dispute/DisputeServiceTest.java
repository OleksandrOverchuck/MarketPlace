package pl.jollycart.dispute;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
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
import org.springframework.core.io.Resource;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.multipart.MultipartFile;

import pl.jollycart.dispute.DisputeDtos.DisputeDetail;
import pl.jollycart.dispute.DisputeDtos.DisputeSummary;
import pl.jollycart.file.FileService;
import pl.jollycart.file.ImageFileValidator;
import pl.jollycart.payment.OrderRepository;
import pl.jollycart.payment.OrderResponse;
import pl.jollycart.payment.OrderService;
import pl.jollycart.payment.OrderStatus;
import pl.jollycart.payment.PaymentGatewayException;
import pl.jollycart.payment.PurchaseOrder;
import pl.jollycart.user.User;
import pl.jollycart.user.UserRepository;

@ExtendWith(MockitoExtension.class)
class DisputeServiceTest {

    private static final String BUYER_EMAIL = "buyer@example.com";
    private static final String STAFF_EMAIL = "mod@example.com";

    @Mock
    private OrderDisputeRepository disputeRepository;

    @Mock
    private DisputeImageRepository imageRepository;

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private OrderService orderService;

    @Mock
    private FileService fileService;

    @Mock
    private ImageFileValidator imageFileValidator;

    private DisputeService service;

    private User buyer;
    private User staff;

    @BeforeEach
    void setUp() {
        service = new DisputeService(
                disputeRepository, imageRepository, orderRepository,
                userRepository, orderService, fileService, imageFileValidator);

        buyer = user(1L, BUYER_EMAIL, "kupujacy");
        staff = user(9L, STAFF_EMAIL, "moderator");
    }

    // ---------------- pomocnicze ----------------

    private static User user(Long id, String email, String nickname) {
        User u = new User();
        u.setId(id);
        u.setEmail(email);
        u.setNickname(nickname);
        return u;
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
        return o;
    }

    private OrderDispute dispute(DisputeStatus status) {
        OrderDispute d = new OrderDispute();
        ReflectionTestUtils.setField(d, "id", 7L);
        d.setOrderId(5L);
        d.setReporterId(1L);
        d.setTitle("Uszkodzony rower");
        d.setDescription("Rama pęknięta");
        d.setStatus(status);
        return d;
    }

    private MockMultipartFile image(String name) {
        return new MockMultipartFile("files", name, "image/png", new byte[] {1, 2, 3});
    }

    private String illegalArgument(Runnable action) {
        return assertThrows(IllegalArgumentException.class, action::run).getMessage();
    }

    private String illegalState(Runnable action) {
        return assertThrows(IllegalStateException.class, action::run).getMessage();
    }

    private OrderResponse open(String title, String description, List<MultipartFile> files) {
        return service.openDispute(BUYER_EMAIL, 5L, title, description, files);
    }

    // ---------------- otwarcie zgłoszenia: walidacja ----------------

    @Test
    void openShouldRequireTitle() {
        assertEquals("Podaj tytuł zgłoszenia", illegalArgument(() -> open("  ", "opis", null)));
        assertEquals("Podaj tytuł zgłoszenia", illegalArgument(() -> open(null, "opis", null)));
    }

    @Test
    void openShouldRejectTooLongTitle() {
        assertEquals("Tytuł może mieć najwyżej 150 znaków",
                illegalArgument(() -> open("a".repeat(151), "opis", null)));
    }

    @Test
    void openShouldRequireDescription() {
        assertEquals("Opisz, jaki jest problem", illegalArgument(() -> open("Tytuł", " ", null)));
    }

    @Test
    void openShouldRejectTooLongDescription() {
        assertEquals("Opis może mieć najwyżej 2000 znaków",
                illegalArgument(() -> open("Tytuł", "a".repeat(2001), null)));
    }

    @Test
    void openShouldRejectMoreThanFiveImages() {
        List<MultipartFile> files = List.of(
                image("1.png"), image("2.png"), image("3.png"),
                image("4.png"), image("5.png"), image("6.png"));

        assertEquals("Możesz dodać najwyżej 5 zdjęć",
                illegalArgument(() -> open("Tytuł", "Opis", files)));
        verify(orderService, never()).openDispute(any(), any(), any());
    }

    @Test
    void openShouldPropagateImageValidationErrorBeforeChangingOrder() {
        MockMultipartFile fake = image("fake.png");
        doThrow(new IllegalArgumentException("Plik nie jest prawidłowym obrazem PNG lub JPG"))
                .when(imageFileValidator).validate(any(MultipartFile.class), anyLong());

        assertEquals("Plik nie jest prawidłowym obrazem PNG lub JPG",
                illegalArgument(() -> open("Tytuł", "Opis", List.of(fake))));
        verify(orderService, never()).openDispute(any(), any(), any());
        verify(disputeRepository, never()).save(any(OrderDispute.class));
    }

    // ---------------- otwarcie zgłoszenia: przebieg ----------------

    @Test
    void openShouldCreateDisputeWithImages() {
        OrderResponse response = mock(OrderResponse.class);
        when(orderService.openDispute(BUYER_EMAIL, 5L, "Uszkodzony rower")).thenReturn(response);
        when(userRepository.findByEmail(BUYER_EMAIL)).thenReturn(Optional.of(buyer));
        when(disputeRepository.save(any(OrderDispute.class))).thenAnswer(i -> i.getArgument(0));

        MockMultipartFile first = image("../tmp/photo.png");
        MockMultipartFile second = new MockMultipartFile("files", null, "image/png", new byte[] {4});
        when(fileService.storeFile(first)).thenReturn("stored-1.png");
        when(fileService.storeFile(second)).thenReturn("stored-2.png");

        List<MultipartFile> files = new java.util.ArrayList<>();
        files.add(first);
        files.add(null);
        files.add(new MockMultipartFile("files", "empty.png", "image/png", new byte[0]));
        files.add(second);

        OrderResponse result = open("  Uszkodzony rower ", " Rama pęknięta ", files);

        assertSame(response, result);

        ArgumentCaptor<OrderDispute> savedDispute = ArgumentCaptor.forClass(OrderDispute.class);
        verify(disputeRepository).save(savedDispute.capture());
        OrderDispute dispute = savedDispute.getValue();
        assertEquals(5L, dispute.getOrderId());
        assertEquals(1L, dispute.getReporterId());
        assertEquals("Uszkodzony rower", dispute.getTitle());
        assertEquals("Rama pęknięta", dispute.getDescription());
        assertEquals(DisputeStatus.OPEN, dispute.getStatus());

        ArgumentCaptor<DisputeImage> savedImages = ArgumentCaptor.forClass(DisputeImage.class);
        verify(imageRepository, times(2)).save(savedImages.capture());
        assertEquals("photo.png", savedImages.getAllValues().get(0).getFileName());
        assertEquals("stored-1.png", savedImages.getAllValues().get(0).getStoredFileName());
        assertEquals("zdjecie", savedImages.getAllValues().get(1).getFileName());
        assertEquals("stored-2.png", savedImages.getAllValues().get(1).getStoredFileName());
        verify(imageFileValidator, times(2)).validate(any(MultipartFile.class), eq(5L * 1024 * 1024));
    }

    @Test
    void openShouldDeleteStoredFilesWhenSavingImagesFails() {
        when(orderService.openDispute(BUYER_EMAIL, 5L, "Tytuł")).thenReturn(mock(OrderResponse.class));
        when(userRepository.findByEmail(BUYER_EMAIL)).thenReturn(Optional.of(buyer));
        when(disputeRepository.save(any(OrderDispute.class))).thenAnswer(i -> i.getArgument(0));

        MockMultipartFile first = image("1.png");
        MockMultipartFile second = image("2.png");
        when(fileService.storeFile(first)).thenReturn("stored-1.png");
        when(fileService.storeFile(second)).thenThrow(new RuntimeException("dysk pełny"));

        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> open("Tytuł", "Opis", List.of(first, second)));

        assertEquals("dysk pełny", ex.getMessage());
        verify(fileService).deleteFile("stored-1.png");
    }

    @Test
    void openShouldFailWhenOrderServiceRejectsDispute() {
        when(orderService.openDispute(BUYER_EMAIL, 5L, "Tytuł"))
                .thenThrow(new IllegalStateException(
                        "Zgłoszenie problemu jest już niemożliwe dla tego zamówienia"));

        assertEquals("Zgłoszenie problemu jest już niemożliwe dla tego zamówienia",
                illegalState(() -> open("Tytuł", "Opis", null)));
        verify(disputeRepository, never()).save(any(OrderDispute.class));
    }

    // ---------------- lista i liczniki ----------------

    @Test
    void listShouldBackfillLegacyDisputesForOpenStatus() {
        PurchaseOrder legacy = order(OrderStatus.DISPUTED);
        legacy.setDisputeReason(null);
        when(orderRepository.findByStatusOrderByUpdatedAtAsc(OrderStatus.DISPUTED))
                .thenReturn(List.of(legacy));
        when(disputeRepository.existsByOrderId(5L)).thenReturn(false);
        OrderDispute stored = dispute(DisputeStatus.OPEN);
        when(disputeRepository.findByStatusOrderByCreatedAtAsc(DisputeStatus.OPEN))
                .thenReturn(List.of(stored));
        when(orderRepository.findById(5L)).thenReturn(Optional.of(legacy));
        when(userRepository.findById(1L)).thenReturn(Optional.of(buyer));
        when(userRepository.findById(2L)).thenReturn(Optional.empty());
        when(imageRepository.countByDisputeId(7L)).thenReturn(2L);

        List<DisputeSummary> result = service.list(null);

        ArgumentCaptor<OrderDispute> backfilled = ArgumentCaptor.forClass(OrderDispute.class);
        verify(disputeRepository).save(backfilled.capture());
        assertEquals("Zgłoszenie problemu", backfilled.getValue().getTitle());
        assertEquals("(brak opisu)", backfilled.getValue().getDescription());
        assertEquals(1L, backfilled.getValue().getReporterId());

        assertEquals(1, result.size());
        assertEquals("kupujacy", result.get(0).buyerNickname());
        assertEquals("(usunięty użytkownik)", result.get(0).sellerNickname());
        assertEquals(2, result.get(0).imageCount());
    }

    @Test
    void listShouldNotDuplicateExistingDisputes() {
        PurchaseOrder disputed = order(OrderStatus.DISPUTED);
        when(orderRepository.findByStatusOrderByUpdatedAtAsc(OrderStatus.DISPUTED))
                .thenReturn(List.of(disputed));
        when(disputeRepository.existsByOrderId(5L)).thenReturn(true);
        when(disputeRepository.findByStatusOrderByCreatedAtAsc(DisputeStatus.OPEN))
                .thenReturn(List.of());

        assertTrue(service.list(DisputeStatus.OPEN).isEmpty());
        verify(disputeRepository, never()).save(any(OrderDispute.class));
    }

    @Test
    void listResolvedShouldSkipBackfill() {
        when(disputeRepository.findTop100ByStatusOrderByResolvedAtDesc(DisputeStatus.RESOLVED))
                .thenReturn(List.of());

        assertTrue(service.list(DisputeStatus.RESOLVED).isEmpty());
        verify(orderRepository, never()).findByStatusOrderByUpdatedAtAsc(any());
    }

    @Test
    void countOpenShouldReturnNumberOfOpenDisputes() {
        when(orderRepository.findByStatusOrderByUpdatedAtAsc(OrderStatus.DISPUTED))
                .thenReturn(List.of());
        when(disputeRepository.countByStatus(DisputeStatus.OPEN)).thenReturn(4L);

        assertEquals(4L, service.countOpen());
    }

    // ---------------- szczegóły i zdjęcia ----------------

    @Test
    void getDetailShouldCombineDisputeOrderAndImages() {
        OrderDispute dispute = dispute(DisputeStatus.OPEN);
        PurchaseOrder order = order(OrderStatus.DISPUTED);
        DisputeImage img = new DisputeImage();
        ReflectionTestUtils.setField(img, "id", 3L);
        img.setFileName("a.png");
        img.setContentType("image/png");
        img.setFileSize(12L);
        when(disputeRepository.findById(7L)).thenReturn(Optional.of(dispute));
        when(orderRepository.findById(5L)).thenReturn(Optional.of(order));
        when(imageRepository.findByDisputeIdOrderByIdAsc(7L)).thenReturn(List.of(img));
        when(userRepository.findById(1L)).thenReturn(Optional.of(buyer));
        when(userRepository.findById(2L)).thenReturn(Optional.empty());

        DisputeDetail detail = service.getDetail(7L);

        assertEquals("Uszkodzony rower", detail.title());
        assertEquals("Rama pęknięta", detail.description());
        assertEquals("kupujacy", detail.buyerNickname());
        assertEquals(OrderStatus.DISPUTED, detail.orderStatus());
        assertEquals(new BigDecimal("110.00"), detail.sellerPayout());
        assertEquals(1, detail.images().size());
        assertEquals("a.png", detail.images().get(0).fileName());
    }

    @Test
    void getDetailShouldRejectMissingDispute() {
        when(disputeRepository.findById(7L)).thenReturn(Optional.empty());

        assertEquals("Zgłoszenie nie zostało znalezione", illegalArgument(() -> service.getDetail(7L)));
    }

    @Test
    void getDetailShouldRejectMissingOrder() {
        when(disputeRepository.findById(7L)).thenReturn(Optional.of(dispute(DisputeStatus.OPEN)));
        when(orderRepository.findById(5L)).thenReturn(Optional.empty());

        assertEquals("Zamówienie nie zostało znalezione", illegalArgument(() -> service.getDetail(7L)));
    }

    @Test
    void getImageShouldReturnImageOfDispute() {
        DisputeImage img = new DisputeImage();
        when(imageRepository.findByIdAndDisputeId(3L, 7L)).thenReturn(Optional.of(img));

        assertSame(img, service.getImage(7L, 3L));
    }

    @Test
    void getImageShouldRejectImageFromOtherDispute() {
        when(imageRepository.findByIdAndDisputeId(3L, 8L)).thenReturn(Optional.empty());

        assertEquals("Zdjęcie nie zostało znalezione", illegalArgument(() -> service.getImage(8L, 3L)));
    }

    @Test
    void loadImageFileShouldDelegateToFileService() {
        DisputeImage img = new DisputeImage();
        img.setStoredFileName("stored-1.png");
        Resource resource = mock(Resource.class);
        when(fileService.loadFile("stored-1.png")).thenReturn(resource);

        assertSame(resource, service.loadImageFile(img));
    }

    // ---------------- rozstrzygnięcie ----------------

    private void givenOpenDisputeForResolution(OrderDispute dispute, PurchaseOrder order) {
        when(userRepository.findByEmail(STAFF_EMAIL)).thenReturn(Optional.of(staff));
        when(disputeRepository.findByIdForUpdate(7L)).thenReturn(Optional.of(dispute));
        when(orderRepository.findById(5L)).thenReturn(Optional.of(order));
    }

    @Test
    void resolveShouldRequireDecision() {
        assertEquals("Wybierz decyzję",
                illegalArgument(() -> service.resolve(STAFF_EMAIL, 7L, null, "x")));
    }

    @Test
    void resolveShouldRejectUnknownStaffAccount() {
        when(userRepository.findByEmail(STAFF_EMAIL)).thenReturn(Optional.empty());

        assertEquals("Użytkownik nie został znaleziony", illegalArgument(
                () -> service.resolve(STAFF_EMAIL, 7L, DisputeResolution.PAY_SELLER, null)));
    }

    @Test
    void resolveShouldRejectMissingDispute() {
        when(userRepository.findByEmail(STAFF_EMAIL)).thenReturn(Optional.of(staff));
        when(disputeRepository.findByIdForUpdate(7L)).thenReturn(Optional.empty());

        assertEquals("Zgłoszenie nie zostało znalezione", illegalArgument(
                () -> service.resolve(STAFF_EMAIL, 7L, DisputeResolution.PAY_SELLER, null)));
    }

    @Test
    void resolveShouldRejectAlreadyResolvedDispute() {
        when(userRepository.findByEmail(STAFF_EMAIL)).thenReturn(Optional.of(staff));
        when(disputeRepository.findByIdForUpdate(7L))
                .thenReturn(Optional.of(dispute(DisputeStatus.RESOLVED)));

        assertEquals("To zgłoszenie zostało już rozwiązane", illegalState(
                () -> service.resolve(STAFF_EMAIL, 7L, DisputeResolution.PAY_SELLER, null)));
        verify(orderService, never()).resolveDispute(anyLong(), org.mockito.ArgumentMatchers.anyBoolean());
    }

    @Test
    void resolveShouldRejectStaffWhoIsPartyOfTheOrder() {
        staff.setId(1L); // moderator jest jednocześnie kupującym
        givenOpenDisputeForResolution(dispute(DisputeStatus.OPEN), order(OrderStatus.DISPUTED));

        assertEquals("Nie możesz rozstrzygnąć sporu, w którym jesteś stroną zamówienia",
                illegalState(() -> service.resolve(
                        STAFF_EMAIL, 7L, DisputeResolution.REFUND_BUYER, null)));
        verify(orderService, never()).resolveDispute(anyLong(), org.mockito.ArgumentMatchers.anyBoolean());
    }

    @Test
    void resolveShouldRejectTooLongNote() {
        givenOpenDisputeForResolution(dispute(DisputeStatus.OPEN), order(OrderStatus.DISPUTED));

        assertEquals("Uzasadnienie może mieć najwyżej 500 znaków", illegalArgument(
                () -> service.resolve(STAFF_EMAIL, 7L, DisputeResolution.PAY_SELLER, "x".repeat(501))));
    }

    @Test
    void resolveWithRefundShouldRefundBuyerAndCloseDispute() {
        OrderDispute dispute = dispute(DisputeStatus.OPEN);
        PurchaseOrder order = order(OrderStatus.DISPUTED);
        givenOpenDisputeForResolution(dispute, order);
        when(disputeRepository.findById(7L)).thenReturn(Optional.of(dispute));

        DisputeDetail detail = service.resolve(
                STAFF_EMAIL, 7L, DisputeResolution.REFUND_BUYER, "  Towar uszkodzony ");

        verify(orderService).resolveDispute(5L, true);
        assertEquals(DisputeStatus.RESOLVED, dispute.getStatus());
        assertEquals(DisputeResolution.REFUND_BUYER, dispute.getResolution());
        assertEquals(9L, dispute.getResolverId());
        assertEquals("moderator", dispute.getResolverNickname());
        assertEquals("Towar uszkodzony", dispute.getResolverNote());
        assertNotNull(dispute.getResolvedAt());
        assertTrue(order.isBuyerUnread());
        assertTrue(order.isSellerUnread());

        assertEquals(DisputeStatus.RESOLVED, detail.status());
        assertEquals("Towar uszkodzony", detail.resolverNote());
    }

    @Test
    void resolveInFavourOfSellerShouldStoreEmptyNoteAsNull() {
        OrderDispute dispute = dispute(DisputeStatus.OPEN);
        givenOpenDisputeForResolution(dispute, order(OrderStatus.DISPUTED));
        when(disputeRepository.findById(7L)).thenReturn(Optional.of(dispute));

        service.resolve(STAFF_EMAIL, 7L, DisputeResolution.PAY_SELLER, "   ");

        verify(orderService).resolveDispute(5L, false);
        assertEquals(DisputeResolution.PAY_SELLER, dispute.getResolution());
        assertNull(dispute.getResolverNote());
    }

    @Test
    void resolveShouldLeaveDisputeOpenWhenPaymentFails() {
        OrderDispute dispute = dispute(DisputeStatus.OPEN);
        givenOpenDisputeForResolution(dispute, order(OrderStatus.DISPUTED));
        when(orderService.resolveDispute(5L, true))
                .thenThrow(new PaymentGatewayException("Nie udało się zwrócić płatności."));

        assertThrows(PaymentGatewayException.class, () -> service.resolve(
                STAFF_EMAIL, 7L, DisputeResolution.REFUND_BUYER, null));

        assertEquals(DisputeStatus.OPEN, dispute.getStatus());
        assertNull(dispute.getResolution());
    }
}
