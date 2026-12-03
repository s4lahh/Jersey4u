import { useState, useEffect } from 'react';
import { apiFetch } from '../config/api';
import './AuthModal.css';

function AuthModal({ isOpen, onClose, onAuthSuccess }) {
  const [activeTab, setActiveTab] = useState('login'); // 'login' | 'register'

  // Controlled Form State
  const [name, setName] = useState('');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [phone, setPhone] = useState('');

  // OTP Verification State (Create Account Step 2)
  const [otpStep, setOtpStep] = useState(false);
  const [otpCode, setOtpCode] = useState('');
  const [otpInfoMessage, setOtpInfoMessage] = useState('');
  const [resendCooldown, setResendCooldown] = useState(0);

  // Status State
  const [loading, setLoading] = useState(false);
  const [errorMessage, setErrorMessage] = useState('');

  useEffect(() => {
    if (resendCooldown <= 0) return;
    const timer = setTimeout(() => setResendCooldown((prev) => prev - 1), 1000);
    return () => clearTimeout(timer);
  }, [resendCooldown]);

  if (!isOpen) return null;

  function resetForm() {
    setName('');
    setEmail('');
    setPassword('');
    setPhone('');
    setOtpStep(false);
    setOtpCode('');
    setOtpInfoMessage('');
    setResendCooldown(0);
    setErrorMessage('');
  }

  function handleClose() {
    resetForm();
    onClose();
  }

  async function requestRegistrationOtp() {
    const trimmedEmail = email.trim().toLowerCase();
    if (!name.trim()) {
      setErrorMessage('Please enter your full name.');
      return;
    }
    if (!trimmedEmail || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(trimmedEmail)) {
      setErrorMessage('Please enter a valid email address.');
      return;
    }
    if (!password || password.length < 6) {
      setErrorMessage('Password must be at least 6 characters.');
      return;
    }

    try {
      setLoading(true);
      setErrorMessage('');
      const res = await apiFetch(
        '/api/auth/send-otp',
        {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({
            name: name.trim(),
            email: trimmedEmail,
            password,
            phone: phone.trim()
          })
        },
        { timeoutMs: 60000, retries: 1 }
      );
      setOtpStep(true);
      setOtpCode('');
      setOtpInfoMessage(res?.message || `Verification code sent to ${trimmedEmail}`);
      setResendCooldown(30);
    } catch (err) {
      setErrorMessage(err.message || 'Unable to send verification code. Please try again.');
    } finally {
      setLoading(false);
    }
  }

  async function handleSubmit(e) {
    e.preventDefault();
    setErrorMessage('');

    const trimmedEmail = email.trim().toLowerCase();

    if (activeTab === 'register' && !otpStep) {
      await requestRegistrationOtp();
      return;
    }

    if (activeTab === 'register' && otpStep) {
      const cleanedOtp = otpCode.replace(/\D/g, '');
      if (cleanedOtp.length !== 6) {
        setErrorMessage('Please enter the 6-digit verification code sent to your email.');
        return;
      }

      try {
        setLoading(true);
        const data = await apiFetch(
          '/api/auth/verify-otp',
          {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({
              email: trimmedEmail,
              otp: cleanedOtp
            })
          },
          { timeoutMs: 60000, retries: 1 }
        );
        if (onAuthSuccess) onAuthSuccess(data);
        handleClose();
      } catch (err) {
        setErrorMessage(err.message || 'Verification failed. Please check the code and try again.');
      } finally {
        setLoading(false);
      }
      return;
    }

    // Login Flow
    if (!trimmedEmail || !trimmedEmail.includes('@')) {
      setErrorMessage('Please enter a valid email address.');
      return;
    }
    if (!password || password.length < 6) {
      setErrorMessage('Password must be at least 6 characters.');
      return;
    }

    try {
      setLoading(true);
      const data = await apiFetch(
        '/api/auth/login',
        {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ email: trimmedEmail, password })
        },
        { timeoutMs: 60000, retries: 1 }
      );

      if (onAuthSuccess) {
        onAuthSuccess(data);
      }
      handleClose();
    } catch (err) {
      setErrorMessage(err.message || 'Unable to connect to authentication service.');
    } finally {
      setLoading(false);
    }
  }

  return (
    <div className="auth-overlay" onClick={handleClose}>
      <div className="auth-modal" onClick={(e) => e.stopPropagation()}>
        <button
          type="button"
          className="auth-close-btn"
          onClick={handleClose}
          aria-label="Close modal"
        >
          ✕
        </button>

        <div className="auth-header">
          <span className="auth-badge">THE FOOTBALL VAULT</span>
          <h3 className="auth-title">
            {activeTab === 'login'
              ? 'Welcome Back, Fan'
              : otpStep
              ? 'Verify Your Email'
              : 'Join The Football Vault'}
          </h3>
          <p className="auth-subtitle">
            {activeTab === 'login'
              ? 'Sign in to access your orders, tracking, and express checkout.'
              : otpStep
              ? 'Enter the 6-digit code sent to your inbox to activate your account.'
              : 'Create your account with email verification to unlock order tracking.'}
          </p>
        </div>

        {/* Tab Switcher */}
        <div className="auth-tabs">
          <button
            type="button"
            className={`auth-tab ${activeTab === 'login' ? 'active' : ''}`}
            onClick={() => {
              setActiveTab('login');
              setOtpStep(false);
              setOtpInfoMessage('');
              setErrorMessage('');
            }}
          >
            Sign In
          </button>
          <button
            type="button"
            className={`auth-tab ${activeTab === 'register' ? 'active' : ''}`}
            onClick={() => {
              setActiveTab('register');
              setErrorMessage('');
            }}
          >
            Create Account
          </button>
        </div>

        {errorMessage && (
          <div className="auth-error-banner">
            ⚠️ {errorMessage}
          </div>
        )}

        {activeTab === 'register' && otpStep && otpInfoMessage && (
          <div className="auth-info-banner">
            📧 {otpInfoMessage}
          </div>
        )}

        <form onSubmit={handleSubmit} className="auth-form">
          {activeTab === 'register' && otpStep ? (
            <>
              <div className="auth-field">
                <label htmlFor="auth-otp">6-Digit Verification Code *</label>
                <input
                  id="auth-otp"
                  type="text"
                  inputMode="numeric"
                  maxLength={6}
                  className="otp-code-input"
                  placeholder="000000"
                  value={otpCode}
                  onChange={(e) => setOtpCode(e.target.value.replace(/\D/g, '').slice(0, 6))}
                  autoFocus
                  required
                />
              </div>

              <button
                type="submit"
                className="auth-submit-btn"
                disabled={loading}
              >
                {loading ? 'VERIFYING CODE...' : 'VERIFY & CREATE ACCOUNT ✓'}
              </button>

              <div className="otp-actions-row">
                <button
                  type="button"
                  className="otp-secondary-btn"
                  disabled={loading || resendCooldown > 0}
                  onClick={requestRegistrationOtp}
                >
                  {resendCooldown > 0 ? `Resend Code (${resendCooldown}s)` : 'Resend Code'}
                </button>
                <button
                  type="button"
                  className="otp-secondary-btn"
                  disabled={loading}
                  onClick={() => {
                    setOtpStep(false);
                    setOtpCode('');
                    setErrorMessage('');
                  }}
                >
                  ← Edit Email
                </button>
              </div>
            </>
          ) : (
            <>
              {activeTab === 'register' && (
                <div className="auth-field">
                  <label htmlFor="auth-name">Full Name *</label>
                  <input
                    id="auth-name"
                    type="text"
                    placeholder="e.g., Rayan Verma"
                    value={name}
                    onChange={(e) => setName(e.target.value)}
                    required
                  />
                </div>
              )}

              <div className="auth-field">
                <label htmlFor="auth-email">Email Address *</label>
                <input
                  id="auth-email"
                  type="email"
                  placeholder="e.g., fan@jersey4u.in"
                  value={email}
                  onChange={(e) => setEmail(e.target.value)}
                  required
                />
              </div>

              <div className="auth-field">
                <label htmlFor="auth-pwd">Password * (Min. 6 chars)</label>
                <input
                  id="auth-pwd"
                  type="password"
                  placeholder="••••••••"
                  value={password}
                  onChange={(e) => setPassword(e.target.value)}
                  required
                />
              </div>

              {activeTab === 'register' && (
                <div className="auth-field">
                  <label htmlFor="auth-phone">Mobile Number (Optional)</label>
                  <input
                    id="auth-phone"
                    type="tel"
                    placeholder="10-digit WhatsApp number"
                    maxLength={10}
                    value={phone}
                    onChange={(e) => setPhone(e.target.value.replace(/\D/g, '').slice(0, 10))}
                  />
                </div>
              )}

              <button
                type="submit"
                className="auth-submit-btn"
                disabled={loading}
              >
                {loading
                  ? activeTab === 'login'
                    ? 'SIGNING IN...'
                    : 'SENDING VERIFICATION CODE...'
                  : activeTab === 'login'
                  ? 'SIGN IN TO VAULT ⚡'
                  : 'SEND EMAIL OTP & CONTINUE ⚡'}
              </button>
            </>
          )}
        </form>

        <div className="auth-footer">
          <p>
            🛡️ Your account and personal details are protected with end-to-end encryption.
          </p>
        </div>
      </div>
    </div>
  );
}

export default AuthModal;
