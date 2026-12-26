package com.tomatolive.common.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI customOpenAPI() {
        final String bearerScheme = "BearerAuth";
        final String refreshScheme = "RefreshTokenHeader";

        return new OpenAPI()
                .info(new Info()
                        .title("Tomato Live — Dispatch & Live Tracking API")

                        .description("Order dispatch, rider location tracking (SSE), payment webhooks, and grounded AI support.")
                        .version("v1.0.0")
                        .contact(new Contact()
                            .name("Backend Engineering Team")
                            .email("durvesh88999@gmail.com"))
                        )
                // Automatically attach both security headers to all API requests
                .addSecurityItem(new SecurityRequirement()
                        .addList(bearerScheme)
                        .addList(refreshScheme))
                .components(new Components()
                        // 1. Authorization: Bearer <accessToken>
                        .addSecuritySchemes(bearerScheme, new SecurityScheme()
                                .name("Authorization")
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT"))
                        // 2. X-Refresh-Token: <refreshToken>
                        .addSecuritySchemes(refreshScheme, new SecurityScheme()
                                .name("X-Refresh-Token")
                                .type(SecurityScheme.Type.APIKEY)
                                .in(SecurityScheme.In.HEADER)));
    }
}