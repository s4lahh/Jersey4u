package com.jersey4u.service;

import com.jersey4u.dto.AuthResponse;
import com.jersey4u.dto.LoginRequest;
import com.jersey4u.dto.RegisterRequest;
import com.jersey4u.dto.VerifyOtpRequest;
import com.jersey4u.model.EmailOtp;
import com.jersey4u.model.User;
import com.jersey4u.repository.EmailOtpRepository;
import com.jersey4u.repository.UserRepository;
import com.jersey4u.security.JwtService;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDateTime;

@Service
public class AuthService {

    private static final int OTP_EXPIRY_MINUTES = 10;
    private static final int MAX_OTP_ATTEMPTS = 5;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final UserRepository userRepository;
    private final EmailOtpRepository emailOtpRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final AuthenticationManager authenticationManager;
    private final EmailService emailService;

    public AuthService(
            UserRepository userRepository,
            EmailOtpRepository emailOtpRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            AuthenticationManager authenticationManager,
            EmailService emailService
    ) {
        this.userRepository = userRepository;
        this.emailOtpRepository = emailOtpRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.authenticationManager = authenticationManager;
        this.emailService = emailService;
    }

    /**
     * Step 1 of Registration: Validates user fields, creates/updates a 6-digit OTP record,
     * and dispatches the verification email.
     */
    @Transactional
    public void sendRegistrationOtp(RegisterRequest request) {
        if (request.getName() == null || request.getName().trim().isEmpty()) {
            throw new IllegalArgumentException("Full name is required.");
        }
        if (request.getEmail() == null || !request.getEmail().trim().matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")) {
            throw new IllegalArgumentException("Please enter a valid email address.");
        }
        if (request.getPassword() == null || request.getPassword().trim().length() < 6) {
            throw new IllegalArgumentException("Password must be at least 6 characters long.");
        }

        String normalizedEmail = request.getEmail().trim().toLowerCase();

        if (userRepository.existsByEmailIgnoreCase(normalizedEmail)) {
            throw new IllegalArgumentException("An account with this email already exists. Please sign in.");
        }

        String otpCode = String.format("%06d", SECURE_RANDOM.nextInt(1_000_000));
        String hashedPassword = passwordEncoder.encode(request.getPassword().trim());
        String phone = (request.getPhone() != null) ? request.getPhone().trim() : "";

        EmailOtp otpRecord = emailOtpRepository.findByEmailIgnoreCase(normalizedEmail)
                .orElseGet(EmailOtp::new);

        otpRecord.setEmail(normalizedEmail);
        otpRecord.setOtpCode(otpCode);
        otpRecord.setPendingName(request.getName().trim());
        otpRecord.setPendingPasswordHash(hashedPassword);
        otpRecord.setPendingPhone(phone);
        otpRecord.setExpiresAt(LocalDateTime.now().plusMinutes(OTP_EXPIRY_MINUTES));
        otpRecord.setAttempts(0);

        emailOtpRepository.save(otpRecord);

        boolean delivered = emailService.sendRegistrationOtpEmail(normalizedEmail, request.getName().trim(), otpCode);
        if (!delivered) {
            throw new IllegalStateException(
                    "Unable to deliver verification email right now. Ensure server email delivery credentials (BREVO_API_KEY and MAIL_FROM) are configured."
            );
        }
    }

    /**
     * Step 2 of Registration: Verifies the 6-digit OTP, creates the verified customer account,
     * and issues a JWT token.
     */
    @Transactional
    public AuthResponse verifyRegistrationOtp(VerifyOtpRequest request) {
        if (request.getEmail() == null || request.getEmail().trim().isEmpty()) {
            throw new IllegalArgumentException("Email address is required.");
        }
        if (request.getOtp() == null || !request.getOtp().trim().matches("\\d{6}")) {
            throw new IllegalArgumentException("Please enter the 6-digit verification code sent to your email.");
        }

        String normalizedEmail = request.getEmail().trim().toLowerCase();
        String submittedOtp = request.getOtp().trim();

        if (userRepository.existsByEmailIgnoreCase(normalizedEmail)) {
            throw new IllegalArgumentException("An account with this email already exists. Please sign in.");
        }

        EmailOtp otpRecord = emailOtpRepository.findByEmailIgnoreCase(normalizedEmail)
                .orElseThrow(() -> new IllegalArgumentException("No verification code found for this email. Please request a new code."));

        if (otpRecord.getExpiresAt().isBefore(LocalDateTime.now())) {
            emailOtpRepository.delete(otpRecord);
            throw new IllegalArgumentException("Verification code has expired. Please request a new code.");
        }

        if (otpRecord.getAttempts() >= MAX_OTP_ATTEMPTS) {
            emailOtpRepository.delete(otpRecord);
            throw new IllegalArgumentException("Too many incorrect attempts. Please request a new verification code.");
        }

        if (!otpRecord.getOtpCode().equals(submittedOtp)) {
            otpRecord.setAttempts(otpRecord.getAttempts() + 1);
            emailOtpRepository.save(otpRecord);
            throw new IllegalArgumentException("Invalid verification code. Please check your inbox and try again.");
        }

        User newUser = new User(
                otpRecord.getPendingName(),
                normalizedEmail,
                otpRecord.getPendingPasswordHash(),
                otpRecord.getPendingPhone(),
                "ROLE_CUSTOMER"
        );

        User savedUser = userRepository.save(newUser);
        emailOtpRepository.delete(otpRecord);

        String token = jwtService.generateToken(savedUser.getEmail(), savedUser.getName(), savedUser.getRole());
        return new AuthResponse(token, savedUser.getEmail(), savedUser.getName(), savedUser.getPhone(), savedUser.getRole());
    }

    public AuthResponse login(LoginRequest request) {
        if (request.getEmail() == null || request.getEmail().trim().isEmpty()) {
            throw new IllegalArgumentException("Email is required.");
        }
        if (request.getPassword() == null || request.getPassword().trim().isEmpty()) {
            throw new IllegalArgumentException("Password is required.");
        }

        String normalizedEmail = request.getEmail().trim().toLowerCase();

        try {
            authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(normalizedEmail, request.getPassword().trim())
            );
        } catch (BadCredentialsException ex) {
            throw new IllegalArgumentException("Invalid email or password. Please try again.");
        }

        User user = userRepository.findByEmailIgnoreCase(normalizedEmail)
                .orElseThrow(() -> new IllegalArgumentException("Account not found for email: " + normalizedEmail));

        String token = jwtService.generateToken(user.getEmail(), user.getName(), user.getRole());

        return new AuthResponse(token, user.getEmail(), user.getName(), user.getPhone(), user.getRole());
    }

    public User getUserByEmail(String email) {
        return userRepository.findByEmailIgnoreCase(email)
                .orElseThrow(() -> new IllegalArgumentException("User not found for email: " + email));
    }
}
