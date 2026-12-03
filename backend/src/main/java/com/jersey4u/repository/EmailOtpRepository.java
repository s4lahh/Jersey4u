package com.jersey4u.repository;

import com.jersey4u.model.EmailOtp;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface EmailOtpRepository extends JpaRepository<EmailOtp, Long> {

    Optional<EmailOtp> findByEmailIgnoreCase(String email);

    void deleteByEmailIgnoreCase(String email);
}
