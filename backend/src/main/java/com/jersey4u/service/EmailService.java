package com.jersey4u.service;

import com.jersey4u.model.CustomerOrder;
import com.jersey4u.model.OrderItem;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.text.NumberFormat;
import java.util.Locale;

/**
 * Asynchronous Email Dispatch Service.
 *
 * Runs on a background thread pool (@Async) so customer checkout and admin
 * operations return immediately in milliseconds without waiting for SMTP handshakes.
 *
 * If SMTP credentials are not yet configured in application-local.properties,
 * it safely logs the formatted receipt to console without throwing errors.
 */
@Service
public class EmailService {

    private static final Logger logger = LoggerFactory.getLogger(EmailService.class);

    private final JavaMailSender mailSender;

    @Value("${spring.mail.username:}")
    private String fromEmail;

    @Autowired
    public EmailService(@Autowired(required = false) JavaMailSender mailSender) {
        this.mailSender = mailSender;
    }

    /**
     * Sends an HTML order invoice and confirmation receipt asynchronously.
     */
    @Async
    public void sendOrderConfirmationEmail(CustomerOrder order) {
        if (order == null || order.getCustomerEmail() == null || !order.getCustomerEmail().contains("@")) {
            logger.info("Order {}: No valid recipient email provided, skipping email dispatch.", 
                    order != null ? order.getOrderCode() : "UNKNOWN");
            return;
        }

        String recipient = order.getCustomerEmail().trim();
        String subject = "⚽ Order Confirmed: " + order.getOrderCode() + " — The Football Vault";
        String htmlBody = buildOrderConfirmationHtml(order);

        dispatchEmail(recipient, subject, htmlBody, order.getOrderCode(), "ORDER_CONFIRMATION");
    }

    /**
     * Sends an HTML shipping and courier tracking notification asynchronously.
     */
    @Async
    public void sendShippingUpdateEmail(CustomerOrder order, String awbNumber) {
        if (order == null || order.getCustomerEmail() == null || !order.getCustomerEmail().contains("@")) {
            return;
        }

        String recipient = order.getCustomerEmail().trim();
        String subject = "🚚 Your Vault Jersey is On The Way! Order " + order.getOrderCode();
        String htmlBody = buildShippingUpdateHtml(order, awbNumber);

        dispatchEmail(recipient, subject, htmlBody, order.getOrderCode(), "SHIPPING_UPDATE");
    }

    private void dispatchEmail(String to, String subject, String htmlContent, String orderCode, String type) {
        // If SMTP sender is missing or no sender username configured, perform mock dispatch
        if (mailSender == null || fromEmail == null || fromEmail.trim().isEmpty()) {
            logger.info("========================================================================");
            logger.info("[EMAIL SERVICE — MOCK DISPATCH] (No SMTP credentials configured)");
            logger.info("TYPE:    {}", type);
            logger.info("TO:      {}", to);
            logger.info("SUBJECT: {}", subject);
            logger.info("ORDER:   {}", orderCode);
            logger.info("NOTE:    Add spring.mail.username & spring.mail.password in application-local.properties for real SMTP delivery.");
            logger.info("========================================================================");
            return;
        }

        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");

            helper.setFrom(fromEmail.trim(), "Jersey4U Vault");
            helper.setTo(to);
            helper.setSubject(subject);
            helper.setText(htmlContent, true); // true = HTML

            mailSender.send(message);
            logger.info("Order {}: Successfully dispatched {} email to {}", orderCode, type, to);
        } catch (Exception ex) {
            logger.error("Order {}: Failed to dispatch {} email to {}: {}", orderCode, type, to, ex.getMessage());
            // Intentionally not rethrowing: email errors must never break database order state
        }
    }

    private String buildOrderConfirmationHtml(CustomerOrder order) {
        NumberFormat currency = NumberFormat.getCurrencyInstance(new Locale("en", "IN"));

        StringBuilder itemsRows = new StringBuilder();
        if (order.getItems() != null) {
            for (OrderItem item : order.getItems()) {
                String printingNotes = "";
                if (item.getCustomName() != null && !item.getCustomName().isEmpty()) {
                    printingNotes += "<br><span style='font-size:12px;color:#2563eb;'>Flocking: " 
                            + item.getCustomName() + " #" + (item.getCustomNumber() != null ? item.getCustomNumber() : "") 
                            + " (" + item.getFontFinish() + ")</span>";
                }
                if (item.getSleevePatch() != null && !"none".equalsIgnoreCase(item.getSleevePatch())) {
                    printingNotes += "<br><span style='font-size:12px;color:#d97706;'>Patch: " 
                            + item.getSleevePatch().toUpperCase() + "</span>";
                }

                itemsRows.append("<tr>")
                        .append("<td style='padding:12px;border-bottom:1px solid #e2e8f0;'>")
                        .append("<strong>").append(item.getJerseyName()).append("</strong>")
                        .append("<br><span style='font-size:12px;color:#64748b;'>Size: ").append(item.getSize())
                        .append(" • Qty: ").append(item.getQuantity()).append("</span>")
                        .append(printingNotes)
                        .append("</td>")
                        .append("<td style='padding:12px;border-bottom:1px solid #e2e8f0;text-align:right;'>")
                        .append("₹").append(item.getLineTotal() != null ? item.getLineTotal() : item.getUnitPrice())
                        .append("</td>")
                        .append("</tr>");
            }
        }

        return """
        <!DOCTYPE html>
        <html>
        <head><meta charset='UTF-8'></head>
        <body style='font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif;margin:0;padding:24px;background-color:#f8fafc;color:#0f172a;'>
          <div style='max-width:600px;margin:0 auto;background:#ffffff;border-radius:12px;overflow:hidden;border:1px solid #e2e8f0;box-shadow:0 4px 12px rgba(0,0,0,0.05);'>
            <div style='background:#0f172a;color:#ffffff;padding:24px;text-align:center;'>
              <h1 style='margin:0;font-size:24px;letter-spacing:1px;'>JERSEY4U</h1>
              <p style='margin:6px 0 0;font-size:13px;color:#94a3b8;letter-spacing:2px;text-transform:uppercase;'>The Football Vault — Matchday Merchandise</p>
            </div>
            <div style='padding:28px;'>
              <h2 style='margin-top:0;font-size:18px;'>Hi %s, your order is confirmed! 🏆</h2>
              <p style='color:#475569;font-size:14px;line-height:1.5;'>
                Thank you for your order. We have verified your matchday selection in our MySQL vault.
                Our flocking specialists are preparing your kit for dispatch.
              </p>
              
              <div style='background:#f1f5f9;padding:12px 16px;border-radius:8px;margin:20px 0;'>
                <span style='font-size:12px;color:#64748b;text-transform:uppercase;'>Order Reference:</span>
                <span style='display:block;font-size:18px;font-weight:800;color:#0f172a;margin-top:2px;'>%s</span>
                <span style='font-size:12px;color:#16a34a;font-weight:700;'>Payment Method: %s (%s)</span>
              </div>

              <h3 style='font-size:14px;text-transform:uppercase;color:#64748b;letter-spacing:1px;margin-bottom:8px;'>Order Summary</h3>
              <table style='width:100%%;border-collapse:collapse;'>
                %s
              </table>

              <div style='margin-top:16px;padding-top:16px;border-top:2px solid #e2e8f0;'>
                <div style='display:flex;justify-content:space-between;margin-bottom:6px;font-size:14px;color:#475569;'>
                  <span>Subtotal:</span>
                  <span style='float:right;'>₹%s</span>
                </div>
                <div style='display:flex;justify-content:space-between;margin-bottom:6px;font-size:14px;color:#475569;'>
                  <span>Delivery Fee:</span>
                  <span style='float:right;'>%s</span>
                </div>
                <div style='display:flex;justify-content:space-between;font-size:18px;font-weight:800;color:#0f172a;margin-top:12px;padding-top:12px;border-top:1px dashed #cbd5e1;'>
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
                order.getCustomerName(),
                order.getOrderCode(),
                order.getPaymentMethod(),
                order.getPaymentStatus(),
                itemsRows.toString(),
                order.getSubtotalAmount(),
                order.getShippingFee().compareTo(java.math.BigDecimal.ZERO) == 0 ? "FREE" : "₹" + order.getShippingFee(),
                order.getTotalAmount(),
                order.getShippingAddress(),
                order.getCity(),
                order.getPincode(),
                order.getCustomerPhone()
        );
    }

    private String buildShippingUpdateHtml(CustomerOrder order, String awbNumber) {
        return """
        <!DOCTYPE html>
        <html>
        <body style='font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif;margin:0;padding:24px;background-color:#f8fafc;color:#0f172a;'>
          <div style='max-width:600px;margin:0 auto;background:#ffffff;border-radius:12px;overflow:hidden;border:1px solid #e2e8f0;'>
            <div style='background:#1e3a8a;color:#ffffff;padding:24px;text-align:center;'>
              <h1 style='margin:0;font-size:24px;'>JERSEY4U</h1>
              <p style='margin:6px 0 0;font-size:13px;color:#93c5fd;'>Your Vault Package Has Dispatched! 🚚</p>
            </div>
            <div style='padding:28px;'>
              <h2 style='margin-top:0;font-size:18px;'>Hi %s, your kit is on the road!</h2>
              <p style='color:#475569;font-size:14px;'>
                Your order <strong>%s</strong> has completed flocking and quality inspection and has been handed over to our courier partner.
              </p>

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

              <p style='font-size:13px;color:#64748b;'>
                You can track your package anytime directly in the <strong>My Matchday Orders</strong> section on our store.
              </p>
            </div>
          </div>
        </body>
        </html>
        """.formatted(order.getCustomerName(), order.getOrderCode(), awbNumber != null ? awbNumber : "BD-IN-7842026");
    }
}
