package com.jersey4u.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * OpenAPI 3.0 & Swagger UI Configuration for Jersey4U.
 *
 * Configures the interactive documentation dashboard at:
 * http://localhost:8081/swagger-ui.html
 *
 * Automatically wires JWT Bearer token authorization into Swagger UI
 * so protected customer and admin endpoints can be tested directly in the browser.
 */
@Configuration
public class OpenApiConfig {

    public static final String SECURITY_SCHEME_NAME = "bearerAuth";

    @Bean
    public OpenAPI jersey4uOpenAPI() {
        return new OpenAPI()
                .info(new Info()
                        .title("Jersey4U — The Football Vault API")
                        .description("RESTful Backend Web Services for Football Jersey E-Commerce platform, featuring Spring Security 6, Stateless JWT Authentication, Razorpay Gateway Integration, and Store Manager RBAC.")
                        .version("1.0.0")
                        .contact(new Contact()
                                .name("Salahuddin Rayan")
                                .email("rayansheik26@gmail.com")
                                .url("https://github.com/s4lahh/Jersey4u"))
                        .license(new License().name("Apache 2.0").url("https://springdoc.org")))
                .addSecurityItem(new SecurityRequirement().addList(SECURITY_SCHEME_NAME))
                .components(new Components()
                        .addSecuritySchemes(SECURITY_SCHEME_NAME,
                                new SecurityScheme()
                                        .name(SECURITY_SCHEME_NAME)
                                        .type(SecurityScheme.Type.HTTP)
                                        .scheme("bearer")
                                        .bearerFormat("JWT")
                                        .description("Paste your JWT Bearer token here (obtained from POST /api/auth/login or POST /api/auth/register)")));
    }
}
