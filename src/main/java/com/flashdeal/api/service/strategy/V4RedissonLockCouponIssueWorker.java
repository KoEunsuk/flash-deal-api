package com.flashdeal.api.service.strategy;

import com.flashdeal.api.domain.Coupon;
import com.flashdeal.api.domain.UserCoupon;
import com.flashdeal.api.dto.CouponIssueResponse;
import com.flashdeal.api.repository.CouponRepository;
import com.flashdeal.api.repository.UserCouponRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class V4RedissonLockCouponIssueWorker {

    private final CouponRepository couponRepository;
    private final UserCouponRepository userCouponRepository;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public CouponIssueResponse issueInTransaction(Long couponId, Long userId) {
        if (userCouponRepository.existsByUserIdAndCouponId(userId, couponId)) {
            throw new IllegalStateException("이미 발급받은 쿠폰입니다.");
        }

        Coupon coupon = couponRepository.findById(couponId)
                .orElseThrow(() -> new IllegalArgumentException("존재하지 않는 쿠폰입니다. id=" + couponId));

        coupon.issue();
        UserCoupon saved = userCouponRepository.save(new UserCoupon(userId, coupon));
        return CouponIssueResponse.from(saved);
    }
}