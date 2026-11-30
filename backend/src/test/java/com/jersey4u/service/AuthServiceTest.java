package com.jersey4u.service;

import com.jersey4u.dto.AuthResponse;
import com.jersey4u.dto.LoginRequest;
import com.jersey4u.dto.RegisterRequest;
import com.jersey4u.model.User;
import com.jersey4u.repository.UserRepository;
import com.jersey4u.security.JwtService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * Unit Test Suite for AuthService.
 *
 * Tests user registration, BCrypt password hashing, duplicate email prevention,
 * and JWT token issuance without touching a real database.
 */
@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private JwtService jwtService;

    @Mock
    private AuthenticationManager authenticationManager;

    @InjectMocks
    private AuthService authService;

    @Test
    @DisplayName("Should register new user successfully with BCrypt hashed password and JWT token")
    void testRegister_Success() {
        // GIVEN
        RegisterRequest request = new RegisterRequest();
        request.setName("Rayan Sheik");
        request.setEmail("rayan@jersey4u.in");
        request.setPassword("secretPass123");
        request.setPhone("9876543210");

        // Stubbing: email does not exist yet
        when(userRepository.existsByEmailIgnoreCase("rayan@jersey4u.in")).thenReturn(false);
        // Stubbing: BCrypt encodes password
        when(passwordEncoder.encode("secretPass123")).thenReturn("$2a$10$fakeHashedPassword");
        // Stubbing: User is saved
        when(userRepository.save(any(User.class))).thenAnswer(i -> i.getArgument(0));
        // Stubbing: JWT token generated
        when(jwtService.generateToken(anyString(), anyString(), anyString())).thenReturn("fake-jwt-token-xyz");

        // WHEN
        AuthResponse response = authService.register(request);

        // THEN
        assertNotNull(response);
        assertEquals("fake-jwt-token-xyz", response.getToken());
        assertEquals("rayan@jersey4u.in", response.getEmail());
        assertEquals("Rayan Sheik", response.getName());
        assertEquals("ROLE_CUSTOMER", response.getRole());

        // Verify password was encrypted before saving
        verify(passwordEncoder, times(1)).encode("secretPass123");
        verify(userRepository, times(1)).save(any(User.class));
    }

    @Test
    @DisplayName("Should throw IllegalArgumentException when email already exists")
    void testRegister_ThrowsException_WhenEmailAlreadyExists() {
        // GIVEN
        RegisterRequest request = new RegisterRequest();
        request.setName("Rayan Sheik");
        request.setEmail("duplicate@jersey4u.in");
        request.setPassword("password123");

        when(userRepository.existsByEmailIgnoreCase("duplicate@jersey4u.in")).thenReturn(true);

        // WHEN & THEN
        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> authService.register(request)
        );

        assertTrue(ex.getMessage().contains("already exists"));
        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("Should throw IllegalArgumentException when password is less than 6 characters")
    void testRegister_ThrowsException_WhenPasswordTooShort() {
        // GIVEN
        RegisterRequest request = new RegisterRequest();
        request.setName("Rayan Sheik");
        request.setEmail("short@jersey4u.in");
        request.setPassword("123"); // Too short!

        // WHEN & THEN
        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> authService.register(request)
        );

        assertEquals("Password must be at least 6 characters long.", ex.getMessage());
    }

    @Test
    @DisplayName("Should authenticate user and return JWT token on successful login")
    void testLogin_Success() {
        // GIVEN
        LoginRequest request = new LoginRequest("admin@jersey4u.in", "admin123");

        User adminUser = new User("Store Admin", "admin@jersey4u.in", "$2a$10$hashed", "9876543210", "ROLE_ADMIN");

        when(authenticationManager.authenticate(any(UsernamePasswordAuthenticationToken.class)))
                .thenReturn(new UsernamePasswordAuthenticationToken(adminUser, null));
        when(userRepository.findByEmailIgnoreCase("admin@jersey4u.in")).thenReturn(Optional.of(adminUser));
        when(jwtService.generateToken(anyString(), anyString(), anyString())).thenReturn("fake-admin-jwt-token");

        // WHEN
        AuthResponse response = authService.login(request);

        // THEN
        assertNotNull(response);
        assertEquals("fake-admin-jwt-token", response.getToken());
        assertEquals("ROLE_ADMIN", response.getRole());
        assertEquals("admin@jersey4u.in", response.getEmail());
    }
}
