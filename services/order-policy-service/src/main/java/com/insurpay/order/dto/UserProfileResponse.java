package com.insurpay.order.dto;

import java.util.List;

public record UserProfileResponse(
        String userId,
        String username,
        String email,
        List<String> roles
) {
}
