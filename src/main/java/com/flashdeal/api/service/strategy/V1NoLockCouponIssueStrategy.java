package com.flashdeal.api.service.strategy;

import com.flashdeal.api.domain.Coupon;
import com.flashdeal.api.domain.UserCoupon;
import com.flashdeal.api.dto.CouponIssueResponse;
import com.flashdeal.api.repository.CouponRepository;
import com.flashdeal.api.repository.UserCouponRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class V1NoLockCouponIssueStrategy implements CouponIssueStrategy {

    private final CouponRepository couponRepository;
    private final UserCouponRepository userCouponRepository;

    @Override
    public String getStrategy() {
        return "v1";
    }

    @Override
    @Transactional
    public CouponIssueResponse issue(Long couponId, Long userId) {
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