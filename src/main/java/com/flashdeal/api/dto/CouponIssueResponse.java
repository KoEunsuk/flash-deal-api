package com.flashdeal.api.dto;

import com.flashdeal.api.domain.UserCoupon;

public record CouponIssueResponse(
        Long userCouponId,
        Long couponId,
        Long userId,
        String status
) {
    public static CouponIssueResponse from(UserCoupon userCoupon) {
        return new CouponIssueResponse(
                userCoupon.getId(),
                userCoupon.getCoupon().getId(),
                userCoupon.getUserId(),
                userCoupon.getStatus().name()
        );
    }
}