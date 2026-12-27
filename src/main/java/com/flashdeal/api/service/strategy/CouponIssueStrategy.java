package com.flashdeal.api.service.strategy;

import com.flashdeal.api.dto.CouponIssueResponse;

public interface CouponIssueStrategy {
    String getStrategy();
    CouponIssueResponse issue(Long couponId, Long userId);
}