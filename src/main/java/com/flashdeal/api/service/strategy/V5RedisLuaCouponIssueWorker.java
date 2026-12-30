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
public class V5RedisLuaCouponIssueWorker {

    private final CouponRepository couponRepository;
    private final UserCouponRepository userCouponRepository;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public CouponIssueResponse persistIssuedCoupon(Long couponId, Long userId) {
        // 1. 부모 행에 원자적 UPDATE로 X-Lock 선점 (FK S-Lock -> X-Lock 승격 데드락 및 @Version 충돌 방지)
        int updated = couponRepository.incrementIssuedQuantity(couponId);
        if (updated == 0) {
            throw new IllegalStateException("쿠폰이 모두 소진되었습니다.");
        }

        // 2. 불필요한 SELECT 없이 프록시 참조로 UserCoupon INSERT
        Coupon couponRef = couponRepository.getReferenceById(couponId);
        UserCoupon saved = userCouponRepository.save(new UserCoupon(userId, couponRef));
        return new CouponIssueResponse(
                saved.getId(),
                couponId,
                saved.getUserId(),
                saved.getStatus().name()
        );
    }
}