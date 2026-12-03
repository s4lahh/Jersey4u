import { useState, useEffect } from 'react';
import { apiFetch } from '../config/api';
import './CheckoutModal.css';

function CheckoutModal({
  isOpen,
  onClose,
  cartItems = [],
  onOrderSuccess,
  currentUser = null
}) {
  // Controlled Shipping & Payment Form State
  const [customerName, setCustomerName] = useState(currentUser?.name || '');
  const [customerPhone, setCustomerPhone] = useState(currentUser?.phone || '');
  const [customerEmail, setCustomerEmail] = useState(currentUser?.email || '');
  const [shippingAddress, setShippingAddress] = useState('');
  const [city, setCity] = useState('');
  const [pincode, setPincode] = useState('');
  const [paymentMethod, setPaymentMethod] = useState('RAZORPAY'); // 'RAZORPAY' | 'COD'

  useEffect(() => {
    if (currentUser) {
      if (!customerName) setCustomerName(currentUser.name || '');
      if (!customerEmail) setCustomerEmail(currentUser.email || '');
      if (!customerPhone) setCustomerPhone(currentUser.phone || '');
    }
  }, [currentUser, isOpen]);

  // Submission & Confirmation State
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [submitError, setSubmitError] = useState('');
  const [confirmedOrder, setConfirmedOrder] = useState(null);
  const [pendingOrderCode, setPendingOrderCode] = useState(null);
  const [showCodFallback, setShowCodFallback] = useState(false);

  const cartSignature = cartItems
    .map((item) => `${item.id}-${item.size}-${item.quantity}-${item.customName || ''}-${item.customNumber || ''}`)
    .join('|');

  useEffect(() => {
    setPendingOrderCode(null);
    setShowCodFallback(false);
  }, [cartSignature]);

  if (!isOpen) return null;

  // Derived Summary Totals
  const subtotal = cartItems.reduce((sum, item) => sum + item.price * item.quantity, 0);
  const shippingFee = subtotal >= 999 || cartItems.length === 0 ? 0 : 99;
  const total = subtotal + shippingFee;

  function handleCloseAndReset() {
    setSubmitError('');
    setShowCodFallback(false);
    if (confirmedOrder) {
      setConfirmedOrder(null);
      setPendingOrderCode(null);
      setCustomerName('');
      setCustomerPhone('');
      setCustomerEmail('');
      setShippingAddress('');
      setCity('');
      setPincode('');
    }
    onClose();
  }

  function buildOrderPayload(method) {
    return {
      customerName: customerName.trim(),
      customerPhone: customerPhone.trim(),
      customerEmail: customerEmail.trim(),
      shippingAddress: shippingAddress.trim(),
      city: city.trim(),
      pincode: pincode.trim(),
      paymentMethod: method,
      items: cartItems.map((item) => ({
        jerseyId: item.id,
        size: item.size,
        quantity: item.quantity,
        customName: item.customName || '',
        customNumber: item.customNumber || '',
        fontFinish: item.fontFinish || 'standard',
        sleevePatch: item.sleevePatch || 'none'
      }))
    };
  }

  async function verifyRazorpayOnServer(rzpResponse) {
    try {
      const verifiedOrder = await apiFetch(
        '/api/orders/razorpay/verify',
        {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({
            razorpayOrderId: rzpResponse.razorpay_order_id,
            razorpayPaymentId: rzpResponse.razorpay_payment_id,
            razorpaySignature: rzpResponse.razorpay_signature
          })
        },
        { timeoutMs: 60000, retries: 1 }
      );

      setPendingOrderCode(null);
      setShowCodFallback(false);
      setConfirmedOrder(verifiedOrder);
      if (onOrderSuccess) {
        onOrderSuccess(verifiedOrder);
      }
    } catch (err) {
      setSubmitError(err.message || 'Could not verify payment. Please try again or switch to Cash on Delivery.');
      setShowCodFallback(true);
    } finally {
      setIsSubmitting(false);
    }
  }

  async function completeViaCod(orderCodeToConvert = pendingOrderCode) {
    setSubmitError('');
    try {
      setIsSubmitting(true);
      let confirmedData;
      if (orderCodeToConvert) {
        confirmedData = await apiFetch(
          `/api/orders/${orderCodeToConvert}/convert-to-cod`,
          { method: 'POST', headers: { 'Content-Type': 'application/json' } },
          { timeoutMs: 90000, retries: 1 }
        );
      } else {
        const payload = buildOrderPayload('COD');
        confirmedData = await apiFetch(
          '/api/orders',
          {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(payload)
          },
          { timeoutMs: 90000, retries: 1 }
        );
      }

      setPendingOrderCode(null);
      setShowCodFallback(false);
      setConfirmedOrder(confirmedData);
      if (onOrderSuccess) onOrderSuccess(confirmedData);
    } catch (err) {
      setSubmitError(err.message || 'Could not confirm your order. Please try again.');
    } finally {
      setIsSubmitting(false);
    }
  }

  function validateCheckoutForm() {
    if (cartItems.length === 0) {
      return 'Your bag is empty. Add a jersey before checking out.';
    }
    const soldOutItem = cartItems.find((item) => item.inStock === false);
    if (soldOutItem) {
      return `"${soldOutItem.name}" is currently sold out. Please remove it from your bag to continue.`;
    }
    if (!customerName.trim()) {
      return 'Please enter your full name.';
    }
    if (!/^\d{10}$/.test(customerPhone.trim())) {
      return 'Please enter a valid 10-digit Indian mobile number.';
    }
    if (!customerEmail.trim() || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(customerEmail.trim())) {
      return 'Please enter a valid email address so we can send your order confirmation & tracking updates.';
    }
    if (!shippingAddress.trim() || !city.trim()) {
      return 'Please enter your complete street address and city.';
    }
    if (!/^\d{6}$/.test(pincode.trim())) {
      return 'Please enter a valid 6-digit PIN code (e.g., 400001).';
    }
    return '';
  }

  async function handleSubmitOrder(e) {
    e.preventDefault();
    setSubmitError('');
    setShowCodFallback(false);

    const validationError = validateCheckoutForm();
    if (validationError) {
      setSubmitError(validationError);
      return;
    }

    if (paymentMethod === 'COD') {
      await completeViaCod(pendingOrderCode);
      return;
    }

    const payload = buildOrderPayload('RAZORPAY');

    try {
      setIsSubmitting(true);

      if (!window.Razorpay) {
        setShowCodFallback(true);
        throw new Error(
          'Online payment window could not load (check ad-blockers/browser shields), or switch to Cash on Delivery below.'
        );
      }

      // Reuse pending order if user is retrying in the same session
      const rzpOrderData = pendingOrderCode
        ? await apiFetch(
            `/api/orders/${pendingOrderCode}/pay`,
            { method: 'POST', headers: { 'Content-Type': 'application/json' } },
            { timeoutMs: 90000, retries: 1 }
          )
        : await apiFetch(
            '/api/orders/razorpay/create',
            {
              method: 'POST',
              headers: { 'Content-Type': 'application/json' },
              body: JSON.stringify(payload)
            },
            { timeoutMs: 90000, retries: 1 }
          );

      if (rzpOrderData?.orderCode) {
        setPendingOrderCode(rzpOrderData.orderCode);
      }

      const isTestModeKey = typeof rzpOrderData.keyId === 'string' && rzpOrderData.keyId.startsWith('rzp_test_');
      const options = {
        key: rzpOrderData.keyId,
        amount: rzpOrderData.amountInPaise,
        currency: rzpOrderData.currency,
        name: 'Jersey4U',
        description: `Order ${rzpOrderData.orderCode}`,
        order_id: rzpOrderData.razorpayOrderId,
        remember_customer: false,
        prefill: {
          name: rzpOrderData.customerName,
          email: rzpOrderData.customerEmail || 'customer@jersey4u.in',
          // In Razorpay Test Mode, avoid binding to a personal consumer profile with saved real bank accounts
          contact: isTestModeKey ? '9876543210' : rzpOrderData.customerPhone
        },
        theme: {
          color: '#0f172a'
        },
        handler: async function (rzpResponse) {
          await verifyRazorpayOnServer(rzpResponse);
        },
        modal: {
          ondismiss: function () {
            setIsSubmitting(false);
            setShowCodFallback(true);
            setSubmitError(
              'Payment window closed before completion. You can retry online payment or confirm instantly with Cash on Delivery below.'
            );
          }
        }
      };

      const razorpayPopup = new window.Razorpay(options);
      razorpayPopup.on('payment.failed', function (failure) {
        setIsSubmitting(false);
        setShowCodFallback(true);
        const reason = failure.error?.description || 'Payment could not be completed in the gateway.';
        setSubmitError(
          `${reason} If browser privacy shields or test gateway settings block online payment, you can complete your order right away with Cash on Delivery.`
        );
      });
      razorpayPopup.open();
    } catch (err) {
      setIsSubmitting(false);
      setShowCodFallback(true);
      setSubmitError(
        err.message || 'Unable to start online payment right now. You can switch to Cash on Delivery below.'
      );
    }
  }

  return (
    <div className="checkout-overlay" onClick={handleCloseAndReset}>
      <div className="checkout-modal" onClick={(e) => e.stopPropagation()}>
        <button
          type="button"
          className="checkout-close-btn"
          onClick={handleCloseAndReset}
          aria-label="Close checkout"
        >
          ✕
        </button>

        {confirmedOrder ? (
          /* ORDER CONFIRMED RECEIPT VIEW */
          <div className="order-success-view">
            <div className="success-check-circle">✓</div>
            <span className="success-kicker">ORDER CONFIRMED</span>
            <h2 className="success-title">Order Confirmed!</h2>
            <p className="success-subtitle">
              Thank you, <strong>{confirmedOrder.customerName}</strong>! Your official matchday kits
              are being prepared for dispatch.
              {confirmedOrder.customerEmail && (
                <> Confirmation sent to <strong>{confirmedOrder.customerEmail}</strong>.</>
              )}
            </p>

            <div className="receipt-card">
              <div className="receipt-top-row">
                <div>
                  <span className="receipt-label">ORDER REFERENCE</span>
                  <div className="receipt-code">{confirmedOrder.orderCode}</div>
                  {confirmedOrder.razorpayPaymentId && (
                    <div className="receipt-rzp-id">
                      Razorpay Payment ID: <code>{confirmedOrder.razorpayPaymentId}</code>
                    </div>
                  )}
                </div>
                <div className="receipt-status-group">
                  <span className="receipt-badge verified">{confirmedOrder.orderStatus}</span>
                  <span className="receipt-badge payment">
                    {confirmedOrder.paymentMethod} • {confirmedOrder.paymentStatus}
                  </span>
                </div>
              </div>

              <div className="receipt-divider"></div>

              <div className="receipt-address-box">
                <span className="receipt-label">DELIVERING TO</span>
                <p>
                  {confirmedOrder.shippingAddress}, {confirmedOrder.city} —{' '}
                  <strong>{confirmedOrder.pincode}</strong>
                </p>
                <p>Mobile: {confirmedOrder.customerPhone}</p>
              </div>

              <div className="receipt-divider"></div>

              <ul className="receipt-items-list">
                {confirmedOrder.items?.map((item) => (
                  <li key={item.id} className="receipt-item-row">
                    <div>
                      <span className="receipt-item-name">
                        {item.jerseyName} (Size {item.size}) × {item.quantity}
                      </span>
                      {(item.customName || item.customNumber) && (
                        <span className="receipt-item-custom">
                          Custom Print: {item.customName} #{item.customNumber}
                          {item.fontFinish === 'gold-foil' ? ' • Gold Foil' : ''}
                          {item.sleevePatch && item.sleevePatch !== 'none'
                            ? ` • ${item.sleevePatch.toUpperCase()} Patch`
                            : ''}
                        </span>
                      )}
                    </div>
                    <span className="receipt-item-price">₹{Number(item.lineTotal)}</span>
                  </li>
                ))}
              </ul>

              <div className="receipt-divider"></div>

              <div className="receipt-totals">
                <div className="receipt-total-row">
                  <span>Subtotal</span>
                  <span>₹{Number(confirmedOrder.subtotalAmount)}</span>
                </div>
                <div className="receipt-total-row">
                  <span>Pan-India Shipping</span>
                  <span>
                    {Number(confirmedOrder.shippingFee) === 0
                      ? 'FREE'
                      : `₹${Number(confirmedOrder.shippingFee)}`}
                  </span>
                </div>
                <div className="receipt-total-row grand">
                  <span>Total Amount</span>
                  <span>₹{Number(confirmedOrder.totalAmount)}</span>
                </div>
              </div>
            </div>

            <button
              type="button"
              className="continue-vault-btn"
              onClick={handleCloseAndReset}
            >
              CONTINUE EXPLORING VAULT →
            </button>
          </div>
        ) : (
          /* CHECKOUT FORM + LIVE SUMMARY */
          <div className="checkout-layout">
            <div className="checkout-form-column">
              <div className="checkout-header">
                <span className="checkout-kicker">SECURE EXPRESS CHECKOUT</span>
                <h2 className="checkout-title">Shipping &amp; Payment</h2>
              </div>

              {submitError && (
                <div className="checkout-error-banner">
                  <span>⚠️ {submitError}</span>
                  {showCodFallback && (
                    <button
                      type="button"
                      className="checkout-recovery-btn"
                      disabled={isSubmitting}
                      onClick={() => {
                        setPaymentMethod('COD');
                        completeViaCod(pendingOrderCode);
                      }}
                    >
                      {isSubmitting
                        ? 'Confirming COD Order...'
                        : '📦 Complete Order via Cash on Delivery →'}
                    </button>
                  )}
                </div>
              )}

              <form id="checkout-form" onSubmit={handleSubmitOrder} className="checkout-form">
                <div className="form-grid-2">
                  <div className="form-field">
                    <label htmlFor="chk-name">Full Name *</label>
                    <input
                      id="chk-name"
                      type="text"
                      placeholder="e.g., Rayan Verma"
                      value={customerName}
                      onChange={(e) => setCustomerName(e.target.value)}
                      required
                    />
                  </div>
                  <div className="form-field">
                    <label htmlFor="chk-phone">Mobile Number *</label>
                    <input
                      id="chk-phone"
                      type="tel"
                      maxLength={10}
                      placeholder="10-digit WhatsApp / SMS no."
                      value={customerPhone}
                      onChange={(e) =>
                        setCustomerPhone(e.target.value.replace(/\D/g, '').slice(0, 10))
                      }
                      required
                    />
                  </div>
                </div>

                <div className="form-field">
                  <label htmlFor="chk-email">Email Address * (For Confirmation &amp; Tracking)</label>
                  <input
                    id="chk-email"
                    type="email"
                    placeholder="you@example.com"
                    value={customerEmail}
                    onChange={(e) => setCustomerEmail(e.target.value)}
                    required
                  />
                </div>

                <div className="form-field">
                  <label htmlFor="chk-address">Delivery Street Address *</label>
                  <input
                    id="chk-address"
                    type="text"
                    placeholder="Flat / House No., Building, Area, Landmark"
                    value={shippingAddress}
                    onChange={(e) => setShippingAddress(e.target.value)}
                    required
                  />
                </div>

                <div className="form-grid-2">
                  <div className="form-field">
                    <label htmlFor="chk-city">City *</label>
                    <input
                      id="chk-city"
                      type="text"
                      placeholder="e.g., Pune / Mumbai / Bengaluru"
                      value={city}
                      onChange={(e) => setCity(e.target.value)}
                      required
                    />
                  </div>
                  <div className="form-field">
                    <label htmlFor="chk-pincode">PIN Code *</label>
                    <input
                      id="chk-pincode"
                      type="text"
                      maxLength={6}
                      placeholder="6-digit PIN"
                      value={pincode}
                      onChange={(e) =>
                        setPincode(e.target.value.replace(/\D/g, '').slice(0, 6))
                      }
                      required
                    />
                  </div>
                </div>

                {/* Payment Method Selector */}
                <div className="payment-section">
                  <label className="payment-heading">Select Payment Method</label>
                  <div className="payment-methods-grid">
                    <button
                      type="button"
                      className={`payment-option-card ${paymentMethod === 'RAZORPAY' ? 'active' : ''}`}
                      onClick={() => setPaymentMethod('RAZORPAY')}
                    >
                      <span className="pay-icon">⚡</span>
                      <span className="pay-title">Razorpay Online</span>
                      <span className="pay-sub">UPI • GPay • Cards • NetBanking</span>
                    </button>

                    <button
                      type="button"
                      className={`payment-option-card ${paymentMethod === 'COD' ? 'active' : ''}`}
                      onClick={() => setPaymentMethod('COD')}
                    >
                      <span className="pay-icon">📦</span>
                      <span className="pay-title">Cash on Delivery</span>
                      <span className="pay-sub">Pay ₹ at your doorstep</span>
                    </button>
                  </div>

                  {paymentMethod === 'RAZORPAY' && (
                    <div className="upi-box">
                      <span className="sim-note">
                        🔒 Pay securely via UPI, GPay, Credit/Debit Cards, or NetBanking.
                      </span>
                    </div>
                  )}
                </div>
              </form>
            </div>

            {/* Right Summary Column */}
            <div className="checkout-summary-column">
              <h3 className="summary-title">Your Matchday Bag ({cartItems.length})</h3>

              <ul className="checkout-items-list">
                {cartItems.map((item) => {
                  const key = item.lineKey || `${item.id}-${item.size}`;
                  return (
                    <li key={key} className="checkout-item-row">
                      <img src={item.imageUrl} alt={item.name} className="checkout-item-img" />
                      <div className="checkout-item-info">
                        <span className="checkout-item-name">{item.name}</span>
                        <span className="checkout-item-meta">
                          Size {item.size} • Qty {item.quantity}
                        </span>
                        {(item.customName || item.customNumber) && (
                          <span className="checkout-item-custom">
                            ✨ {item.customName} #{item.customNumber}
                          </span>
                        )}
                      </div>
                      <span className="checkout-item-price">₹{item.price * item.quantity}</span>
                    </li>
                  );
                })}
              </ul>

              <div className="checkout-totals-box">
                <div className="checkout-total-row">
                  <span>Subtotal</span>
                  <span>₹{subtotal}</span>
                </div>
                <div className="checkout-total-row">
                  <span>Pan-India Shipping</span>
                  <span className={shippingFee === 0 ? 'free-text' : ''}>
                    {shippingFee === 0 ? 'FREE' : `₹${shippingFee}`}
                  </span>
                </div>
                <div className="checkout-divider"></div>
                <div className="checkout-total-row final">
                  <span>Total Payable</span>
                  <span>₹{total}</span>
                </div>
              </div>

              <button
                type="submit"
                form="checkout-form"
                className="place-order-btn"
                disabled={isSubmitting || cartItems.length === 0}
              >
                {isSubmitting
                  ? paymentMethod === 'COD'
                    ? 'PLACING ORDER...'
                    : 'OPENING PAYMENT GATEWAY...'
                  : paymentMethod === 'COD'
                  ? `CONFIRM COD ORDER • ₹${total}`
                  : `PAY ₹${total} ONLINE ⚡`}
              </button>

              <p className="checkout-security-note">
                🛡️ 100% Secure Checkout • Encrypted Payment Processing
              </p>
            </div>
          </div>
        )}
      </div>
    </div>
  );
}

export default CheckoutModal;
