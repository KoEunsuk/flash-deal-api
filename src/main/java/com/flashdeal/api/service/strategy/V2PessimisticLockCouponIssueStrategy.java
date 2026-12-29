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
public class V2PessimisticLockCouponIssueStrategy implements CouponIssueStrategy {

    private final CouponRepository couponRepository;
    private final UserCouponRepository userCouponRepository;

    @Override
    public String getStrategy() {
        return "v2";
    }

    @Override
    @Transactional
    public CouponIssueResponse issue(Long couponId, Long userId) {
        // 1. 부모 행(Coupon)에 배타 락(X-Lock)을 먼저 획득 (FK S-Lock -> X-Lock 승격 데드락 원천 차단)
        Coupon coupon = couponRepository.findByIdWithPessimisticLock(couponId)
                .orElseThrow(() -> new IllegalArgumentException("존재하지 않는 쿠폰입니다. id=" + couponId));

        // 2. X-Lock 획득 이후에 중복 체크 (InnoDB REPEATABLE_READ의 MVCC 스냅샷을 직렬화 이후 시점으로 생성)
        if (userCouponRepository.existsByUserIdAndCouponId(userId, couponId)) {
            throw new IllegalStateException("이미 발급받은 쿠폰입니다.");
        }

        coupon.issue();
        UserCoupon saved = userCouponRepository.save(new UserCoupon(userId, coupon));
        return CouponIssueResponse.from(saved);
    }
}