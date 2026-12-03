package com.jersey4u.service;

import com.jersey4u.dto.OrderItemRequest;
import com.jersey4u.dto.OrderRequest;
import com.jersey4u.model.CustomerOrder;
import com.jersey4u.model.Jersey;
import com.jersey4u.repository.JerseyRepository;
import com.jersey4u.repository.OrderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Unit Test Suite for OrderService.
 *
 * Tests business logic in complete isolation from the real MySQL database.
 * Uses Mockito to stub JerseyRepository and OrderRepository.
 */
@ExtendWith(MockitoExtension.class)
class OrderServiceTest {

    // 1. @Mock: Create fake repositories (no real database needed)
    @Mock
    private OrderRepository orderRepository;

    @Mock
    private JerseyRepository jerseyRepository;

    @Mock
    private EmailService emailService;

    // 2. @InjectMocks: Create real OrderService and inject the mocks into it
    @InjectMocks
    private OrderService orderService;

    private Jersey sampleRealMadridJersey;

    @BeforeEach
    void setUp() {
        // Prepare a sample kit before each test runs
        sampleRealMadridJersey = new Jersey();
        sampleRealMadridJersey.setId(1L);
        sampleRealMadridJersey.setName("Real Madrid 2024/25 Authentic Home Kit");
        sampleRealMadridJersey.setTeam("Real Madrid");
        sampleRealMadridJersey.setPrice(new BigDecimal("899.00"));
        sampleRealMadridJersey.setInStock(true);
    }

    @Test
    @DisplayName("Should successfully place COD order with custom Gold Foil printing and UCL sleeve patch")
    void testPlaceOrder_Success_WithCustomPrintingAndUclPatch() {
        // GIVEN (Arrange): Customer orders Jersey 1 with Gold Foil flocking (+249) & UCL Patch (+149)
        OrderItemRequest item = new OrderItemRequest();
        item.setJerseyId(1L);
        item.setSize("L");
        item.setQuantity(1);
        item.setCustomName("BELLINGHAM");
        item.setCustomNumber("5");
        item.setFontFinish("gold-foil");
        item.setSleevePatch("ucl");

        OrderRequest request = new OrderRequest();
        request.setCustomerName("Rayan Sheik");
        request.setCustomerPhone("9876543210");
        request.setCustomerEmail("rayansheik26@gmail.com");
        request.setShippingAddress("123 Football Avenue");
        request.setCity("Mumbai");
        request.setPincode("400001");
        request.setPaymentMethod("COD");
        request.setItems(List.of(item));

        // When OrderService asks for Jersey 1, return our sample kit
        when(jerseyRepository.findById(1L)).thenReturn(Optional.of(sampleRealMadridJersey));
        // When OrderService saves the order, return the order back
        when(orderRepository.save(any(CustomerOrder.class))).thenAnswer(invocation -> invocation.getArgument(0));

        // WHEN (Act): Execute the service method
        CustomerOrder placedOrder = orderService.placeOrder(request);

        // THEN (Assert): Verify calculations
        // Base Price (899.00) + Gold Foil (249.00) + UCL Patch (149.00) = 1297.00
        BigDecimal expectedSubtotal = new BigDecimal("1297.00");
        assertEquals(expectedSubtotal, placedOrder.getSubtotalAmount());

        // Since subtotal >= 999.00, shipping should be FREE (0.00)
        assertEquals(BigDecimal.ZERO, placedOrder.getShippingFee());
        assertEquals(expectedSubtotal, placedOrder.getTotalAmount());

        assertEquals("COD", placedOrder.getPaymentMethod());
        assertEquals("PENDING_COD", placedOrder.getPaymentStatus());
        assertEquals("CONFIRMED", placedOrder.getOrderStatus());
        assertTrue(placedOrder.getOrderCode().startsWith("J4U-"));

        // Verify orderRepository.save was actually called once
        verify(orderRepository, times(1)).save(any(CustomerOrder.class));
    }

    @Test
    @DisplayName("Should apply flat ₹99 shipping fee when subtotal is below ₹999 threshold")
    void testPlaceOrder_WithFlatShippingFee_WhenSubtotalBelowThreshold() {
        // GIVEN: Kit price is 849.00 without any custom printing
        Jersey manCityJersey = new Jersey();
        manCityJersey.setId(2L);
        manCityJersey.setName("Man City Home Kit");
        manCityJersey.setTeam("Manchester City");
        manCityJersey.setPrice(new BigDecimal("849.00"));
        manCityJersey.setInStock(true);

        OrderItemRequest item = new OrderItemRequest();
        item.setJerseyId(2L);
        item.setSize("M");
        item.setQuantity(1);

        OrderRequest request = new OrderRequest();
        request.setCustomerName("Rayan Sheik");
        request.setCustomerPhone("9876543210");
        request.setShippingAddress("Marine Drive");
        request.setCity("Mumbai");
        request.setPincode("400020");
        request.setPaymentMethod("COD");
        request.setItems(List.of(item));

        when(jerseyRepository.findById(2L)).thenReturn(Optional.of(manCityJersey));
        when(orderRepository.save(any(CustomerOrder.class))).thenAnswer(invocation -> invocation.getArgument(0));

        // WHEN
        CustomerOrder order = orderService.placeOrder(request);

        // THEN: Subtotal is 849.00 (< 999), so shipping fee of 99.00 must be added!
        assertEquals(new BigDecimal("849.00"), order.getSubtotalAmount());
        assertEquals(new BigDecimal("99.00"), order.getShippingFee());
        assertEquals(new BigDecimal("948.00"), order.getTotalAmount());
    }

    @Test
    @DisplayName("Should throw IllegalArgumentException when a jersey is marked Out of Stock")
    void testPlaceOrder_ThrowsException_WhenJerseyIsSoldOut() {
        // GIVEN: Jersey is sold out
        sampleRealMadridJersey.setInStock(false);

        OrderItemRequest item = new OrderItemRequest();
        item.setJerseyId(1L);

        OrderRequest request = new OrderRequest();
        request.setCustomerName("Rayan Sheik");
        request.setCustomerPhone("9876543210");
        request.setShippingAddress("Bandra West");
        request.setCity("Mumbai");
        request.setPincode("400050");
        request.setPaymentMethod("COD");
        request.setItems(List.of(item));

        when(jerseyRepository.findById(1L)).thenReturn(Optional.of(sampleRealMadridJersey));

        // WHEN & THEN: Placing order on sold out kit must throw exception
        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> orderService.placeOrder(request)
        );

        assertTrue(exception.getMessage().contains("currently sold out"));
        // Ensure nothing was saved in repository
        verify(orderRepository, never()).save(any());
    }

    @Test
    @DisplayName("Should throw IllegalArgumentException when PIN code is not 6 digits")
    void testPlaceOrder_ThrowsException_WhenPincodeIsInvalid() {
        // GIVEN: Invalid 3-digit PIN code
        OrderItemRequest item = new OrderItemRequest();
        item.setJerseyId(1L);

        OrderRequest request = new OrderRequest();
        request.setCustomerName("Rayan Sheik");
        request.setCustomerPhone("9876543210");
        request.setShippingAddress("Bandra West");
        request.setCity("Mumbai");
        request.setPincode("400"); // Invalid!
        request.setPaymentMethod("COD");
        request.setItems(List.of(item));

        // WHEN & THEN
        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> orderService.placeOrder(request)
        );

        assertEquals("Please enter a valid 6-digit Indian PIN code.", exception.getMessage());
    }

    @Test
    @DisplayName("Should update order fulfillment status successfully")
    void testUpdateOrderStatus_Success() {
        // GIVEN: Existing order with status CONFIRMED
        CustomerOrder order = new CustomerOrder();
        order.setOrderCode("J4U-2026-77338");
        order.setOrderStatus("CONFIRMED");

        when(orderRepository.findByOrderCode("J4U-2026-77338")).thenReturn(Optional.of(order));
        when(orderRepository.save(any(CustomerOrder.class))).thenAnswer(invocation -> invocation.getArgument(0));

        // WHEN: Admin changes status to SHIPPED
        CustomerOrder updated = orderService.updateOrderStatus("J4U-2026-77338", "SHIPPED");

        // THEN: Status is updated to SHIPPED and status email is dispatched
        assertEquals("SHIPPED", updated.getOrderStatus());
        verify(orderRepository, times(1)).save(order);
        verify(emailService, times(1)).sendOrderStatusUpdateEmail(eq(order), eq("SHIPPED"), anyString());
    }

    @Test
    @DisplayName("Should convert pending online order to confirmed COD order without duplicating")
    void testConvertOrderToCod_Success() {
        CustomerOrder pendingOrder = new CustomerOrder();
        pendingOrder.setOrderCode("J4U-2026-99112");
        pendingOrder.setPaymentMethod("RAZORPAY");
        pendingOrder.setPaymentStatus("PENDING_PAYMENT");
        pendingOrder.setOrderStatus("AWAITING_PAYMENT");

        when(orderRepository.findByOrderCode("J4U-2026-99112")).thenReturn(Optional.of(pendingOrder));
        when(orderRepository.save(any(CustomerOrder.class))).thenAnswer(invocation -> invocation.getArgument(0));

        CustomerOrder converted = orderService.convertOrderToCod("J4U-2026-99112");

        assertEquals("COD", converted.getPaymentMethod());
        assertEquals("PENDING_COD", converted.getPaymentStatus());
        assertEquals("CONFIRMED", converted.getOrderStatus());
        verify(orderRepository, times(1)).save(pendingOrder);
        verify(emailService, times(1)).sendOrderConfirmationEmail(pendingOrder);
    }

    @Test
    @DisplayName("Should allow customer to cancel paid order before shipping and record refund + send email")
    void testCancelOrderByCustomer_PaidOrderBeforeShipping_RefundsAndEmails() {
        CustomerOrder order = new CustomerOrder();
        order.setOrderCode("J4U-2026-88123");
        order.setCustomerEmail("fan@jersey4u.in");
        order.setPaymentMethod("RAZORPAY");
        order.setPaymentStatus("PAID");
        order.setOrderStatus("PROCESSING");
        order.setTotalAmount(new BigDecimal("998.00"));

        when(orderRepository.findByOrderCode("J4U-2026-88123")).thenReturn(Optional.of(order));
        when(orderRepository.save(any(CustomerOrder.class))).thenAnswer(invocation -> invocation.getArgument(0));

        CustomerOrder cancelled = orderService.cancelOrderByCustomer("J4U-2026-88123", "fan@jersey4u.in", false);

        assertEquals("CANCELLED", cancelled.getOrderStatus());
        assertEquals("REFUNDED", cancelled.getPaymentStatus());
        assertEquals(new BigDecimal("998.00"), cancelled.getRefundAmount());
        assertNotNull(cancelled.getRefundId());
        verify(emailService, times(1)).sendOrderCancellationRefundEmail(cancelled);
    }

    @Test
    @DisplayName("Should prevent customer cancellation after order is already SHIPPED")
    void testCancelOrderByCustomer_ThrowsWhenAlreadyShipped() {
        CustomerOrder order = new CustomerOrder();
        order.setOrderCode("J4U-2026-88124");
        order.setCustomerEmail("fan@jersey4u.in");
        order.setOrderStatus("SHIPPED");

        when(orderRepository.findByOrderCode("J4U-2026-88124")).thenReturn(Optional.of(order));

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> orderService.cancelOrderByCustomer("J4U-2026-88124", "fan@jersey4u.in", false)
        );

        assertTrue(ex.getMessage().contains("already been shipped"));
        verify(orderRepository, never()).save(any());
    }

    @Test
    @DisplayName("Should mark customerReceived and promote COD order to PAID when customer confirms delivery")
    void testConfirmOrderReceived_Success() {
        CustomerOrder order = new CustomerOrder();
        order.setOrderCode("J4U-2026-88125");
        order.setCustomerEmail("fan@jersey4u.in");
        order.setPaymentMethod("COD");
        order.setPaymentStatus("PENDING_COD");
        order.setOrderStatus("OUT_FOR_DELIVERY");

        when(orderRepository.findByOrderCode("J4U-2026-88125")).thenReturn(Optional.of(order));
        when(orderRepository.save(any(CustomerOrder.class))).thenAnswer(invocation -> invocation.getArgument(0));

        CustomerOrder received = orderService.confirmOrderReceived("J4U-2026-88125", "fan@jersey4u.in");

        assertTrue(received.isCustomerReceived());
        assertNotNull(received.getCustomerReceivedAt());
        assertEquals("DELIVERED", received.getOrderStatus());
        assertEquals("PAID", received.getPaymentStatus());
    }
}
