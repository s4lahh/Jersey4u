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
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private EmailOtpRepository emailOtpRepository;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private JwtService jwtService;

    @Mock
    private AuthenticationManager authenticationManager;

    @Mock
    private EmailService emailService;

    @InjectMocks
    private AuthService authService;

    @Test
    @DisplayName("Should generate 6-digit OTP, save pending signup, and send verification email")
    void testSendRegistrationOtp_Success() {
        RegisterRequest request = new RegisterRequest();
        request.setName("Rayan Sheik");
        request.setEmail("rayan@jersey4u.in");
        request.setPassword("secretPass123");
        request.setPhone("9876543210");

        when(userRepository.existsByEmailIgnoreCase("rayan@jersey4u.in")).thenReturn(false);
        when(emailOtpRepository.findByEmailIgnoreCase("rayan@jersey4u.in")).thenReturn(Optional.empty());
        when(passwordEncoder.encode("secretPass123")).thenReturn("$2a$10$fakeHashedPassword");
        when(emailOtpRepository.save(any(EmailOtp.class))).thenAnswer(i -> i.getArgument(0));
        when(emailService.sendRegistrationOtpEmail(eq("rayan@jersey4u.in"), eq("Rayan Sheik"), anyString())).thenReturn(true);

        authService.sendRegistrationOtp(request);

        verify(passwordEncoder, times(1)).encode("secretPass123");
        verify(emailOtpRepository, times(1)).save(any(EmailOtp.class));
        verify(emailService, times(1)).sendRegistrationOtpEmail(eq("rayan@jersey4u.in"), eq("Rayan Sheik"), matches("\\d{6}"));
    }

    @Test
    @DisplayName("Should verify OTP, create customer account, and issue JWT token")
    void testVerifyRegistrationOtp_Success() {
        EmailOtp otpRecord = new EmailOtp();
        otpRecord.setEmail("rayan@jersey4u.in");
        otpRecord.setOtpCode("482910");
        otpRecord.setPendingName("Rayan Sheik");
        otpRecord.setPendingPasswordHash("$2a$10$fakeHashedPassword");
        otpRecord.setPendingPhone("9876543210");
        otpRecord.setExpiresAt(LocalDateTime.now().plusMinutes(5));
        otpRecord.setAttempts(0);

        when(userRepository.existsByEmailIgnoreCase("rayan@jersey4u.in")).thenReturn(false);
        when(emailOtpRepository.findByEmailIgnoreCase("rayan@jersey4u.in")).thenReturn(Optional.of(otpRecord));
        when(userRepository.save(any(User.class))).thenAnswer(i -> i.getArgument(0));
        when(jwtService.generateToken("rayan@jersey4u.in", "Rayan Sheik", "ROLE_CUSTOMER")).thenReturn("fake-jwt-token-xyz");

        AuthResponse response = authService.verifyRegistrationOtp(new VerifyOtpRequest("rayan@jersey4u.in", "482910"));

        assertNotNull(response);
        assertEquals("fake-jwt-token-xyz", response.getToken());
        assertEquals("rayan@jersey4u.in", response.getEmail());
        assertEquals("ROLE_CUSTOMER", response.getRole());
        verify(userRepository, times(1)).save(any(User.class));
        verify(emailOtpRepository, times(1)).delete(otpRecord);
    }

    @Test
    @DisplayName("Should reject wrong OTP and increment failed attempt counter")
    void testVerifyRegistrationOtp_WrongCode() {
        EmailOtp otpRecord = new EmailOtp();
        otpRecord.setEmail("rayan@jersey4u.in");
        otpRecord.setOtpCode("482910");
        otpRecord.setExpiresAt(LocalDateTime.now().plusMinutes(5));
        otpRecord.setAttempts(0);

        when(userRepository.existsByEmailIgnoreCase("rayan@jersey4u.in")).thenReturn(false);
        when(emailOtpRepository.findByEmailIgnoreCase("rayan@jersey4u.in")).thenReturn(Optional.of(otpRecord));

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> authService.verifyRegistrationOtp(new VerifyOtpRequest("rayan@jersey4u.in", "111111"))
        );

        assertTrue(ex.getMessage().contains("Invalid verification code"));
        assertEquals(1, otpRecord.getAttempts());
        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("Should throw IllegalArgumentException when email already exists")
    void testSendRegistrationOtp_ThrowsException_WhenEmailAlreadyExists() {
        RegisterRequest request = new RegisterRequest();
        request.setName("Rayan Sheik");
        request.setEmail("duplicate@jersey4u.in");
        request.setPassword("password123");

        when(userRepository.existsByEmailIgnoreCase("duplicate@jersey4u.in")).thenReturn(true);

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> authService.sendRegistrationOtp(request)
        );

        assertTrue(ex.getMessage().contains("already exists"));
        verify(emailOtpRepository, never()).save(any());
    }

    @Test
    @DisplayName("Should throw IllegalArgumentException when password is less than 6 characters")
    void testSendRegistrationOtp_ThrowsException_WhenPasswordTooShort() {
        RegisterRequest request = new RegisterRequest();
        request.setName("Rayan Sheik");
        request.setEmail("short@jersey4u.in");
        request.setPassword("123");

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> authService.sendRegistrationOtp(request)
        );

        assertEquals("Password must be at least 6 characters long.", ex.getMessage());
    }

    @Test
    @DisplayName("Should authenticate user and return JWT token on successful login")
    void testLogin_Success() {
        LoginRequest request = new LoginRequest("admin@jersey4u.in", "admin123");
        User adminUser = new User("Store Admin", "admin@jersey4u.in", "$2a$10$hashed", "9876543210", "ROLE_ADMIN");

        when(authenticationManager.authenticate(any(UsernamePasswordAuthenticationToken.class)))
                .thenReturn(new UsernamePasswordAuthenticationToken(adminUser, null));
        when(userRepository.findByEmailIgnoreCase("admin@jersey4u.in")).thenReturn(Optional.of(adminUser));
        when(jwtService.generateToken(anyString(), anyString(), anyString())).thenReturn("fake-admin-jwt-token");

        AuthResponse response = authService.login(request);

        assertNotNull(response);
        assertEquals("fake-admin-jwt-token", response.getToken());
        assertEquals("ROLE_ADMIN", response.getRole());
        assertEquals("admin@jersey4u.in", response.getEmail());
    }

    @Test
    @DisplayName("Should generate password reset OTP and send email for existing user")
    void testSendPasswordResetOtp_Success() {
        User existingUser = new User("Rayan Sheik", "rayan@jersey4u.in", "$2a$10$oldHash", "9876543210", "ROLE_CUSTOMER");

        when(userRepository.findByEmailIgnoreCase("rayan@jersey4u.in")).thenReturn(Optional.of(existingUser));
        when(emailOtpRepository.findByEmailIgnoreCase("rayan@jersey4u.in")).thenReturn(Optional.empty());
        when(emailOtpRepository.save(any(EmailOtp.class))).thenAnswer(i -> i.getArgument(0));
        when(emailService.sendPasswordResetOtpEmail(eq("rayan@jersey4u.in"), eq("Rayan Sheik"), anyString())).thenReturn(true);

        authService.sendPasswordResetOtp("rayan@jersey4u.in");

        verify(emailOtpRepository, times(1)).save(argThat(otp -> "PASSWORD_RESET".equals(otp.getPurpose())));
        verify(emailService, times(1)).sendPasswordResetOtpEmail(eq("rayan@jersey4u.in"), eq("Rayan Sheik"), matches("\\d{6}"));
    }

    @Test
    @DisplayName("Should verify reset OTP, encode new password, save user, and delete OTP record")
    void testResetPasswordWithOtp_Success() {
        EmailOtp otpRecord = new EmailOtp();
        otpRecord.setEmail("rayan@jersey4u.in");
        otpRecord.setOtpCode("654321");
        otpRecord.setPurpose("PASSWORD_RESET");
        otpRecord.setExpiresAt(LocalDateTime.now().plusMinutes(5));
        otpRecord.setAttempts(0);

        User existingUser = new User("Rayan Sheik", "rayan@jersey4u.in", "$2a$10$oldHash", "9876543210", "ROLE_CUSTOMER");

        when(emailOtpRepository.findByEmailIgnoreCase("rayan@jersey4u.in")).thenReturn(Optional.of(otpRecord));
        when(userRepository.findByEmailIgnoreCase("rayan@jersey4u.in")).thenReturn(Optional.of(existingUser));
        when(passwordEncoder.encode("newPass123")).thenReturn("$2a$10$newEncodedHash");
        when(userRepository.save(any(User.class))).thenAnswer(i -> i.getArgument(0));

        authService.resetPasswordWithOtp(new ResetPasswordRequest("rayan@jersey4u.in", "654321", "newPass123"));

        assertEquals("$2a$10$newEncodedHash", existingUser.getPassword());
        verify(userRepository, times(1)).save(existingUser);
        verify(emailOtpRepository, times(1)).delete(otpRecord);
    }

    @Test
    @DisplayName("Should reject password reset if OTP purpose does not match PASSWORD_RESET")
    void testResetPasswordWithOtp_RejectsWrongPurpose() {
        EmailOtp registrationOtp = new EmailOtp();
        registrationOtp.setEmail("rayan@jersey4u.in");
        registrationOtp.setOtpCode("654321");
        registrationOtp.setPurpose("REGISTRATION");
        registrationOtp.setExpiresAt(LocalDateTime.now().plusMinutes(5));

        when(emailOtpRepository.findByEmailIgnoreCase("rayan@jersey4u.in")).thenReturn(Optional.of(registrationOtp));

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> authService.resetPasswordWithOtp(new ResetPasswordRequest("rayan@jersey4u.in", "654321", "newPass123"))
        );

        assertTrue(ex.getMessage().contains("request a new verification code"));
        verify(userRepository, never()).save(any());
    }
}
