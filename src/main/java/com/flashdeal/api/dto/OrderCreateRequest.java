package com.flashdeal.api.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record OrderCreateRequest(
        @NotNull Long userId,
        @NotNull Long productId,
        Long userCouponId,
        @Min(1) int quantity
) {}