package com.flashdeal.api.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

public record CouponCreateRequest(
        @NotBlank String name,
        @Min(1) int totalQuantity,
        @Min(0) int discountAmount
) {}