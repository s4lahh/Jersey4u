package com.jersey4u.service;

import com.jersey4u.model.CustomerOrder;
import com.jersey4u.model.OrderItem;
import jakarta.mail.internet.MimeMessage;
import org.json.JSONArray;
import org.json.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * Transactional Email Dispatch Service.
 *
 * Priority order:
 * 1. Brevo HTTPS API (port 443 — works on Render free tier where SMTP ports are blocked)
 * 2. Resend HTTPS API (port 443)
 * 3. Spring JavaMailSender SMTP (for local development or paid hosting)
 */
@Service
public class EmailService {

    private static final Logger logger = LoggerFactory.getLogger(EmailService.class);

    private final JavaMailSender mailSender;
    private final HttpClient httpClient;

    @Value("${email.brevo.api-key:}")
    private String brevoApiKey;

    @Value("${email.resend.api-key:}")
    private String resendApiKey;

    @Value("${email.from:}")
    private String configuredFromEmail;

    @Value("${email.from-name:Jersey4U Store}")
    private String configuredFromName;

    @Value("${spring.mail.username:}")
    private String smtpUsername;

    @Autowired
    public EmailService(@Autowired(required = false) JavaMailSender mailSender) {
        this.mailSender = mailSender;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    public boolean isEmailDeliveryConfigured() {
        return hasText(brevoApiKey)
                || hasText(resendApiKey)
                || (mailSender != null && hasText(smtpUsername));
    }

    /**
     * Synchronous OTP email dispatch for account registration verification.
     */
    public boolean sendRegistrationOtpEmail(String toEmail, String customerName, String otpCode) {
        if (!hasText(toEmail) || !toEmail.contains("@")) {
            return false;
        }
        String safeName = hasText(customerName) ? customerName.trim() : "Football Fan";
        String subject = otpCode + " is your Jersey4U verification code";
        String htmlBody = buildOtpVerificationHtml(safeName, otpCode);
        return dispatchEmail(toEmail.trim(), subject, htmlBody, "OTP-" + toEmail.trim(), "REGISTRATION_OTP");
    }

    /**
     * Synchronous OTP email dispatch for forgotten password reset verification.
     */
    public boolean sendPasswordResetOtpEmail(String toEmail, String customerName, String otpCode) {
        if (!hasText(toEmail) || !toEmail.contains("@")) {
            return false;
        }
        String safeName = hasText(customerName) ? customerName.trim() : "Football Fan";
        String subject = otpCode + " is your Jersey4U password reset code";
        String htmlBody = buildPasswordResetOtpHtml(safeName, otpCode);
        return dispatchEmail(toEmail.trim(), subject, htmlBody, "RESET-" + toEmail.trim(), "PASSWORD_RESET_OTP");
    }

    /**
     * Sends an HTML order confirmation receipt asynchronously (works for both Razorpay Paid and COD).
     */
    @Async
    public void sendOrderConfirmationEmail(CustomerOrder order) {
        try {
            if (order == null || !hasText(order.getCustomerEmail()) || !order.getCustomerEmail().contains("@")) {
                logger.info("Order {}: No valid recipient email provided, skipping confirmation email.",
                        order != null ? order.getOrderCode() : "UNKNOWN");
                return;
            }
            String recipient = order.getCustomerEmail().trim();
            String subject = "⚽ Order Confirmed: " + order.getOrderCode() + " — Jersey4U";
            String htmlBody = buildOrderConfirmationHtml(order);
            dispatchEmail(recipient, subject, htmlBody, order.getOrderCode(), "ORDER_CONFIRMATION");
        } catch (Exception ex) {
            logger.error("Failed to prepare order confirmation email for {}: {}",
                    order != null ? order.getOrderCode() : "UNKNOWN", ex.getMessage());
        }
    }

    /**
     * Sends an HTML order status update email asynchronously whenever Admin updates order status.
     */
    @Async
    public void sendOrderStatusUpdateEmail(CustomerOrder order, String newStatus, String awbNumber) {
        try {
            if (order == null || !hasText(order.getCustomerEmail()) || !order.getCustomerEmail().contains("@")) {
                return;
            }
            String recipient = order.getCustomerEmail().trim();
            String normalizedStatus = hasText(newStatus) ? newStatus.trim().toUpperCase() : "UPDATED";
            String subject = buildStatusSubject(order.getOrderCode(), normalizedStatus);
            String htmlBody = buildStatusUpdateHtml(order, normalizedStatus, awbNumber);
            dispatchEmail(recipient, subject, htmlBody, order.getOrderCode(), "STATUS_" + normalizedStatus);
        } catch (Exception ex) {
            logger.error("Failed to prepare status update email for {}: {}",
                    order != null ? order.getOrderCode() : "UNKNOWN", ex.getMessage());
        }
    }

    /**
     * Sends an HTML cancellation & refund confirmation email asynchronously.
     */
    @Async
    public void sendOrderCancellationRefundEmail(CustomerOrder order) {
        try {
            if (order == null || !hasText(order.getCustomerEmail()) || !order.getCustomerEmail().contains("@")) {
                return;
            }
            String recipient = order.getCustomerEmail().trim();
            boolean hasRefund = order.getRefundAmount() != null && order.getRefundAmount().compareTo(BigDecimal.ZERO) > 0;
            String subject = hasRefund
                    ? "💸 Order Cancelled & ₹" + order.getRefundAmount() + " Refund Initiated: " + order.getOrderCode()
                    : "❌ Order Cancelled: " + order.getOrderCode() + " — Jersey4U";
            String htmlBody = buildCancellationRefundHtml(order);
            dispatchEmail(recipient, subject, htmlBody, order.getOrderCode(), "ORDER_CANCELLED_REFUND");
        } catch (Exception ex) {
            logger.error("Failed to prepare cancellation/refund email for {}: {}",
                    order != null ? order.getOrderCode() : "UNKNOWN", ex.getMessage());
        }
    }

    private boolean dispatchEmail(String to, String subject, String htmlContent, String refCode, String type) {
        String senderEmail = resolveSenderEmail();

        if (hasText(brevoApiKey)) {
            if (sendViaBrevo(senderEmail, to, subject, htmlContent, refCode, type)) {
                return true;
            }
        }

        if (hasText(resendApiKey)) {
            if (sendViaResend(senderEmail, to, subject, htmlContent, refCode, type)) {
                return true;
            }
        }

        if (mailSender != null && hasText(smtpUsername)) {
            if (sendViaSmtp(to, subject, htmlContent, refCode, type)) {
                return true;
            }
        }

        logger.warn("========================================================================");
        logger.warn("[EMAIL SERVICE — NOT SENT] No active email provider succeeded.");
        logger.warn("TYPE: {} | REF: {} | TO: {} | SUBJECT: {}", type, refCode, to, subject);
        logger.warn("Configure BREVO_API_KEY + MAIL_FROM (recommended for Render free tier) or SMTP.");
        logger.warn("========================================================================");
        return false;
    }

    private boolean sendViaBrevo(String fromEmail, String to, String subject, String htmlContent, String refCode, String type) {
        if (!hasText(fromEmail)) {
            logger.error("Brevo API configured but MAIL_FROM is missing; cannot send {}.", type);
            return false;
        }
        try {
            JSONObject payload = new JSONObject();
            payload.put("sender", new JSONObject()
                    .put("name", configuredFromName)
                    .put("email", fromEmail));
            payload.put("to", new JSONArray().put(new JSONObject().put("email", to)));
            payload.put("subject", subject);
            payload.put("htmlContent", htmlContent);

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("https://api.brevo.com/v3/smtp/email"))
                    .timeout(Duration.ofSeconds(15))
                    .header("accept", "application/json")
                    .header("content-type", "application/json")
                    .header("api-key", brevoApiKey.trim())
                    .POST(HttpRequest.BodyPublishers.ofString(payload.toString()))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                logger.info("Ref {}: Dispatched {} email via Brevo to {}", refCode, type, to);
                return true;
            }
            logger.error("Ref {}: Brevo failed ({}): {}", refCode, response.statusCode(), response.body());
            return false;
        } catch (Exception ex) {
            logger.error("Ref {}: Brevo exception for {}: {}", refCode, to, ex.getMessage());
            return false;
        }
    }

    private boolean sendViaResend(String fromEmail, String to, String subject, String htmlContent, String refCode, String type) {
        String effectiveFrom = hasText(fromEmail) ? configuredFromName + " <" + fromEmail + ">" : configuredFromName + " <onboarding@resend.dev>";
        try {
            JSONObject payload = new JSONObject();
            payload.put("from", effectiveFrom);
            payload.put("to", new JSONArray().put(to));
            payload.put("subject", subject);
            payload.put("html", htmlContent);

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("https://api.resend.com/emails"))
                    .timeout(Duration.ofSeconds(15))
                    .header("Authorization", "Bearer " + resendApiKey.trim())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(payload.toString()))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                logger.info("Ref {}: Dispatched {} email via Resend to {}", refCode, type, to);
                return true;
            }
            logger.error("Ref {}: Resend failed ({}): {}", refCode, response.statusCode(), response.body());
            return false;
        } catch (Exception ex) {
            logger.error("Ref {}: Resend exception for {}: {}", refCode, to, ex.getMessage());
            return false;
        }
    }

    private boolean sendViaSmtp(String to, String subject, String htmlContent, String refCode, String type) {
        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
            helper.setFrom(smtpUsername.trim(), configuredFromName);
            helper.setTo(to);
            helper.setSubject(subject);
            helper.setText(htmlContent, true);
            mailSender.send(message);
            logger.info("Ref {}: Dispatched {} email via SMTP to {}", refCode, type, to);
            return true;
        } catch (Exception ex) {
            logger.error("Ref {}: SMTP failed for {}: {}", refCode, to, ex.getMessage());
            return false;
        }
    }

    private String resolveSenderEmail() {
        if (hasText(configuredFromEmail)) return configuredFromEmail.trim();
        if (hasText(smtpUsername)) return smtpUsername.trim();
        return "";
    }

    private String buildOtpVerificationHtml(String name, String otpCode) {
        return """
        <!DOCTYPE html>
        <html>
        <body style='font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif;margin:0;padding:24px;background-color:#f8fafc;color:#0f172a;'>
          <div style='max-width:520px;margin:0 auto;background:#ffffff;border-radius:12px;overflow:hidden;border:1px solid #e2e8f0;box-shadow:0 4px 12px rgba(0,0,0,0.05);'>
            <div style='background:#0f172a;color:#ffffff;padding:24px;text-align:center;'>
              <h1 style='margin:0;font-size:22px;letter-spacing:1px;'>JERSEY4U</h1>
              <p style='margin:6px 0 0;font-size:12px;color:#94a3b8;letter-spacing:2px;text-transform:uppercase;'>Account Email Verification</p>
            </div>
            <div style='padding:28px;text-align:center;'>
              <h2 style='margin-top:0;font-size:18px;'>Hi %s, verify your email</h2>
              <p style='color:#475569;font-size:14px;line-height:1.5;'>
                Enter the 6-digit verification code below to complete creating your Jersey4U account. This code expires in <strong>10 minutes</strong>.
              </p>
              <div style='margin:24px auto;display:inline-block;background:#f1f5f9;border:2px dashed #2563eb;border-radius:10px;padding:14px 28px;font-family:monospace;font-size:30px;font-weight:900;letter-spacing:8px;color:#0f172a;'>
                %s
              </div>
              <p style='color:#64748b;font-size:12px;margin-top:16px;'>
                If you didn&apos;t request this code, you can safely ignore this email.
              </p>
            </div>
          </div>
        </body>
        </html>
        """.formatted(escapeHtml(name), escapeHtml(otpCode));
    }

    private String buildPasswordResetOtpHtml(String name, String otpCode) {
        return """
        <!DOCTYPE html>
        <html>
        <body style='font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif;margin:0;padding:24px;background-color:#f8fafc;color:#0f172a;'>
          <div style='max-width:520px;margin:0 auto;background:#ffffff;border-radius:12px;overflow:hidden;border:1px solid #e2e8f0;box-shadow:0 4px 12px rgba(0,0,0,0.05);'>
            <div style='background:#0f172a;color:#ffffff;padding:24px;text-align:center;'>
              <h1 style='margin:0;font-size:22px;letter-spacing:1px;'>JERSEY4U</h1>
              <p style='margin:6px 0 0;font-size:12px;color:#94a3b8;letter-spacing:2px;text-transform:uppercase;'>Password Reset Verification</p>
            </div>
            <div style='padding:28px;text-align:center;'>
              <h2 style='margin-top:0;font-size:18px;'>Hi %s, reset your password</h2>
              <p style='color:#475569;font-size:14px;line-height:1.5;'>
                Use the 6-digit verification code below to set a new password for your Jersey4U account. This code expires in <strong>10 minutes</strong>.
              </p>
              <div style='margin:24px auto;display:inline-block;background:#f1f5f9;border:2px dashed #2563eb;border-radius:10px;padding:14px 28px;font-family:monospace;font-size:30px;font-weight:900;letter-spacing:8px;color:#0f172a;'>
                %s
              </div>
              <p style='color:#64748b;font-size:12px;margin-top:16px;'>
                If you didn&apos;t request a password reset, you can safely ignore this email and your password will remain unchanged.
              </p>
            </div>
          </div>
        </body>
        </html>
        """.formatted(escapeHtml(name), escapeHtml(otpCode));
    }

    private String buildOrderConfirmationHtml(CustomerOrder order) {
        StringBuilder itemsRows = new StringBuilder();
        if (order.getItems() != null) {
            for (OrderItem item : order.getItems()) {
                String printingNotes = "";
                if (hasText(item.getCustomName()) || hasText(item.getCustomNumber())) {
                    printingNotes += "<br><span style='font-size:12px;color:#2563eb;'>Flocking: "
                            + escapeHtml(item.getCustomName()) + " #" + escapeHtml(item.getCustomNumber())
                            + " (" + escapeHtml(item.getFontFinish()) + ")</span>";
                }
                if (hasText(item.getSleevePatch()) && !"none".equalsIgnoreCase(item.getSleevePatch())) {
                    printingNotes += "<br><span style='font-size:12px;color:#d97706;'>Patch: "
                            + escapeHtml(item.getSleevePatch().toUpperCase()) + "</span>";
                }

                itemsRows.append("<tr>")
                        .append("<td style='padding:12px;border-bottom:1px solid #e2e8f0;'>")
                        .append("<strong>").append(escapeHtml(item.getJerseyName())).append("</strong>")
                        .append("<br><span style='font-size:12px;color:#64748b;'>Size: ").append(escapeHtml(item.getSize()))
                        .append(" • Qty: ").append(item.getQuantity()).append("</span>")
                        .append(printingNotes)
                        .append("</td>")
                        .append("<td style='padding:12px;border-bottom:1px solid #e2e8f0;text-align:right;'>")
                        .append("₹").append(item.getLineTotal() != null ? item.getLineTotal() : item.getUnitPrice())
                        .append("</td>")
                        .append("</tr>");
            }
        }

        String paymentNote = "COD".equalsIgnoreCase(order.getPaymentMethod())
                ? "Cash on Delivery (Pay ₹" + order.getTotalAmount() + " at doorstep)"
                : "Paid Online (" + escapeHtml(order.getPaymentStatus()) + ")";

        return """
        <!DOCTYPE html>
        <html>
        <head><meta charset='UTF-8'></head>
        <body style='font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif;margin:0;padding:24px;background-color:#f8fafc;color:#0f172a;'>
          <div style='max-width:600px;margin:0 auto;background:#ffffff;border-radius:12px;overflow:hidden;border:1px solid #e2e8f0;box-shadow:0 4px 12px rgba(0,0,0,0.05);'>
            <div style='background:#0f172a;color:#ffffff;padding:24px;text-align:center;'>
              <h1 style='margin:0;font-size:24px;letter-spacing:1px;'>JERSEY4U</h1>
              <p style='margin:6px 0 0;font-size:13px;color:#94a3b8;letter-spacing:2px;text-transform:uppercase;'>Official Matchday Merchandise</p>
            </div>
            <div style='padding:28px;'>
              <h2 style='margin-top:0;font-size:18px;'>Hi %s, your order is confirmed! 🏆</h2>
              <p style='color:#475569;font-size:14px;line-height:1.5;'>
                Thank you for shopping with Jersey4U. Your order has been confirmed and our team is preparing your kit for dispatch.
              </p>

              <div style='background:#f1f5f9;padding:12px 16px;border-radius:8px;margin:20px 0;'>
                <span style='font-size:12px;color:#64748b;text-transform:uppercase;'>Order Reference:</span>
                <span style='display:block;font-size:18px;font-weight:800;color:#0f172a;margin-top:2px;'>%s</span>
                <span style='font-size:12px;color:#16a34a;font-weight:700;'>%s</span>
              </div>

              <h3 style='font-size:14px;text-transform:uppercase;color:#64748b;letter-spacing:1px;margin-bottom:8px;'>Order Summary</h3>
              <table style='width:100%%;border-collapse:collapse;'>
                %s
              </table>

              <div style='margin-top:16px;padding-top:16px;border-top:2px solid #e2e8f0;'>
                <div style='margin-bottom:6px;font-size:14px;color:#475569;'>
                  <span>Subtotal:</span>
                  <span style='float:right;'>₹%s</span>
                </div>
                <div style='margin-bottom:6px;font-size:14px;color:#475569;'>
                  <span>Delivery Fee:</span>
                  <span style='float:right;'>%s</span>
                </div>
                <div style='font-size:18px;font-weight:800;color:#0f172a;margin-top:12px;padding-top:12px;border-top:1px dashed #cbd5e1;'>
                  <span>Total Amount:</span>
                  <span style='float:right;'>₹%s</span>
                </div>
              </div>

              <div style='margin-top:28px;background:#f8fafc;padding:16px;border-radius:8px;border:1px solid #e2e8f0;'>
                <h4 style='margin:0 0 6px;font-size:13px;text-transform:uppercase;color:#64748b;'>Delivering To</h4>
                <p style='margin:0;font-size:14px;color:#334155;'>
                  %s<br>
                  %s, PIN: %s<br>
                  Phone: %s
                </p>
              </div>
            </div>
            <div style='background:#f8fafc;padding:16px;text-align:center;font-size:12px;color:#94a3b8;border-top:1px solid #e2e8f0;'>
              Jersey4U India • 100%% Embroidered Badges • Official Season Merchandise
            </div>
          </div>
        </body>
        </html>
        """.formatted(
                escapeHtml(order.getCustomerName()),
                escapeHtml(order.getOrderCode()),
                paymentNote,
                itemsRows.toString(),
                order.getSubtotalAmount(),
                order.getShippingFee().compareTo(BigDecimal.ZERO) == 0 ? "FREE" : "₹" + order.getShippingFee(),
                order.getTotalAmount(),
                escapeHtml(order.getShippingAddress()),
                escapeHtml(order.getCity()),
                escapeHtml(order.getPincode()),
                escapeHtml(order.getCustomerPhone())
        );
    }

    private String buildStatusSubject(String orderCode, String status) {
        return switch (status) {
            case "CONFIRMED" -> "✅ Order Confirmed: " + orderCode + " — Jersey4U";
            case "PROCESSING" -> "⚙️ Preparing Your Kit: Order " + orderCode + " — Jersey4U";
            case "SHIPPED" -> "🚚 Order Shipped! Tracking Available for " + orderCode;
            case "OUT_FOR_DELIVERY" -> "📦 Out for Delivery Today: Order " + orderCode;
            case "DELIVERED" -> "🎉 Order Delivered: " + orderCode + " — Jersey4U";
            case "CANCELLED" -> "❌ Order Cancelled: " + orderCode + " — Jersey4U";
            default -> "🔔 Order Update (" + status + "): " + orderCode + " — Jersey4U";
        };
    }

    private String buildStatusUpdateHtml(CustomerOrder order, String status, String awbNumber) {
        String headline;
        String detail;
        String headerBg = "#1e3a8a";

        switch (status) {
            case "CONFIRMED" -> {
                headline = "Your order is confirmed!";
                detail = "Your order has been verified and queued for preparation.";
                headerBg = "#0f172a";
            }
            case "PROCESSING" -> {
                headline = "Flocking & Quality Inspection in progress";
                detail = "Our specialists are applying badges, inspecting stitching, and packing your kit.";
                headerBg = "#1d4ed8";
            }
            case "SHIPPED" -> {
                headline = "Your package has been shipped! 🚚";
                detail = "Your kit has been handed over to BlueDart Express and is on its way to " + escapeHtml(order.getCity()) + ".";
                headerBg = "#1e3a8a";
            }
            case "OUT_FOR_DELIVERY" -> {
                headline = "Out for delivery today! 📦";
                detail = "Our courier partner is out for delivery to your address in " + escapeHtml(order.getCity()) + ". Please keep your phone handy.";
                headerBg = "#047857";
            }
            case "DELIVERED" -> {
                headline = "Delivered! Enjoy your new kit 🎉";
                detail = "Your order has been marked as delivered. You can confirm receipt anytime in My Matchday Orders.";
                headerBg = "#15803d";
            }
            case "CANCELLED" -> {
                headline = "Your order has been cancelled";
                detail = "PAID".equalsIgnoreCase(order.getPaymentStatus()) || "REFUNDED".equalsIgnoreCase(order.getPaymentStatus())
                        ? "Any paid amount of ₹" + order.getTotalAmount() + " will be refunded to your original payment method within 3–5 business days."
                        : "This order was cancelled before dispatch and no online charge applies.";
                headerBg = "#991b1b";
            }
            default -> {
                headline = "Order Status Updated: " + escapeHtml(status);
                detail = "Check your My Matchday Orders tab for live updates.";
            }
        }

        String trackingSection = hasText(awbNumber)
                ? """
                  <div style='background:#eff6ff;padding:16px;border-radius:8px;border:1px solid #bfdbfe;margin:20px 0;'>
                    <div style='margin-bottom:8px;'>
                      <span style='font-size:12px;color:#1e40af;font-weight:700;'>COURIER PARTNER:</span>
                      <span style='display:block;font-size:15px;font-weight:800;color:#1e3a8a;'>BlueDart Express</span>
                    </div>
                    <div>
                      <span style='font-size:12px;color:#1e40af;font-weight:700;'>AWB / TRACKING NO:</span>
                      <span style='display:block;font-size:17px;font-family:monospace;font-weight:800;color:#0f172a;'>%s</span>
                    </div>
                  </div>
                  """.formatted(escapeHtml(awbNumber))
                : "";

        return """
        <!DOCTYPE html>
        <html>
        <body style='font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif;margin:0;padding:24px;background-color:#f8fafc;color:#0f172a;'>
          <div style='max-width:600px;margin:0 auto;background:#ffffff;border-radius:12px;overflow:hidden;border:1px solid #e2e8f0;'>
            <div style='background:%s;color:#ffffff;padding:24px;text-align:center;'>
              <h1 style='margin:0;font-size:24px;'>JERSEY4U</h1>
              <p style='margin:6px 0 0;font-size:13px;color:#e2e8f0;'>Order Status Update • %s</p>
            </div>
            <div style='padding:28px;'>
              <h2 style='margin-top:0;font-size:18px;'>Hi %s, %s</h2>
              <p style='color:#475569;font-size:14px;line-height:1.5;'>%s</p>
              <div style='background:#f1f5f9;padding:12px 16px;border-radius:8px;margin:16px 0;'>
                <span style='font-size:12px;color:#64748b;'>ORDER REFERENCE:</span>
                <span style='display:block;font-size:16px;font-weight:800;color:#0f172a;'>%s</span>
                <span style='font-size:12px;color:#2563eb;font-weight:700;'>Current Status: %s</span>
              </div>
              %s
              <p style='font-size:13px;color:#64748b;'>
                You can view full order details and live progress anytime in <strong>My Matchday Orders</strong>.
              </p>
            </div>
          </div>
        </body>
        </html>
        """.formatted(
                headerBg,
                escapeHtml(status),
                escapeHtml(order.getCustomerName()),
                headline,
                detail,
                escapeHtml(order.getOrderCode()),
                escapeHtml(status),
                trackingSection
        );
    }

    private String buildCancellationRefundHtml(CustomerOrder order) {
        boolean hasRefund = order.getRefundAmount() != null && order.getRefundAmount().compareTo(BigDecimal.ZERO) > 0;
        String refundBox = hasRefund
                ? """
                  <div style='background:#ecfdf5;padding:16px;border-radius:8px;border:1px solid #a7f3d0;margin:20px 0;'>
                    <span style='font-size:12px;color:#065f46;font-weight:700;text-transform:uppercase;'>Refund Initiated</span>
                    <div style='font-size:24px;font-weight:900;color:#047857;margin:4px 0;'>₹%s</div>
                    <div style='font-size:13px;color:#065f46;'>Refund Reference: <strong>%s</strong></div>
                    <div style='font-size:12px;color:#047857;margin-top:6px;'>
                      The refunded amount of ₹%s has been initiated back to your original payment method and typically reflects within 3–5 business days.
                    </div>
                  </div>
                  """.formatted(
                        order.getRefundAmount(),
                        hasText(order.getRefundId()) ? escapeHtml(order.getRefundId()) : "REF-" + escapeHtml(order.getOrderCode()),
                        order.getRefundAmount()
                )
                : """
                  <div style='background:#f1f5f9;padding:16px;border-radius:8px;border:1px solid #cbd5e1;margin:20px 0;'>
                    <span style='font-size:12px;color:#475569;font-weight:700;text-transform:uppercase;'>No Charge Applied</span>
                    <div style='font-size:14px;color:#334155;margin-top:4px;'>
                      Since this order (%s) was not paid online, no amount was deducted and no refund is needed.
                    </div>
                  </div>
                  """.formatted(escapeHtml(order.getPaymentMethod()));

        return """
        <!DOCTYPE html>
        <html>
        <body style='font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif;margin:0;padding:24px;background-color:#f8fafc;color:#0f172a;'>
          <div style='max-width:600px;margin:0 auto;background:#ffffff;border-radius:12px;overflow:hidden;border:1px solid #e2e8f0;'>
            <div style='background:#991b1b;color:#ffffff;padding:24px;text-align:center;'>
              <h1 style='margin:0;font-size:24px;'>JERSEY4U</h1>
              <p style='margin:6px 0 0;font-size:13px;color:#fecaca;'>Order Cancellation &amp; Refund Summary</p>
            </div>
            <div style='padding:28px;'>
              <h2 style='margin-top:0;font-size:18px;'>Hi %s, your order %s is cancelled</h2>
              <p style='color:#475569;font-size:14px;line-height:1.5;'>
                As requested, we cancelled your order before dispatch.
              </p>
              %s
              <p style='font-size:13px;color:#64748b;'>
                Order Total: <strong>₹%s</strong> • Status: <strong>CANCELLED</strong>
              </p>
            </div>
          </div>
        </body>
        </html>
        """.formatted(
                escapeHtml(order.getCustomerName()),
                escapeHtml(order.getOrderCode()),
                refundBox,
                order.getTotalAmount()
        );
    }

    private boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private String escapeHtml(String value) {
        if (value == null) return "";
        return value
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }
}
