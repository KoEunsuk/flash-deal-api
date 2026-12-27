package com.flashdeal.api.dto;

import com.flashdeal.api.domain.Coupon;

public record CouponResponse(
        Long id,
        String name,
        int totalQuantity,
        int issuedQuantity,
        int discountAmount
) {
    public static CouponResponse from(Coupon coupon) {
        return new CouponResponse(
                coupon.getId(),
                coupon.getName(),
                coupon.getTotalQuantity(),
                coupon.getIssuedQuantity(),
                coupon.getDiscountAmount()
        );
    }
}