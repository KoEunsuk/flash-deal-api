package com.flashdeal.api.service.strategy;

import com.flashdeal.api.domain.Coupon;
import com.flashdeal.api.domain.UserCoupon;
import com.flashdeal.api.dto.CouponIssueResponse;
import com.flashdeal.api.repository.CouponRepository;
import com.flashdeal.api.repository.UserCouponRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class V3OptimisticLockCouponIssueWorker {

    private final CouponRepository couponRepository;
    private final UserCouponRepository userCouponRepository;

    @Transactional
    public CouponIssueResponse issueOnce(Long couponId, Long userId) {
        if (userCouponRepository.existsByUserIdAndCouponId(userId, couponId)) {
            throw new IllegalStateException("이미 발급받은 쿠폰입니다.");
        }

        Coupon coupon = couponRepository.findById(couponId)
                .orElseThrow(() -> new IllegalArgumentException("존재하지 않는 쿠폰입니다. id=" + couponId));

        coupon.issue();
        // 자식 INSERT 전에 부모 UPDATE(... WHERE version = ?)를 먼저 플러시해 FK 승격 데드락 방지
        couponRepository.flush();

        UserCoupon saved = userCouponRepository.save(new UserCoupon(userId, coupon));
        return CouponIssueResponse.from(saved);
    }
}