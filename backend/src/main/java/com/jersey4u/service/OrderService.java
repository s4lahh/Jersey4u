package com.jersey4u.service;

import com.jersey4u.dto.OrderItemRequest;
import com.jersey4u.dto.OrderRequest;
import com.jersey4u.dto.RazorpayOrderResponse;
import com.jersey4u.dto.RazorpayVerifyRequest;
import com.jersey4u.model.CustomerOrder;
import com.jersey4u.model.Jersey;
import com.jersey4u.model.OrderItem;
import com.jersey4u.repository.JerseyRepository;
import com.jersey4u.repository.OrderRepository;
import com.razorpay.Order;
import com.razorpay.RazorpayClient;
import com.razorpay.RazorpayException;
import com.razorpay.Refund;
import com.razorpay.Utils;
import org.json.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

@Service
public class OrderService {

    private static final Logger logger = LoggerFactory.getLogger(OrderService.class);
    private static final Set<String> CANCELLABLE_STATUSES = Set.of("AWAITING_PAYMENT", "CONFIRMED", "PROCESSING");
    private static final Set<String> RECEIVABLE_STATUSES = Set.of("SHIPPED", "OUT_FOR_DELIVERY", "DELIVERED");
    private static final BigDecimal FREE_SHIPPING_THRESHOLD = new BigDecimal("999.00");
    private static final BigDecimal FLAT_SHIPPING_FEE = new BigDecimal("99.00");

    private final OrderRepository orderRepository;
    private final JerseyRepository jerseyRepository;
    private final EmailService emailService;

    @Value("${razorpay.key-id:}")
    private String razorpayKeyId;

    @Value("${razorpay.key-secret:}")
    private String razorpayKeySecret;

    public OrderService(OrderRepository orderRepository, JerseyRepository jerseyRepository, EmailService emailService) {
        this.orderRepository = orderRepository;
        this.jerseyRepository = jerseyRepository;
        this.emailService = emailService;
    }

    /**
     * Direct order creation (used for Cash on Delivery / COD).
     * Recalculates verified prices from MySQL inside a transaction.
     */
    @Transactional
    public CustomerOrder placeOrder(OrderRequest request) {
        String normalizedMethod = hasText(request.getPaymentMethod())
                ? request.getPaymentMethod().trim().toUpperCase()
                : "COD";

        if (!"COD".equals(normalizedMethod)) {
            throw new IllegalArgumentException(
                    "Online payments must go through Razorpay order creation & signature verification.");
        }

        CustomerOrder order = buildVerifiedOrder(request, "COD", "PENDING_COD", "CONFIRMED");
        CustomerOrder saved = orderRepository.save(order);
        emailService.sendOrderConfirmationEmail(saved);
        return saved;
    }

    /**
     * Step 1 of Razorpay Flow: Recalculates INR total from MySQL, converts to paise,
     * creates an order on Razorpay's API, and stores a PENDING_PAYMENT order locally.
     */
    @Transactional
    public RazorpayOrderResponse createRazorpayOrder(OrderRequest request) {
        CustomerOrder order = buildVerifiedOrder(
                request, "RAZORPAY", "PENDING_PAYMENT", "AWAITING_PAYMENT");
        return createGatewayOrder(order);
    }

    /**
     * Creates or updates a Razorpay gateway order for an existing pending customer order.
     */
    @Transactional
    public RazorpayOrderResponse createRazorpayOrderForExisting(String orderCode) {
        CustomerOrder order = orderRepository.findByOrderCode(orderCode)
                .orElseThrow(() -> new IllegalArgumentException("Order not found: " + orderCode));

        if ("PAID".equalsIgnoreCase(order.getPaymentStatus())) {
            throw new IllegalArgumentException("This order is already marked as PAID.");
        }

        order.setPaymentMethod("RAZORPAY");
        return createGatewayOrder(order);
    }

    /**
     * Converts an unpaid pending order to Cash on Delivery (COD) and confirms it immediately.
     */
    @Transactional
    public CustomerOrder convertOrderToCod(String orderCode) {
        CustomerOrder order = orderRepository.findByOrderCode(orderCode)
                .orElseThrow(() -> new IllegalArgumentException("Order not found: " + orderCode));

        if ("PAID".equalsIgnoreCase(order.getPaymentStatus())) {
            throw new IllegalArgumentException("This order has already been paid online.");
        }

        if ("COD".equalsIgnoreCase(order.getPaymentMethod()) && "CONFIRMED".equalsIgnoreCase(order.getOrderStatus())) {
            return order;
        }

        order.setPaymentMethod("COD");
        order.setPaymentStatus("PENDING_COD");
        order.setOrderStatus("CONFIRMED");

        CustomerOrder saved = orderRepository.save(order);
        emailService.sendOrderConfirmationEmail(saved);
        return saved;
    }

    private RazorpayOrderResponse createGatewayOrder(CustomerOrder order) {
        if (!hasText(razorpayKeyId) || !hasText(razorpayKeySecret)
                || razorpayKeyId.contains("REPLACE_WITH")
                || razorpayKeySecret.contains("REPLACE_WITH")) {
            throw new IllegalStateException(
                    "Online payment gateway is currently unavailable. Please choose Cash on Delivery to complete your order.");
        }

        long amountInPaise = order.getTotalAmount()
                .multiply(new BigDecimal("100"))
                .longValueExact();

        try {
            RazorpayClient client = new RazorpayClient(razorpayKeyId.trim(), razorpayKeySecret.trim());
            JSONObject orderRequest = new JSONObject();
            orderRequest.put("amount", amountInPaise);
            orderRequest.put("currency", "INR");
            orderRequest.put("receipt", order.getOrderCode());
            orderRequest.put("payment_capture", 1);

            Order rzpOrder = client.orders.create(orderRequest);
            String rzpOrderId = rzpOrder.get("id");

            order.setRazorpayOrderId(rzpOrderId);
            orderRepository.save(order);

            return new RazorpayOrderResponse(
                    order.getOrderCode(),
                    rzpOrderId,
                    amountInPaise,
                    "INR",
                    razorpayKeyId.trim(),
                    order.getCustomerName(),
                    order.getCustomerPhone(),
                    order.getCustomerEmail()
            );
        } catch (RazorpayException ex) {
            throw new IllegalStateException("Online payment initiation failed: " + ex.getMessage(), ex);
        }
    }

    /**
     * Step 2 of Razorpay Flow: Verifies HMAC-SHA256 cryptographic signature using keySecret,
     * then marks the MySQL order PAID & CONFIRMED.
     */
    @Transactional
    public CustomerOrder verifyRazorpayPayment(RazorpayVerifyRequest verifyRequest) {
        if (verifyRequest == null
                || !hasText(verifyRequest.getRazorpayOrderId())
                || !hasText(verifyRequest.getRazorpayPaymentId())
                || !hasText(verifyRequest.getRazorpaySignature())) {
            throw new IllegalArgumentException("Incomplete Razorpay verification details.");
        }

        CustomerOrder order = orderRepository.findByRazorpayOrderId(verifyRequest.getRazorpayOrderId())
                .orElseThrow(() -> new IllegalArgumentException(
                        "Order not found for Razorpay order ID: " + verifyRequest.getRazorpayOrderId()));

        try {
            JSONObject options = new JSONObject();
            options.put("razorpay_order_id", verifyRequest.getRazorpayOrderId());
            options.put("razorpay_payment_id", verifyRequest.getRazorpayPaymentId());
            options.put("razorpay_signature", verifyRequest.getRazorpaySignature());

            boolean isValid = Utils.verifyPaymentSignature(options, razorpayKeySecret.trim());
            if (!isValid) {
                throw new IllegalArgumentException(
                        "Invalid Razorpay payment signature. Verification rejected.");
            }
        } catch (RazorpayException ex) {
            throw new IllegalArgumentException("Razorpay signature verification failed: " + ex.getMessage(), ex);
        }

        order.setPaymentStatus("PAID");
        order.setOrderStatus("CONFIRMED");
        order.setRazorpayPaymentId(verifyRequest.getRazorpayPaymentId());
        order.setRazorpaySignature(verifyRequest.getRazorpaySignature());

        CustomerOrder saved = orderRepository.save(order);
        emailService.sendOrderConfirmationEmail(saved);
        return saved;
    }

    private CustomerOrder buildVerifiedOrder(OrderRequest request, String paymentMethod,
                                             String paymentStatus, String orderStatus) {
        validateRequest(request);

        CustomerOrder order = new CustomerOrder();
        order.setOrderCode(generateOrderCode());
        order.setCustomerName(request.getCustomerName().trim());
        order.setCustomerPhone(request.getCustomerPhone().trim());
        order.setCustomerEmail(request.getCustomerEmail() != null ? request.getCustomerEmail().trim() : "");
        order.setShippingAddress(request.getShippingAddress().trim());
        order.setCity(request.getCity().trim());
        order.setPincode(request.getPincode().trim());
        order.setPaymentMethod(paymentMethod);
        order.setPaymentStatus(paymentStatus);
        order.setOrderStatus(orderStatus);
        order.setCreatedAt(LocalDateTime.now());

        BigDecimal subtotal = BigDecimal.ZERO;

        for (OrderItemRequest itemReq : request.getItems()) {
            if (itemReq.getJerseyId() == null) {
                throw new IllegalArgumentException("Each cart item must reference a valid jerseyId.");
            }
            int qty = (itemReq.getQuantity() != null && itemReq.getQuantity() > 0) ? itemReq.getQuantity() : 1;

            Jersey jersey = jerseyRepository.findById(itemReq.getJerseyId())
                    .orElseThrow(() -> new IllegalArgumentException(
                            "Jersey with ID " + itemReq.getJerseyId() + " was not found in the vault."));

            if (!jersey.isInStock()) {
                throw new IllegalArgumentException(jersey.getName() + " is currently sold out.");
            }

            BigDecimal unitPrice = calculateVerifiedUnitPrice(jersey.getPrice(), itemReq);
            BigDecimal lineTotal = unitPrice.multiply(BigDecimal.valueOf(qty));
            subtotal = subtotal.add(lineTotal);

            OrderItem orderItem = new OrderItem();
            orderItem.setJerseyId(jersey.getId());
            orderItem.setJerseyName(jersey.getName());
            orderItem.setTeam(jersey.getTeam());
            orderItem.setSize(hasText(itemReq.getSize()) ? itemReq.getSize().trim().toUpperCase() : "M");
            orderItem.setQuantity(qty);
            orderItem.setCustomName(hasText(itemReq.getCustomName()) ? itemReq.getCustomName().trim().toUpperCase() : "");
            orderItem.setCustomNumber(hasText(itemReq.getCustomNumber()) ? itemReq.getCustomNumber().trim() : "");
            orderItem.setFontFinish(hasText(itemReq.getFontFinish()) ? itemReq.getFontFinish().trim() : "standard");
            orderItem.setSleevePatch(hasText(itemReq.getSleevePatch()) ? itemReq.getSleevePatch().trim() : "none");
            orderItem.setUnitPrice(unitPrice);
            orderItem.setLineTotal(lineTotal);

            order.addItem(orderItem);
        }

        BigDecimal shippingFee = subtotal.compareTo(FREE_SHIPPING_THRESHOLD) >= 0
                ? BigDecimal.ZERO
                : FLAT_SHIPPING_FEE;
        BigDecimal totalAmount = subtotal.add(shippingFee);

        order.setSubtotalAmount(subtotal);
        order.setShippingFee(shippingFee);
        order.setTotalAmount(totalAmount);
        return order;
    }

    /**
     * Updates an order's fulfillment status (Admin capability) and notifies customer by email.
     */
    @Transactional
    public CustomerOrder updateOrderStatus(String orderCode, String newStatus) {
        if (!hasText(newStatus)) {
            throw new IllegalArgumentException("Status is required.");
        }
        CustomerOrder order = orderRepository.findByOrderCode(orderCode)
                .orElseThrow(() -> new IllegalArgumentException("Order not found: " + orderCode));

        String upperStatus = newStatus.trim().toUpperCase();
        order.setOrderStatus(upperStatus);

        if ("CANCELLED".equals(upperStatus)) {
            order.setCancelledAt(LocalDateTime.now());
            processOrderRefund(order);
        }

        CustomerOrder saved = orderRepository.save(order);

        if ("CANCELLED".equals(upperStatus)) {
            emailService.sendOrderCancellationRefundEmail(saved);
        } else {
            String digits = orderCode.replaceAll("\\D", "");
            String awbNumber = ("SHIPPED".equals(upperStatus) || "OUT_FOR_DELIVERY".equals(upperStatus))
                    ? "BD-IN-78" + (digits.isEmpty() ? "42026" : digits)
                    : null;
            emailService.sendOrderStatusUpdateEmail(saved, upperStatus, awbNumber);
        }

        return saved;
    }

    /**
     * Customer cancels an order before shipping, initiates full refund if already paid online,
     * and emails cancellation & refund details.
     */
    @Transactional
    public CustomerOrder cancelOrderByCustomer(String orderCode, String requesterEmail, boolean isAdmin) {
        CustomerOrder order = orderRepository.findByOrderCode(orderCode)
                .orElseThrow(() -> new IllegalArgumentException("Order not found: " + orderCode));

        if (!isAdmin) {
            if (!hasText(order.getCustomerEmail()) || !order.getCustomerEmail().equalsIgnoreCase(requesterEmail)) {
                throw new IllegalArgumentException("You are not authorized to cancel this order.");
            }
        }

        String currentStatus = hasText(order.getOrderStatus()) ? order.getOrderStatus().trim().toUpperCase() : "";
        if ("CANCELLED".equals(currentStatus)) {
            throw new IllegalArgumentException("This order has already been cancelled.");
        }
        if (!CANCELLABLE_STATUSES.contains(currentStatus)) {
            throw new IllegalArgumentException(
                    "Orders that have already been shipped or delivered cannot be cancelled.");
        }

        order.setOrderStatus("CANCELLED");
        order.setCancelledAt(LocalDateTime.now());
        processOrderRefund(order);

        CustomerOrder saved = orderRepository.save(order);
        emailService.sendOrderCancellationRefundEmail(saved);
        return saved;
    }

    /**
     * Customer confirms they received the delivered package so Admin sees confirmation live.
     */
    @Transactional
    public CustomerOrder confirmOrderReceived(String orderCode, String requesterEmail) {
        CustomerOrder order = orderRepository.findByOrderCode(orderCode)
                .orElseThrow(() -> new IllegalArgumentException("Order not found: " + orderCode));

        if (!hasText(order.getCustomerEmail()) || !order.getCustomerEmail().equalsIgnoreCase(requesterEmail)) {
            throw new IllegalArgumentException("You are not authorized to update this order.");
        }

        String currentStatus = hasText(order.getOrderStatus()) ? order.getOrderStatus().trim().toUpperCase() : "";
        if (!RECEIVABLE_STATUSES.contains(currentStatus)) {
            throw new IllegalArgumentException(
                    "You can mark an order as received only after it has been shipped.");
        }

        order.setCustomerReceived(true);
        order.setCustomerReceivedAt(LocalDateTime.now());
        order.setOrderStatus("DELIVERED");
        if ("COD".equalsIgnoreCase(order.getPaymentMethod()) && !"PAID".equalsIgnoreCase(order.getPaymentStatus())) {
            order.setPaymentStatus("PAID");
        }

        return orderRepository.save(order);
    }

    private void processOrderRefund(CustomerOrder order) {
        if ("PAID".equalsIgnoreCase(order.getPaymentStatus())) {
            BigDecimal refundAmt = order.getTotalAmount() != null ? order.getTotalAmount() : BigDecimal.ZERO;
            order.setRefundAmount(refundAmt);

            String refundReference = "REF-" + order.getOrderCode();
            if ("RAZORPAY".equalsIgnoreCase(order.getPaymentMethod())
                    && hasText(order.getRazorpayPaymentId())
                    && hasText(razorpayKeyId)
                    && hasText(razorpayKeySecret)) {
                try {
                    RazorpayClient client = new RazorpayClient(razorpayKeyId.trim(), razorpayKeySecret.trim());
                    long amountInPaise = refundAmt.multiply(new BigDecimal("100")).longValueExact();
                    JSONObject refundReq = new JSONObject();
                    refundReq.put("amount", amountInPaise);
                    Refund refund = client.payments.refund(order.getRazorpayPaymentId(), refundReq);
                    String gatewayRefundId = refund.get("id");
                    if (hasText(gatewayRefundId)) {
                        refundReference = gatewayRefundId;
                    }
                } catch (RazorpayException ex) {
                    logger.warn("Order {}: Razorpay refund API note ({}); recording refund status locally.",
                            order.getOrderCode(), ex.getMessage());
                }
            }

            order.setRefundId(refundReference);
            order.setPaymentStatus("REFUNDED");
        } else if (!"REFUNDED".equalsIgnoreCase(order.getPaymentStatus())) {
            order.setRefundAmount(BigDecimal.ZERO);
            order.setPaymentStatus("CANCELLED");
        }
    }

    private BigDecimal calculateVerifiedUnitPrice(BigDecimal basePrice, OrderItemRequest itemReq) {
        boolean hasPrinting = hasText(itemReq.getCustomName()) || hasText(itemReq.getCustomNumber());
        BigDecimal printFee = BigDecimal.ZERO;
        if (hasPrinting) {
            boolean isGoldFoil = "gold-foil".equalsIgnoreCase(itemReq.getFontFinish())
                    || "gold".equalsIgnoreCase(itemReq.getFontFinish());
            printFee = isGoldFoil ? new BigDecimal("249.00") : new BigDecimal("150.00");
        }

        BigDecimal patchFee = BigDecimal.ZERO;
        if ("ucl".equalsIgnoreCase(itemReq.getSleevePatch())) {
            patchFee = new BigDecimal("149.00");
        } else if ("league".equalsIgnoreCase(itemReq.getSleevePatch())) {
            patchFee = new BigDecimal("99.00");
        }

        return basePrice.add(printFee).add(patchFee);
    }

    private void validateRequest(OrderRequest request) {
        if (request == null || request.getItems() == null || request.getItems().isEmpty()) {
            throw new IllegalArgumentException("Your bag is empty. Add at least one jersey before checking out.");
        }
        if (!hasText(request.getCustomerName())) {
            throw new IllegalArgumentException("Full name is required for delivery.");
        }
        if (!hasText(request.getCustomerPhone()) || request.getCustomerPhone().trim().length() < 10) {
            throw new IllegalArgumentException("Please provide a valid 10-digit mobile number.");
        }
        if (!hasText(request.getShippingAddress())) {
            throw new IllegalArgumentException("Street shipping address is required.");
        }
        if (!hasText(request.getCity())) {
            throw new IllegalArgumentException("City is required.");
        }
        if (!hasText(request.getPincode()) || !request.getPincode().trim().matches("\\d{6}")) {
            throw new IllegalArgumentException("Please enter a valid 6-digit Indian PIN code.");
        }
    }

    private boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private String generateOrderCode() {
        int randomNum = ThreadLocalRandom.current().nextInt(10000, 99999);
        return "J4U-" + LocalDateTime.now().getYear() + "-" + randomNum;
    }
}
