package com.flashdeal.api.domain;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Entity
@Table(name = "coupons")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Coupon {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(nullable = false)
    private int totalQuantity;

    @Column(nullable = false)
    private int issuedQuantity;

    @Column(nullable = false)
    private int discountAmount;

    // @Version // 2주차 v3(낙관적 락) 구현 시 활성화
    // private Long version;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    public Coupon(String name, int totalQuantity, int discountAmount) {
        if (totalQuantity <= 0) {
            throw new IllegalArgumentException("총 발급 수량은 1 이상이어야 합니다.");
        }
        if (discountAmount < 0) {
            throw new IllegalArgumentException("할인 금액은 0 이상이어야 합니다.");
        }
        this.name = name;
        this.totalQuantity = totalQuantity;
        this.issuedQuantity = 0;
        this.discountAmount = discountAmount;
        this.createdAt = LocalDateTime.now();
    }

    public void issue() {
        if (this.issuedQuantity >= this.totalQuantity) {
            throw new IllegalStateException("쿠폰이 모두 소진되었습니다.");
        }
        this.issuedQuantity++;
    }
}