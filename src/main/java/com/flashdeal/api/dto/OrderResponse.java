package com.flashdeal.api.dto;

import com.flashdeal.api.domain.Order;

public record OrderResponse(
        Long orderId,
        Long userId,
        Long productId,
        Long userCouponId,
        int quantity,
        int totalPrice,
        int finalPrice,
        String status
) {
    public static OrderResponse from(Order order) {
        return new OrderResponse(
                order.getId(),
                order.getUserId(),
                order.getProduct().getId(),
                order.getUserCoupon() != null ? order.getUserCoupon().getId() : null,
                order.getQuantity(),
                order.getTotalPrice(),
                order.getFinalPrice(),
                order.getStatus().name()
        );
    }
}