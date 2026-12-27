package com.flashdeal.api.dto;

import jakarta.validation.constraints.NotNull;

public record CouponIssueRequest(
        @NotNull Long userId
) {}