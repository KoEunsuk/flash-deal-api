package com.flashdeal.api.domain;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Entity
@Table(name = "orders")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Order {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long userId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "product_id", nullable = false)
    private Product product;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_coupon_id", unique = true)
    private UserCoupon userCoupon;

    @Column(nullable = false)
    private int quantity;

    @Column(nullable = false)
    private int totalPrice;

    @Column(nullable = false)
    private int finalPrice;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private OrderStatus status;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    public Order(Long userId, Product product, UserCoupon userCoupon, int quantity, int discountAmount) {
        this.userId = userId;
        this.product = product;
        this.userCoupon = userCoupon;
        this.quantity = quantity;
        this.totalPrice = product.getPrice() * quantity;
        this.finalPrice = Math.max(0, this.totalPrice - discountAmount);
        this.status = OrderStatus.CREATED;
        this.createdAt = LocalDateTime.now();
    }
}