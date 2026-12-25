package com.insurpay.order.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.insurpay.order.config.CorrelationIdFilter;
import com.insurpay.order.config.SecurityConfig;
import com.insurpay.order.dto.CheckoutRequest;
import com.insurpay.order.dto.CheckoutResponse;
import com.insurpay.order.dto.ProductType;
import com.insurpay.order.service.CheckoutService;
import com.insurpay.order.service.QuotePricingService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = {QuoteCheckoutController.class, AdminHealthController.class})
@Import({SecurityConfig.class, CorrelationIdFilter.class, QuotePricingService.class, GlobalExceptionHandler.class})
class QuoteCheckoutControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @MockitoBean
    private CheckoutService checkoutService;

    @Test
    void unauthenticatedQuoteRequestReturns401() throws Exception {
        mockMvc.perform(post("/api/v1/quotes")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"productType":"HEALTH","coverageAmount":50000,"applicantAge":28}
                                """))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void authenticatedQuoteRequestReturns200AndEchoesCorrelationId() throws Exception {
        mockMvc.perform(post("/api/v1/quotes")
                        .with(jwt().jwt(j -> j
                                        .subject("user-123")
                                        .claim("realm_access", Map.of("roles", List.of("CUSTOMER"))))
                                .authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER")))
                        .header("X-Correlation-Id", "corr-abc-123")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"productType":"HEALTH","coverageAmount":50000,"applicantAge":28,"promoCode":"DISCOVER20"}
                                """))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Correlation-Id", "corr-abc-123"))
                .andExpect(jsonPath("$.productType").value("HEALTH"))
                .andExpect(jsonPath("$.promoApplied").value(true));
    }

    @Test
    void checkoutMissingIdempotencyKeyReturns400() throws Exception {
        mockMvc.perform(post("/api/v1/checkout")
                        .with(jwt().jwt(j -> j.subject("user-123"))
                                .authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"productType":"AUTO","coverageAmount":25000,"applicantAge":35}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MISSING_HEADER"));
    }

    @Test
    void checkoutWithIdempotencyKeyReturns202Pending() throws Exception {
        when(checkoutService.processCheckout(anyString(), anyString(), anyString(), any(CheckoutRequest.class)))
                .thenReturn(new CheckoutResponse(
                        UUID.randomUUID(),
                        "user-123",
                        ProductType.TRAVEL,
                        "PENDING",
                        new BigDecimal("132.00"),
                        "idem-001",
                        "corr-001",
                        Instant.now()
                ));

        mockMvc.perform(post("/api/v1/checkout")
                        .with(jwt().jwt(j -> j.subject("user-123"))
                                .authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER")))
                        .header("Idempotency-Key", "idem-001")
                        .header("X-Correlation-Id", "corr-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"productType":"TRAVEL","coverageAmount":10000,"applicantAge":30}
                                """))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.idempotencyKey").value("idem-001"))
                .andExpect(jsonPath("$.correlationId").value("corr-001"));
    }

    @Test
    void adminHealthEnforcesRbac() throws Exception {
        mockMvc.perform(get("/api/v1/admin/health")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"))))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/admin/health")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.access").value("ADMIN_VERIFIED"));
    }

    @Test
    void corsPreflightAllowsAngularOriginAndCustomHeaders() throws Exception {
        mockMvc.perform(options("/api/v1/checkout")
                        .header("Origin", "http://localhost:4200")
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "Authorization,Content-Type,Idempotency-Key,X-Correlation-Id"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:4200"));
    }
}
