package com.jersey4u.service;

import com.jersey4u.dto.AuthResponse;
import com.jersey4u.dto.LoginRequest;
import com.jersey4u.dto.RegisterRequest;
import com.jersey4u.dto.ResetPasswordRequest;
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
        otpRecord.setPurpose("REGISTRATION");
        otpRecord.setExpiresAt(LocalDateTime.now().plusMinutes(OTP_EXPIRY_MINUTES));
        otpRecord.setAttempts(0);

        emailOtpRepository.save(otpRecord);

        boolean delivered = emailService.sendRegistrationOtpEmail(normalizedEmail, request.getName().trim(), otpCode);
        if (!delivered) {
            throw new IllegalStateException(
                    "Verification email could not be sent right now. Please try again in a moment."
            );
        }
    }

    /**
     * Step 2 of Registration: Verifies the 6-digit OTP, creates the verified customer account,
     * and issues a JWT token.
     */
    @Transactional
    public AuthResponse verifyRegistrationOtp(VerifyOtpRequest request) {
        if (request == null || request.getEmail() == null || request.getEmail().trim().isEmpty()) {
            throw new IllegalArgumentException("Email address is required.");
        }

        String normalizedEmail = request.getEmail().trim().toLowerCase();
        if (userRepository.existsByEmailIgnoreCase(normalizedEmail)) {
            throw new IllegalArgumentException("An account with this email already exists. Please sign in.");
        }

        EmailOtp otpRecord = validateOtpRecord(normalizedEmail, request.getOtp(), "REGISTRATION");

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

    /**
     * Step 1 of Forgot Password: Sends a 6-digit verification code to an existing account's email.
     */
    @Transactional
    public void sendPasswordResetOtp(String rawEmail) {
        if (rawEmail == null || !rawEmail.trim().matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")) {
            throw new IllegalArgumentException("Please enter a valid email address.");
        }

        String normalizedEmail = rawEmail.trim().toLowerCase();
        User existingUser = userRepository.findByEmailIgnoreCase(normalizedEmail)
                .orElseThrow(() -> new IllegalArgumentException("No account found with this email address."));

        String otpCode = String.format("%06d", SECURE_RANDOM.nextInt(1_000_000));

        EmailOtp otpRecord = emailOtpRepository.findByEmailIgnoreCase(normalizedEmail)
                .orElseGet(EmailOtp::new);

        otpRecord.setEmail(normalizedEmail);
        otpRecord.setOtpCode(otpCode);
        otpRecord.setPendingName(existingUser.getName());
        otpRecord.setPendingPasswordHash(existingUser.getPassword());
        otpRecord.setPendingPhone(existingUser.getPhone() != null ? existingUser.getPhone() : "");
        otpRecord.setPurpose("PASSWORD_RESET");
        otpRecord.setExpiresAt(LocalDateTime.now().plusMinutes(OTP_EXPIRY_MINUTES));
        otpRecord.setAttempts(0);

        emailOtpRepository.save(otpRecord);

        boolean delivered = emailService.sendPasswordResetOtpEmail(normalizedEmail, existingUser.getName(), otpCode);
        if (!delivered) {
            throw new IllegalStateException(
                    "Password reset email could not be sent right now. Please try again in a moment."
            );
        }
    }

    /**
     * Step 2 of Forgot Password: Verifies the 6-digit OTP and updates the user's hashed password.
     */
    @Transactional
    public void resetPasswordWithOtp(ResetPasswordRequest request) {
        if (request == null || request.getEmail() == null || request.getEmail().trim().isEmpty()) {
            throw new IllegalArgumentException("Email address is required.");
        }
        if (request.getNewPassword() == null || request.getNewPassword().trim().length() < 6) {
            throw new IllegalArgumentException("New password must be at least 6 characters long.");
        }

        String normalizedEmail = request.getEmail().trim().toLowerCase();
        EmailOtp otpRecord = validateOtpRecord(normalizedEmail, request.getOtp(), "PASSWORD_RESET");

        User existingUser = userRepository.findByEmailIgnoreCase(normalizedEmail)
                .orElseThrow(() -> new IllegalArgumentException("No account found with this email address."));

        existingUser.setPassword(passwordEncoder.encode(request.getNewPassword().trim()));
        userRepository.save(existingUser);
        emailOtpRepository.delete(otpRecord);
    }

    private EmailOtp validateOtpRecord(String normalizedEmail, String rawOtp, String expectedPurpose) {
        if (rawOtp == null || !rawOtp.trim().matches("\\d{6}")) {
            throw new IllegalArgumentException("Please enter the 6-digit verification code sent to your email.");
        }
        String submittedOtp = rawOtp.trim();

        EmailOtp otpRecord = emailOtpRepository.findByEmailIgnoreCase(normalizedEmail)
                .orElseThrow(() -> new IllegalArgumentException("No verification code found for this email. Please request a new code."));

        String actualPurpose = otpRecord.getPurpose() != null ? otpRecord.getPurpose() : "REGISTRATION";
        if (!expectedPurpose.equals(actualPurpose)) {
            throw new IllegalArgumentException("Please request a new verification code for this action.");
        }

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

        return otpRecord;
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
