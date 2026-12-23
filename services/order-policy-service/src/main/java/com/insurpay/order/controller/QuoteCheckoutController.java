package com.insurpay.order.controller;

import com.insurpay.order.config.CorrelationIdFilter;
import com.insurpay.order.dto.CheckoutRequest;
import com.insurpay.order.dto.CheckoutResponse;
import com.insurpay.order.dto.QuoteRequest;
import com.insurpay.order.dto.QuoteResponse;
import com.insurpay.order.dto.UserProfileResponse;
import com.insurpay.order.service.QuotePricingService;
import jakarta.validation.Valid;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class QuoteCheckoutController {

    private static final Logger log = LoggerFactory.getLogger(QuoteCheckoutController.class);

    private final QuotePricingService quotePricingService;

    public QuoteCheckoutController(QuotePricingService quotePricingService) {
        this.quotePricingService = quotePricingService;
    }

    @PostMapping("/quotes")
    public ResponseEntity<QuoteResponse> createQuote(
            @Valid @RequestBody QuoteRequest request,
            @AuthenticationPrincipal Jwt jwt
    ) {
        log.info("Calculating quote for user={} productType={}", jwt.getSubject(), request.productType());
        return ResponseEntity.ok(quotePricingService.calculateQuote(request));
    }

    @PostMapping("/checkout")
    public ResponseEntity<CheckoutResponse> checkout(
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody CheckoutRequest request,
            @AuthenticationPrincipal Jwt jwt
    ) {
        String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
        QuoteResponse quote = quotePricingService.calculateQuote(new QuoteRequest(
                request.productType(),
                request.coverageAmount(),
                request.applicantAge(),
                request.promoCode()
        ));

        UUID policyId = UUID.randomUUID();
        log.info("Accepted checkout policyId={} user={} idempotencyKey={}", policyId, jwt.getSubject(), idempotencyKey);

        CheckoutResponse response = new CheckoutResponse(
                policyId,
                jwt.getSubject(),
                request.productType(),
                "PENDING",
                quote.totalPremium(),
                idempotencyKey,
                correlationId,
                Instant.now()
        );
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(response);
    }

    @GetMapping("/me")
    public ResponseEntity<UserProfileResponse> me(
            @AuthenticationPrincipal Jwt jwt,
            Authentication authentication
    ) {
        List<String> roles = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .sorted()
                .toList();

        return ResponseEntity.ok(new UserProfileResponse(
                jwt.getSubject(),
                jwt.getClaimAsString("preferred_username"),
                jwt.getClaimAsString("email"),
                roles
        ));
    }
}
