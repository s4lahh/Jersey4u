package com.jersey4u.controller;

import com.jersey4u.dto.AuthResponse;
import com.jersey4u.dto.LoginRequest;
import com.jersey4u.dto.RegisterRequest;
import com.jersey4u.dto.ResetPasswordRequest;
import com.jersey4u.dto.VerifyOtpRequest;
import com.jersey4u.model.User;
import com.jersey4u.service.AuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/auth")
@Tag(name = "1. Authentication", description = "Customer OTP verification, registration, login, and profile retrieval via JWT")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @Operation(summary = "Send 6-digit email verification OTP before creating customer account")
    @PostMapping("/send-otp")
    public ResponseEntity<?> sendRegistrationOtp(@RequestBody RegisterRequest request) {
        try {
            authService.sendRegistrationOtp(request);
            return ResponseEntity.ok(Map.of(
                    "message", "Verification code sent to " + request.getEmail().trim().toLowerCase()
            ));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("message", ex.getMessage()));
        } catch (IllegalStateException ex) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("message", ex.getMessage()));
        }
    }

    @Operation(summary = "Verify 6-digit email OTP and create customer account")
    @PostMapping("/verify-otp")
    public ResponseEntity<?> verifyRegistrationOtp(@RequestBody VerifyOtpRequest request) {
        try {
            AuthResponse response = authService.verifyRegistrationOtp(request);
            return ResponseEntity.status(HttpStatus.CREATED).body(response);
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("message", ex.getMessage()));
        }
    }

    @Operation(summary = "Send 6-digit email OTP to reset a forgotten password")
    @PostMapping("/forgot-password/send-otp")
    public ResponseEntity<?> sendPasswordResetOtp(@RequestBody Map<String, String> body) {
        try {
            String email = body != null ? body.get("email") : null;
            authService.sendPasswordResetOtp(email);
            return ResponseEntity.ok(Map.of(
                    "message", "Password reset code sent to " + email.trim().toLowerCase()
            ));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("message", ex.getMessage()));
        } catch (IllegalStateException ex) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("message", ex.getMessage()));
        }
    }

    @Operation(summary = "Verify 6-digit OTP and reset user password")
    @PostMapping("/forgot-password/reset")
    public ResponseEntity<?> resetPasswordWithOtp(@RequestBody ResetPasswordRequest request) {
        try {
            authService.resetPasswordWithOtp(request);
            return ResponseEntity.ok(Map.of(
                    "message", "Password updated successfully! You can now sign in with your new password."
            ));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("message", ex.getMessage()));
        }
    }

    @Operation(summary = "Authenticate user and issue JWT bearer token")
    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody LoginRequest request) {
        try {
            AuthResponse response = authService.login(request);
            return ResponseEntity.ok(response);
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("message", ex.getMessage()));
        }
    }

    @Operation(summary = "Fetch current logged-in user profile")
    @GetMapping("/me")
    public ResponseEntity<?> getCurrentUser(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("message", "Not authenticated"));
        }
        try {
            User user = authService.getUserByEmail(authentication.getName());
            return ResponseEntity.ok(Map.of(
                    "id", user.getId(),
                    "name", user.getName(),
                    "email", user.getEmail(),
                    "phone", user.getPhone() != null ? user.getPhone() : "",
                    "role", user.getRole()
            ));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("message", ex.getMessage()));
        }
    }
}
